package com.casms.coreiam;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * CLEAN05-00 (F02): Transaction-bound, authorization-safe emission of X-Cruise-Revision and ETag.
 * - Emits ONLY on 2xx responses (never leaks revision on 401/403/404/409/428/500).
 * - Excludes read-only POST preview/economics endpoints.
 * - Handles 204 No Content via HandlerInterceptor.postHandle as well as JSON responses via ResponseBodyAdvice.
 * - Prefers canonical response revision (CruiseDetail) or transaction-captured request attribute over independent DB reload.
 */
@RestControllerAdvice
@Configuration(proxyBeanMethods = false)
class CruiseRevisionResponseAdvice implements ResponseBodyAdvice<Object>, WebMvcConfigurer {
    private static final String REV_ATTR = CruiseRevisionResponseAdvice.class.getName() + ".COMMITTED_REVISION";
    private static final Pattern CRUISE_PATH = Pattern.compile("^/api/cruises/([0-9a-fA-F-]{36})(/.*)?$");
    private static final Set<String> READ_ONLY_POST_SUFFIXES = Set.of(
            "/economics",
            "/itinerary/preview",
            "/itinerary/insert-stop-preview",
            "/offering-window-preview",
            "/ship-replacement/preview",
            "/operational-estimates/preview",
            "/weather-reschedule-preview"
    );

    private final JdbcTemplate jdbc;

    CruiseRevisionResponseAdvice(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Records the authoritative cruise revision produced inside the current authorized transaction. */
    static void recordCommittedRevision(long revision) {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) {
            sra.getRequest().setAttribute(REV_ATTR, revision);
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public void postHandle(HttpServletRequest request, HttpServletResponse response,
                                   Object handler, ModelAndView modelAndView) {
                int status = response.getStatus();
                if (status < 200 || status >= 300) {
                    return;
                }
                if (response.containsHeader("X-Cruise-Revision")) {
                    return;
                }
                Long rev = resolveRevision(request, null, true);
                if (rev != null) {
                    response.setHeader("X-Cruise-Revision", String.valueOf(rev));
                    response.setHeader("ETag", "\"" + rev + "\"");
                }
            }
        }).addPathPatterns("/api/cruises/**");
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(response instanceof ServletServerHttpResponse servletResp)) {
            return body;
        }
        int status = servletResp.getServletResponse().getStatus();
        if (status < 200 || status >= 300) {
            return body;
        }
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra)) {
            return body;
        }
        Long rev = resolveRevision(sra.getRequest(), body, false);
        if (rev != null) {
            String revStr = String.valueOf(rev);
            response.getHeaders().set("X-Cruise-Revision", revStr);
            response.getHeaders().setETag("\"" + revStr + "\"");
        }
        return body;
    }

    private Long resolveRevision(HttpServletRequest request, Object body, boolean forVoidResponse) {
        // 1. Canonical CruiseDetail body is guaranteed 100% consistent with the representation
        if (body instanceof CruiseDtos.CruiseDetail cd) {
            return cd.revision();
        }
        String method = request.getMethod();
        String path = request.getRequestURI();
        Matcher m = CRUISE_PATH.matcher(path);
        if (!m.matches()) {
            return null;
        }
        String suffix = m.group(2) == null ? "" : m.group(2);
        // 2. Never emit mutation revision headers on read-only POST preview/economics endpoints
        if (HttpMethod.POST.matches(method) && READ_ONLY_POST_SUFFIXES.contains(suffix)) {
            return null;
        }
        // 3. Only emit on mutations (POST/PUT/PATCH/DELETE) or canonical GET /api/cruises/{id}
        boolean isMutation = HttpMethod.POST.matches(method) || HttpMethod.PUT.matches(method)
                || HttpMethod.PATCH.matches(method) || HttpMethod.DELETE.matches(method);
        if (!isMutation) {
            return null;
        }
        // 4. Prefer transaction-captured revision attribute (zero cross-tx race)
        Object captured = request.getAttribute(REV_ATTR);
        if (captured instanceof Long rev) {
            return rev;
        }
        // 5. Fallback for authorized 2xx mutations (including 204 void deletes or itinerary commit)
        if (forVoidResponse || body != null) {
            try {
                UUID cruiseId = UUID.fromString(m.group(1));
                var rows = jdbc.queryForList(
                        "SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
                if (!rows.isEmpty() && rows.get(0) != null) {
                    return rows.get(0);
                }
            } catch (IllegalArgumentException ignored) {
                // Not a valid UUID
            }
        }
        return null;
    }
}

package com.casms.coreiam;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * D01: Emits authoritative X-Cruise-Revision and ETag headers after any successful
 * cruise mutation so FE never guesses aggregate revision after V28 trigger bumps.
 */
@RestControllerAdvice
class CruiseRevisionResponseAdvice implements ResponseBodyAdvice<Object> {
    private static final Pattern CRUISE_MUTATION = Pattern.compile("^/api/cruises/([0-9a-fA-F-]{36})(?:/.*)?$");
    private final JdbcTemplate jdbc;

    CruiseRevisionResponseAdvice(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        HttpMethod method = request.getMethod();
        if (method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH || method == HttpMethod.DELETE) {
            String path = request.getURI().getPath();
            Matcher m = CRUISE_MUTATION.matcher(path);
            if (m.matches()) {
                try {
                    UUID cruiseId = UUID.fromString(m.group(1));
                    var rows = jdbc.queryForList("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
                    if (!rows.isEmpty() && rows.get(0) != null) {
                        String rev = String.valueOf(rows.get(0));
                        response.getHeaders().set("X-Cruise-Revision", rev);
                        response.getHeaders().setETag("\"" + rev + "\"");
                    }
                } catch (IllegalArgumentException ignored) {
                    // Not a valid UUID path segment
                }
            }
        }
        return body;
    }
}

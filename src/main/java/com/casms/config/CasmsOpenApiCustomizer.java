package com.casms.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.tags.Tag;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Standardizes all CASMS OpenAPI operations and schemas cleanly at documentation generation time
 * without altering any runtime URL, HTTP method, validation, or security behavior.
 */
@Component
public class CasmsOpenApiCustomizer implements OperationCustomizer, OpenApiCustomizer {

    private static final Pattern INTERNAL_TASK_CODE = Pattern.compile(
            "(?i)\\b(?:BE|FE|SUP|CR|POS|FIN|FLOW|SPEC|RG|OIM|R\\d{2})[-_]?[A-Z]*\\d+(?:[-_][A-Z0-9]+)*\\b\\s*[:\\-–—]?\\s*");

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        Class<?> controller = handlerMethod.getBeanType();
        CasmsOpenApiMetadata.ControllerMapping mapping = CasmsOpenApiMetadata.resolve(method);

        // 1. Standardize Tag (never allow auto-generated *-controller tags)
        operation.setTags(List.of(mapping.tag()));

        // 2. Resolve HTTP method & full path for accurate security/status documentation
        String httpMethod = resolveHttpMethod(method);
        String fullPath = resolveFullPath(controller, method);
        boolean isPublic = isPublicEndpoint(httpMethod, fullPath, controller, method);
        boolean isWebhook = fullPath.contains("/webhook");
        boolean isPosDevice = controller.getPackageName().startsWith("com.casms.pos");
        boolean isBinary = isBinaryOrStreaming(method);
        boolean isRetired410 = isRetiredGone(controller, method);

        // 3. Clean & enrich summary + description (Vietnamese with diacritics, no internal task codes)
        String cleanSummary = cleanInternalCodes(operation.getSummary());
        if (cleanSummary == null || cleanSummary.isBlank() || isGenericSummary(cleanSummary)) {
            cleanSummary = generateVietnameseSummary(httpMethod, method.getName(), mapping.tag());
        }
        operation.setSummary(cleanSummary);

        String baseDesc = cleanInternalCodes(operation.getDescription());
        String enrichedDesc = buildRichVietnameseDescription(
                baseDesc, cleanSummary, httpMethod, fullPath, controller, method,
                mapping, isPublic, isWebhook, isPosDevice, isRetired410);
        operation.setDescription(enrichedDesc);

        if (isRetired410) {
            operation.setDeprecated(true);
        }

        // 4. Security documentation (do NOT inherit bearerAuth on public or webhook endpoints)
        if (isPublic || isWebhook) {
            operation.setSecurity(List.of());
        }

        // 5. Flatten Pageable parameter into page / size / sort query params matching Spring MVC binding
        if (hasPageableParameter(method)) {
            flattenPageableParameters(operation);
        }

        // 6. Enrich headers (If-Match, Idempotency-Key) & path/query parameters
        enrichParameters(operation, method);

        // 7. Standardize HTTP responses (preserving binary/streaming/multipart/webhook contracts)
        enrichResponses(operation, httpMethod, method, isPublic, isWebhook, isBinary, isRetired410);

        return operation;
    }

    @Override
    public void customise(OpenAPI openApi) {
        if (openApi.getPaths() == null) return;

        // 1. Collect actually used tags & enforce globally unique, stable operationIds
        Set<String> usedTags = new LinkedHashSet<>();
        Map<String, Integer> opIdCounts = new HashMap<>();

        openApi.getPaths().forEach((path, pathItem) -> {
            for (Map.Entry<PathItem.HttpMethod, Operation> entry : pathItem.readOperationsMap().entrySet()) {
                Operation op = entry.getValue();
                if (op.getTags() != null) {
                    usedTags.addAll(op.getTags());
                }
                String baseId = op.getOperationId();
                if (baseId == null || baseId.isBlank()) {
                    baseId = entry.getKey().name().toLowerCase(Locale.ROOT) + "_" + path.replaceAll("[^a-zA-Z0-9]+", "_");
                }
                int count = opIdCounts.merge(baseId, 1, Integer::sum);
                if (count > 1) {
                    op.setOperationId(baseId + "_" + count);
                } else {
                    op.setOperationId(baseId);
                }
            }
        });

        // 2. Replace OpenAPI top-level tags with clean, sorted canonical tags + Vietnamese descriptions
        List<Tag> canonicalTags = usedTags.stream()
                .sorted(Comparator.naturalOrder())
                .map(name -> new Tag().name(name).description(CasmsOpenApiMetadata.describeTag(name)))
                .toList();
        openApi.setTags(canonicalTags);

        // 3. Enrich common DTO schema property descriptions (currency, timezone, UUID, revision, codes)
        if (openApi.getComponents() != null && openApi.getComponents().getSchemas() != null) {
            openApi.getComponents().getSchemas().forEach((schemaName, schema) -> enrichSchemaProperties(schema));
        }
    }

    private void flattenPageableParameters(Operation operation) {
        List<Parameter> params = operation.getParameters() == null
                ? new ArrayList<>() : new ArrayList<>(operation.getParameters());
        params.removeIf(p -> p != null && ("pageable".equalsIgnoreCase(p.getName())
                || (p.getSchema() != null && p.getSchema().get$ref() != null
                && p.getSchema().get$ref().endsWith("/Pageable"))));

        boolean hasPage = params.stream().anyMatch(p -> "page".equals(p.getName()));
        boolean hasSize = params.stream().anyMatch(p -> "size".equals(p.getName()));
        boolean hasSort = params.stream().anyMatch(p -> "sort".equals(p.getName()));

        if (!hasPage) {
            IntegerSchema pageSchema = new IntegerSchema();
            pageSchema.setDefault(0);
            pageSchema.setMinimum(BigDecimal.ZERO);
            params.add(new Parameter()
                    .name("page").in("query").required(false)
                    .description("Chỉ số trang bắt đầu từ 0 (mặc định: 0).")
                    .schema(pageSchema));
        }
        if (!hasSize) {
            IntegerSchema sizeSchema = new IntegerSchema();
            sizeSchema.setDefault(20);
            sizeSchema.setMinimum(BigDecimal.ONE);
            sizeSchema.setMaximum(BigDecimal.valueOf(100));
            params.add(new Parameter()
                    .name("size").in("query").required(false)
                    .description("Số bản ghi mỗi trang (mặc định: 20, tối đa: 100).")
                    .schema(sizeSchema));
        }
        if (!hasSort) {
            ArraySchema sortSchema = new ArraySchema();
            StringSchema itemSchema = new StringSchema();
            itemSchema.setExample("createdAt,desc");
            sortSchema.setItems(itemSchema);
            params.add(new Parameter()
                    .name("sort").in("query").required(false)
                    .description("Tiêu chí sắp xếp dạng `field,asc|desc` (có thể truyền nhiều lần, ví dụ: `createdAt,desc`).")
                    .schema(sortSchema));
        }
        operation.setParameters(params);
    }

    private void enrichParameters(Operation operation, Method method) {
        if (operation.getParameters() == null) return;
        for (Parameter p : operation.getParameters()) {
            if (p == null || p.getName() == null) continue;
            if (p.getDescription() != null && !p.getDescription().isBlank()) continue;
            String name = p.getName();
            String lower = name.toLowerCase(Locale.ROOT);
            if ("if-match".equals(lower)) {
                p.setDescription("Giá trị revision hiện tại của tài nguyên để kiểm tra khóa lạc quan (optimistic locking). Trả 409 nếu revision đã cũ.");
                p.setExample("1");
            } else if ("idempotency-key".equals(lower)) {
                p.setDescription("Khóa chống trùng lặp yêu cầu khi retry (1–255 ký tự). Cùng khóa và payload trả lại kết quả cũ; khác payload trả 409.");
                p.setExample("req-20261209-0001");
            } else if (lower.endsWith("id") || "id".equals(lower)) {
                p.setDescription("Mã định danh UUID của " + humanizeFieldName(name) + ".");
            } else if (lower.endsWith("code") || "code".equals(lower)) {
                p.setDescription("Mã nghiệp vụ duy nhất của " + humanizeFieldName(name) + ".");
            } else if (lower.contains("status")) {
                p.setDescription("Trạng thái lọc theo quy trình nghiệp vụ.");
            } else if (lower.contains("date") || lower.contains("from") || lower.contains("to")) {
                p.setDescription("Mốc ngày/giờ theo chuẩn ISO-8601 (múi giờ nghiệp vụ Asia/Ho_Chi_Minh).");
            } else if (lower.contains("revision")) {
                p.setDescription("Số phiên bản (revision) kỳ vọng để kiểm soát cập nhật đồng thời.");
            } else {
                p.setDescription("Tham số " + name + " phục vụ truy vấn/xử lý nghiệp vụ.");
            }
        }
    }

    private void enrichResponses(Operation operation, String httpMethod, Method method,
                                 boolean isPublic, boolean isWebhook, boolean isBinary, boolean isRetired410) {
        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }

        // Ensure success status code reflects @ResponseStatus if declared
        ResponseStatus rs = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
        String successCode = rs != null ? String.valueOf(rs.value().value()) : "200";
        if (isRetired410) {
            addResponseIfAbsent(responses, "410",
                    "API legacy đã ngừng áp dụng (410 Gone). Xem phần mô tả để chuyển sang API V3 thay thế.", false);
            return;
        }
        if (responses.get(successCode) != null && (responses.get(successCode).getDescription() == null
                || responses.get(successCode).getDescription().isBlank()
                || "OK".equals(responses.get(successCode).getDescription()))) {
            responses.get(successCode).setDescription(isBinary
                    ? "Thành công — trả dữ liệu nhị phân/stream/tệp tin theo đúng Content-Type gốc."
                    : "Thành công — trả dữ liệu theo cấu trúc ApiResponse<T>.");
        }

        boolean isMutation = List.of("POST", "PUT", "PATCH", "DELETE").contains(httpMethod);
        if (isMutation || (operation.getParameters() != null && !operation.getParameters().isEmpty())) {
            addResponseIfAbsent(responses, "400",
                    "Dữ liệu đầu vào hoặc định dạng tham số không hợp lệ (`VALIDATION_FAILED` / `INVALID_REQUEST_BODY` / `INVALID_PARAMETER`).",
                    true);
        }
        if (!isPublic && !isWebhook) {
            addResponseIfAbsent(responses, "401",
                    "Chưa xác thực hoặc Bearer JWT không hợp lệ/hết hạn (`AUTH_REQUIRED`; filter bảo mật có thể trả body rỗng kèm header `WWW-Authenticate: Bearer`).",
                    true);
            addResponseIfAbsent(responses, "403",
                    "Không đủ vai trò, quyền hạn hoặc phạm vi tài nguyên (`ACCESS_DENIED`; khi thiếu hoàn toàn header Authorization, SecurityConfig trả 403 với body rỗng).",
                    true);
        }
        if (hasPathVariable(method)) {
            addResponseIfAbsent(responses, "404",
                    "Không tìm thấy tài nguyên theo mã định danh đã cung cấp (`RESOURCE_NOT_FOUND`).",
                    true);
        }
        if (isMutation || hasHeader(method, "If-Match") || hasHeader(method, "Idempotency-Key")) {
            addResponseIfAbsent(responses, "409",
                    "Xung đột trạng thái nghiệp vụ, trùng mã, hoặc lệch phiên bản khóa lạc quan (`STALE_REVISION` / `DUPLICATE_CODE`).",
                    true);
            addResponseIfAbsent(responses, "422",
                    "Dữ liệu đúng định dạng nhưng vi phạm điều kiện nghiệp vụ hiện hành.",
                    true);
        }
        addResponseIfAbsent(responses, "500",
                "Lỗi hệ thống không mong muốn; phản hồi kèm mã truy vết (`traceId`) để đối chiếu log.",
                true);
    }

    private void addResponseIfAbsent(ApiResponses responses, String code, String description, boolean useErrorSchema) {
        if (responses.containsKey(code)) return;
        ApiResponse resp = new ApiResponse().description(description);
        if (useErrorSchema) {
            Schema<?> errSchema = new Schema<>().$ref("#/components/schemas/ApiResponseVoid");
            resp.setContent(new Content().addMediaType("application/json", new MediaType().schema(errSchema)));
        }
        responses.addApiResponse(code, resp);
    }

    private String buildRichVietnameseDescription(
            String existingDesc, String summary, String httpMethod, String fullPath,
            Class<?> controller, Method method, CasmsOpenApiMetadata.ControllerMapping mapping,
            boolean isPublic, boolean isWebhook, boolean isPosDevice, boolean isRetired410) {
        StringBuilder sb = new StringBuilder();
        if (existingDesc != null && !existingDesc.isBlank()) {
            sb.append(existingDesc.trim()).append("\n\n");
        } else {
            sb.append(summary).append(" trong phân hệ **").append(mapping.tag()).append("**.\n\n");
        }

        if (isRetired410) {
            sb.append("> **Lưu ý Legacy / 410 Gone:** Endpoint này thuộc mô hình cũ và đã ngừng hỗ trợ. ")
              .append("Vui lòng sử dụng nhóm API V3 tương ứng trong `07. Cruise Planning` hoặc `06. Services & Activities`.\n\n");
        }

        // Security & Authorization section
        sb.append("**Xác thực & Phân quyền:** ");
        String preAuth = resolvePreAuthorizeExpression(controller, method);
        if (isWebhook) {
            sb.append("Webhook đối soát thanh toán (công khai theo chữ ký/header xác thực của cổng thanh toán, không dùng JWT người dùng).");
        } else if (isPublic) {
            sb.append("API công khai (không yêu cầu JWT Bearer token).");
        } else if (isPosDevice) {
            sb.append("Yêu cầu JWT phiên nhân viên / thiết bị POS gắn khu vực (quyền POS được kiểm tra theo phiên thiết bị và phạm vi khu vực/chuyến, không phải quyền toàn cục).");
        } else {
            sb.append("Yêu cầu JWT Bearer token (`Authorization: Bearer <token>`).");
        }

        if (preAuth != null && !preAuth.isBlank() && !preAuth.equalsIgnoreCase("permitAll()")) {
            sb.append(" Điều kiện kiểm tra thực tế: `").append(preAuth).append("`");
            if (preAuth.contains(" and ") && !preAuth.contains(" or ")) {
                sb.append(" *(yêu cầu thỏa mãn đồng thời — AND)*");
            } else if (preAuth.contains(" or ") && !preAuth.contains(" and ")) {
                sb.append(" *(chỉ cần thỏa mãn một trong các điều kiện — OR)*");
            } else if (preAuth.contains(" and ") && preAuth.contains(" or ")) {
                sb.append(" *(kết hợp điều kiện AND/OR theo đúng biểu thức Spring Security)*");
            }
            sb.append(".");
        }

        // Concurrency / Idempotency notes
        List<String> constraints = new ArrayList<>();
        if (hasHeader(method, "If-Match")) {
            constraints.add("Bắt buộc truyền header `If-Match` mang revision hiện tại để chống ghi đè đồng thời (trả 409 nếu stale).");
        }
        if (hasHeader(method, "Idempotency-Key")) {
            constraints.add("Hỗ trợ header `Idempotency-Key` để đảm bảo an toàn khi gửi lại yêu cầu.");
        }
        if (hasPageableParameter(method)) {
            constraints.add("Hỗ trợ phân trang chuẩn Spring MVC qua các tham số query `page`, `size`, `sort`.");
        }
        if (!constraints.isEmpty()) {
            sb.append("\n\n**Điều kiện kỹ thuật:** ").append(String.join(" ", constraints));
        }

        return sb.toString();
    }

    @SuppressWarnings("rawtypes")
    private void enrichSchemaProperties(Schema<?> schema) {
        Map<String, Schema> props = schema.getProperties();
        if (props == null || props.isEmpty()) return;
        props.forEach((propName, propSchema) -> {
            if (propSchema == null || (propSchema.getDescription() != null && !propSchema.getDescription().isBlank())) {
                return;
            }
            String lower = propName.toLowerCase(Locale.ROOT);
            if (lower.endsWith("vnd")) {
                propSchema.setDescription("Số tiền tính bằng đồng Việt Nam (VND).");
            } else if (lower.equals("currency") || lower.equals("currencycode") || lower.equals("salecurrency")) {
                propSchema.setDescription("Mã tiền tệ chuẩn ISO-4217 (mặc định nghiệp vụ: VND, hỗ trợ hiển thị USD).");
            } else if (lower.endsWith("revision") || lower.equals("revision")) {
                propSchema.setDescription("Số phiên bản khóa lạc quan (optimistic locking revision).");
            } else if (lower.endsWith("at") || lower.endsWith("datetime") || lower.endsWith("timestamp")) {
                propSchema.setDescription("Thời điểm theo chuẩn ISO-8601 (UTC; quy đổi hiển thị theo múi giờ Asia/Ho_Chi_Minh).");
            } else if (lower.endsWith("date")) {
                propSchema.setDescription("Ngày nghiệp vụ theo định dạng YYYY-MM-DD (múi giờ Asia/Ho_Chi_Minh).");
            } else if (lower.endsWith("id")) {
                propSchema.setDescription("Mã định danh UUID.");
            } else if (lower.endsWith("code")) {
                propSchema.setDescription("Mã nghiệp vụ duy nhất.");
            } else if (lower.equals("status")) {
                propSchema.setDescription("Trạng thái hiện tại trong vòng đời nghiệp vụ.");
            }
        });
    }

    private String resolvePreAuthorizeExpression(Class<?> controller, Method method) {
        PreAuthorize methodAuth = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
        PreAuthorize classAuth = AnnotatedElementUtils.findMergedAnnotation(controller, PreAuthorize.class);
        if (methodAuth != null && classAuth != null) {
            if (methodAuth.value().equals(classAuth.value())) return methodAuth.value();
            return methodAuth.value(); // Method-level @PreAuthorize overrides class-level in Spring Security
        }
        if (methodAuth != null) return methodAuth.value();
        if (classAuth != null) return classAuth.value();
        return null;
    }

    private boolean isPublicEndpoint(String httpMethod, String fullPath, Class<?> controller, Method method) {
        // Any endpoint that explicitly binds @AuthenticationPrincipal or Authorization header requires JWT
        // and must NEVER be marked public (security=[]) in Swagger UI.
        if (hasAuthPrincipalOrAuthorizationHeader(method)) {
            return false;
        }
        String preAuth = resolvePreAuthorizeExpression(controller, method);
        if (preAuth != null && preAuth.toLowerCase(Locale.ROOT).contains("permitall")) {
            return true;
        }
        if ("POST".equals(httpMethod) && (
                fullPath.equals("/auth/login")
                        || fullPath.equals("/auth/booking-account/activate")
                        || fullPath.equals("/auth/employee-account/activate"))) {
            return true;
        }
        if (fullPath.equals("/booking/available-cabins")
                || fullPath.equals("/booking/3d-available-cabins")
                || fullPath.equals("/booking/lookup")
                || fullPath.startsWith("/booking/lookup/")
                || fullPath.equals("/booking/recovery")
                || fullPath.equals("/payment/sepay/webhook")
                || fullPath.equals("/payment/guest/promo/validate")
                || fullPath.startsWith("/api/v1/payments/webhooks/")
                || fullPath.matches("^/cruise/[^/]+/service-packages/available$")
                || fullPath.matches("^/cruise/[^/]+/insurance/optional-addons$")) {
            return true;
        }
        if ("GET".equals(httpMethod) && (
                fullPath.equals("/edge/health")
                        || fullPath.equals("/payment/sepay/config")
                        || fullPath.equals("/payment/sepay/config/surcharge")
                        || fullPath.equals("/api/v1/currencies")
                        || fullPath.equals("/api/v1/exchange-rates")
                        || fullPath.equals("/api/v1/currency-conversion")
                        || fullPath.startsWith("/booking/quotes/")
                        || fullPath.equals("/usd-display-rate")
                        || fullPath.equals("/cruise") || fullPath.startsWith("/cruise/")
                        || fullPath.equals("/destinations") || fullPath.startsWith("/destinations/")
                        || fullPath.equals("/ports") || fullPath.startsWith("/ports/")
                        || fullPath.startsWith("/ships/")
                        || fullPath.equals("/itineraries") || fullPath.startsWith("/itineraries/")
                        || fullPath.startsWith("/cruise-stops/")
                        || fullPath.startsWith("/decks/")
                        || fullPath.startsWith("/cabins/")
                        || fullPath.equals("/servicepackage/packages") || fullPath.startsWith("/servicepackage/packages/"))) {
            // Only public if method does NOT require specific @PreAuthorize
            return preAuth == null;
        }
        if ("POST".equals(httpMethod) && (
                fullPath.equals("/booking")
                        || fullPath.equals("/booking/quotes")
                        || fullPath.equals("/booking/cabin-price-preview"))) {
            return true;
        }
        return false;
    }

    private boolean hasAuthPrincipalOrAuthorizationHeader(Method method) {
        for (var param : method.getParameters()) {
            if (param.isAnnotationPresent(org.springframework.security.core.annotation.AuthenticationPrincipal.class)
                    || com.casms.security.principal.CasmsPrincipal.class.isAssignableFrom(param.getType())) {
                return true;
            }
            RequestHeader rh = param.getAnnotation(RequestHeader.class);
            if (rh != null) {
                String n = !rh.value().isBlank() ? rh.value() : rh.name();
                if ("Authorization".equalsIgnoreCase(n)) return true;
            }
        }
        return false;
    }

    private boolean isRetiredGone(Class<?> controller, Method method) {
        if ("LegacyTripScheduleVersionController".equals(controller.getSimpleName())) return true;
        ResponseStatus rs = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
        return rs != null && rs.value() == HttpStatus.GONE;
    }

    private boolean isBinaryOrStreaming(Method method) {
        Class<?> rt = method.getReturnType();
        if (StreamingResponseBody.class.isAssignableFrom(rt)
                || Resource.class.isAssignableFrom(rt)
                || byte[].class.equals(rt)) {
            return true;
        }
        String generic = method.getGenericReturnType().getTypeName();
        return generic.contains("StreamingResponseBody")
                || generic.contains("byte[]")
                || generic.contains("org.springframework.core.io.Resource");
    }

    private boolean hasPageableParameter(Method method) {
        for (Class<?> pt : method.getParameterTypes()) {
            if (Pageable.class.isAssignableFrom(pt)) return true;
        }
        return false;
    }

    private boolean hasPathVariable(Method method) {
        for (var param : method.getParameters()) {
            if (param.isAnnotationPresent(org.springframework.web.bind.annotation.PathVariable.class)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasHeader(Method method, String headerName) {
        for (var param : method.getParameters()) {
            RequestHeader rh = param.getAnnotation(RequestHeader.class);
            if (rh != null) {
                String n = !rh.value().isBlank() ? rh.value() : rh.name();
                if (headerName.equalsIgnoreCase(n)) return true;
            }
        }
        return false;
    }

    private String resolveHttpMethod(Method method) {
        if (AnnotatedElementUtils.hasAnnotation(method, GetMapping.class)) return "GET";
        if (AnnotatedElementUtils.hasAnnotation(method, PostMapping.class)) return "POST";
        if (AnnotatedElementUtils.hasAnnotation(method, PutMapping.class)) return "PUT";
        if (AnnotatedElementUtils.hasAnnotation(method, PatchMapping.class)) return "PATCH";
        if (AnnotatedElementUtils.hasAnnotation(method, DeleteMapping.class)) return "DELETE";
        RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (rm != null && rm.method().length > 0) return rm.method()[0].name();
        return "GET";
    }

    private String resolveFullPath(Class<?> controller, Method method) {
        String classPath = "";
        RequestMapping classRm = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        if (classRm != null && classRm.path().length > 0) classPath = classRm.path()[0];
        String methodPath = "";
        RequestMapping methodRm = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (methodRm != null && methodRm.path().length > 0) methodPath = methodRm.path()[0];
        String combined = (classPath + "/" + methodPath).replaceAll("/+", "/");
        if (!combined.startsWith("/")) combined = "/" + combined;
        if (combined.length() > 1 && combined.endsWith("/")) combined = combined.substring(0, combined.length() - 1);
        return combined;
    }

    private String cleanInternalCodes(String text) {
        if (text == null) return null;
        String cleaned = INTERNAL_TASK_CODE.matcher(text).replaceAll("").trim();
        return cleaned.replaceAll("\\s{2,}", " ");
    }

    private boolean isGenericSummary(String s) {
        String lower = s.toLowerCase(Locale.ROOT).trim();
        return lower.equals("thực hiện thao tác") || lower.equals("xử lý thông tin") || lower.length() < 4;
    }

    private String generateVietnameseSummary(String httpMethod, String methodName, String tag) {
        String lower = methodName.toLowerCase(Locale.ROOT);
        String subject = humanizeMethodSubject(methodName, tag);
        if (lower.startsWith("list") || lower.startsWith("getall") || lower.startsWith("search") || lower.startsWith("find")) {
            return "Tra cứu danh sách " + subject;
        }
        if (lower.startsWith("get") || lower.startsWith("detail") || lower.startsWith("read") || lower.startsWith("view") || lower.startsWith("options") || lower.startsWith("summary") || lower.startsWith("preview")) {
            return "Xem thông tin " + subject;
        }
        if (lower.startsWith("create") || lower.startsWith("add") || lower.startsWith("register") || lower.startsWith("import")) {
            return "Tạo mới " + subject;
        }
        if (lower.startsWith("update") || lower.startsWith("edit") || lower.startsWith("save") || lower.startsWith("put") || lower.startsWith("replace") || lower.startsWith("set")) {
            return "Cập nhật " + subject;
        }
        if (lower.startsWith("delete") || lower.startsWith("remove") || lower.startsWith("unassign")) {
            return "Gỡ bỏ / xóa " + subject;
        }
        if (lower.startsWith("approve") || lower.startsWith("confirm") || lower.startsWith("activate")) {
            return "Phê duyệt / kích hoạt " + subject;
        }
        if (lower.startsWith("retire") || lower.startsWith("archive") || lower.startsWith("deactivate") || lower.startsWith("cancel") || lower.startsWith("withdraw")) {
            return "Ngừng áp dụng / hủy " + subject;
        }
        if (lower.startsWith("submit") || lower.startsWith("dispatch")) {
            return "Gửi duyệt / bàn giao " + subject;
        }
        if (lower.startsWith("export") || lower.startsWith("download") || lower.startsWith("print")) {
            return "Xuất / tải dữ liệu " + subject;
        }
        return switch (httpMethod) {
            case "GET" -> "Tra cứu " + subject;
            case "POST" -> "Thực thi nghiệp vụ " + subject;
            case "PUT", "PATCH" -> "Cập nhật " + subject;
            case "DELETE" -> "Xóa " + subject;
            default -> "Thao tác " + subject;
        };
    }

    private String humanizeMethodSubject(String methodName, String tag) {
        String spaced = methodName.replaceAll("([a-z])([A-Z])", "$1 $2")
                .replaceAll("^(get|list|create|update|delete|remove|save|put|post|patch|approve|confirm|activate|retire|archive|cancel|submit)\\s*", "")
                .trim();
        if (spaced.isBlank()) return tag;
        return spaced + " (" + tag + ")";
    }

    private String humanizeFieldName(String name) {
        String cleaned = name.replaceAll("(?i)Id$", "").replaceAll("(?i)Code$", "");
        if (cleaned.isBlank()) return "tài nguyên";
        return cleaned.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
    }
}

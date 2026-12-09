package com.casms.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.media.BooleanSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;

import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;

@Configuration
public class OpenApiConfig {

    static {
        SpringDocUtils.getConfig()
                .replaceWithSchema(
                        LocalTime.class,
                        new StringSchema()
                                .type("string")
                                .format("time")
                                .example("14:30:00")
                                .pattern("^([01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d$"));
    }

    @Value("${server.servlet.context-path:/api}")
    private String contextPath;

    private final CasmsOpenApiCustomizer casmsOpenApiCustomizer;

    public OpenApiConfig(CasmsOpenApiCustomizer casmsOpenApiCustomizer) {
        this.casmsOpenApiCustomizer = casmsOpenApiCustomizer;
    }

    @Bean
    public OpenAPI customOpenAPI() {
        final String securitySchemeName = "bearerAuth";

        Schema<?> apiErrorSchema = new ObjectSchema()
                .description("Cấu trúc phản hồi lỗi chuẩn ApiResponse<Void> từ GlobalExceptionHandler.")
                .properties(Map.of(
                        "success", new BooleanSchema().example(false).description("Luôn là false khi có lỗi."),
                        "code", new StringSchema().example("VALIDATION_FAILED").description("Mã lỗi nghiệp vụ hoặc kỹ thuật ổn định."),
                        "error", new StringSchema().example("Dữ liệu đầu vào không hợp lệ.").description("Thông báo lỗi chi tiết bằng tiếng Việt hoặc tiếng Anh."),
                        "details", new ObjectSchema().description("Chi tiết bổ sung (ví dụ blockers[], fieldErrors, affectedPackages[]) nếu có."),
                        "timestamp", new StringSchema().format("date-time").description("Thời điểm phát sinh lỗi theo chuẩn ISO-8601 UTC.")
                ));

        return new OpenAPI()
                .info(
                        new Info()
                                .title("CASMS — Cruise Administration & Management System API")
                                .description("""
                                        Tài liệu API chuẩn hóa cho Hệ thống Quản trị & Điều hành Du thuyền **CASMS** (Modular Monolith).

                                        ### Quy ước xác thực & phân quyền
                                        - Nhấn **Authorize** và nhập Bearer JWT (`Authorization: Bearer <token>`) cho các API bảo mật.
                                        - **API công khai** không yêu cầu JWT (đã gỡ yêu cầu `bearerAuth` khỏi từng operation tương ứng).
                                        - **POS & thiết bị tại khu vực:** Quyền POS gắn với phiên thiết bị và phạm vi khu vực/chuyến, không phải quyền toàn cục của nhân viên.
                                        - **Phản hồi bảo mật từ SecurityFilter:** Khi thiếu header `Authorization`, bộ lọc có thể trả HTTP `403` với body rỗng; khi Bearer token không hợp lệ, trả HTTP `401` kèm `WWW-Authenticate: Bearer`.

                                        ### Quy ước dữ liệu & khóa đồng thời
                                        - **Tiền tệ:** VND là đơn vị hạch toán chuẩn (số nguyên VND cho giá V3), USD dùng cho hiển thị tham chiếu.
                                        - **Thời gian:** Lưu trữ ISO-8601 UTC; ngày hiệu lực nghiệp vụ tính theo múi giờ `Asia/Ho_Chi_Minh`.
                                        - **Khóa lạc quan & chống trùng:** Các thao tác nhạy cảm sử dụng header `If-Match` (revision) hoặc `Idempotency-Key`.
                                        """)
                                .version("2.0.0")
                                .contact(new Contact().name("CASMS Development Team").email("contact@casms.com"))
                                .license(new License().name("Apache 2.0").url("https://www.apache.org/licenses/LICENSE-2.0.html")))
                .servers(List.of(new Server().url(contextPath).description("CASMS API Server (Context Path)")))
                .addSecurityItem(new SecurityRequirement().addList(securitySchemeName))
                .components(
                        new Components()
                                .addSchemas("ApiResponseVoid", apiErrorSchema)
                                .addSecuritySchemes(
                                        securitySchemeName,
                                        new SecurityScheme()
                                                .name(securitySchemeName)
                                                .type(SecurityScheme.Type.HTTP)
                                                .scheme("bearer")
                                                .bearerFormat("JWT")
                                                .description("Nhập JWT Bearer token để xác thực các API bảo mật.")));
    }

    private GroupedOpenApi buildGroup(String groupSlug, String displayName) {
        var builder = GroupedOpenApi.builder()
                .group(groupSlug)
                .displayName(displayName)
                .pathsToMatch("/**")
                .addOperationCustomizer(casmsOpenApiCustomizer)
                .addOpenApiCustomizer(casmsOpenApiCustomizer);
        if (!CasmsOpenApiMetadata.GRP_00_ALL.equals(displayName)) {
            builder.addOpenApiMethodFilter(method ->
                    displayName.equals(CasmsOpenApiMetadata.resolve(method).group()));
        }
        return builder.build();
    }

    @Bean public GroupedOpenApi group00All() { return buildGroup("00-all", CasmsOpenApiMetadata.GRP_00_ALL); }
    @Bean public GroupedOpenApi group01Auth() { return buildGroup("01-auth-identity", CasmsOpenApiMetadata.GRP_01_AUTH); }
    @Bean public GroupedOpenApi group02Fleet() { return buildGroup("02-fleet", CasmsOpenApiMetadata.GRP_02_FLEET); }
    @Bean public GroupedOpenApi group03Ship3dBle() { return buildGroup("03-ship-3d-ble", CasmsOpenApiMetadata.GRP_03_3D_BLE); }
    @Bean public GroupedOpenApi group04Ports() { return buildGroup("04-ports-destinations", CasmsOpenApiMetadata.GRP_04_PORTS); }
    @Bean public GroupedOpenApi group05Suppliers() { return buildGroup("05-suppliers-workforce", CasmsOpenApiMetadata.GRP_05_SUPPLIERS); }
    @Bean public GroupedOpenApi group06Services() { return buildGroup("06-services-activities", CasmsOpenApiMetadata.GRP_06_SERVICES); }
    @Bean public GroupedOpenApi group07CruisePlanning() { return buildGroup("07-cruise-planning", CasmsOpenApiMetadata.GRP_07_CRUISE_PLANNING); }
    @Bean public GroupedOpenApi group08Booking() { return buildGroup("08-booking-contracts", CasmsOpenApiMetadata.GRP_08_BOOKING); }
    @Bean public GroupedOpenApi group09Passenger() { return buildGroup("09-passenger", CasmsOpenApiMetadata.GRP_09_PASSENGER); }
    @Bean public GroupedOpenApi group10Operations() { return buildGroup("10-cruise-operations", CasmsOpenApiMetadata.GRP_10_OPERATIONS); }
    @Bean public GroupedOpenApi group11Pos() { return buildGroup("11-pos-inventory", CasmsOpenApiMetadata.GRP_11_POS); }
    @Bean public GroupedOpenApi group12Finance() { return buildGroup("12-finance-settlement", CasmsOpenApiMetadata.GRP_12_FINANCE); }
    @Bean public GroupedOpenApi group13Admin() { return buildGroup("13-system-admin", CasmsOpenApiMetadata.GRP_13_ADMIN); }
    @Bean public GroupedOpenApi group99Legacy() { return buildGroup("99-legacy", CasmsOpenApiMetadata.GRP_99_LEGACY); }
}

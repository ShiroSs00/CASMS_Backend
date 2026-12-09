package com.casms.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiStandardizationTest {

    private static final Pattern TECHNICAL_TAG = Pattern.compile(".*-controller$", Pattern.CASE_INSENSITIVE);
    private static final Pattern INTERNAL_TASK_CODE = Pattern.compile(
            "(?i)\\b(?:BE|FE|SUP|CR|POS|FIN|FLOW|SPEC|RG|OIM)-\\d+\\b");

    @Test
    @DisplayName("All 103 RestControllers and ~984 operations pass OpenAPI standardization, grouping, security, Pageable & unique operationId checks")
    void allControllersAndOperationsStandardized() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<BeanDefinition> defs = scanner.findCandidateComponents("com.casms");
        assertTrue(defs.size() >= 100, "Expected >= 100 RestControllers, found " + defs.size());

        CasmsOpenApiCustomizer customizer = new CasmsOpenApiCustomizer();
        OpenApiConfig config = new OpenApiConfig(customizer);
        OpenAPI openApi = config.customOpenAPI();
        openApi.setPaths(new Paths());

        Set<String> validGroups = new HashSet<>(CasmsOpenApiMetadata.allGroups());
        validGroups.remove(CasmsOpenApiMetadata.GRP_00_ALL);

        int totalOperations = 0;
        int pageableOperations = 0;
        int publicOperations = 0;
        int legacy410Operations = 0;
        Map<String, Integer> groupCounts = new HashMap<>();
        Set<String> observedTags = new LinkedHashSet<>();

        for (BeanDefinition bd : defs) {
            Class<?> controllerClass = Class.forName(bd.getBeanClassName());
            for (Method m : controllerClass.getDeclaredMethods()) {
                RequestMapping rm = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (rm == null) continue;
                totalOperations++;

                CasmsOpenApiMetadata.ControllerMapping mapping = CasmsOpenApiMetadata.resolve(m);
                assertTrue(validGroups.contains(mapping.group()),
                        "Invalid group for " + controllerClass.getSimpleName() + "." + m.getName() + ": " + mapping.group());
                assertFalse(TECHNICAL_TAG.matcher(mapping.tag()).matches(),
                        "Technical *-controller tag not allowed: " + mapping.tag());
                groupCounts.merge(mapping.group(), 1, Integer::sum);

                // Build simulated SpringDoc Operation & customize
                Operation op = new Operation();
                op.setOperationId(m.getName());
                op.setResponses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")));
                if (hasPageable(m)) {
                    pageableOperations++;
                    op.setParameters(List.of(new Parameter().name("pageable").in("query")));
                }

                HandlerMethod hm = new HandlerMethod(new Object(), m) {
                    @Override
                    public Class<?> getBeanType() {
                        return controllerClass;
                    }
                };
                Operation customized = customizer.customize(op, hm);

                // 1. Tag checks
                assertNotNull(customized.getTags());
                assertEquals(1, customized.getTags().size());
                String tag = customized.getTags().getFirst();
                assertFalse(TECHNICAL_TAG.matcher(tag).matches(), "Technical tag leaked: " + tag);
                observedTags.add(tag);

                // 2. Summary & description checks (Vietnamese, non-blank, no internal task codes)
                assertNotNull(customized.getSummary());
                assertFalse(customized.getSummary().isBlank(), "Blank summary on " + controllerClass.getSimpleName() + "." + m.getName());
                assertFalse(INTERNAL_TASK_CODE.matcher(customized.getSummary()).find(),
                        "Internal task code in summary: " + customized.getSummary());
                assertNotNull(customized.getDescription());
                assertTrue(customized.getDescription().contains("Xác thực & Phân quyền"),
                        "Missing auth documentation on " + controllerClass.getSimpleName() + "." + m.getName());

                // 3. Pageable flattening check
                if (hasPageable(m)) {
                    List<String> pNames = customized.getParameters().stream().map(Parameter::getName).toList();
                    assertFalse(pNames.contains("pageable"), "Raw pageable param still present on " + m.getName());
                    assertTrue(pNames.containsAll(List.of("page", "size", "sort")),
                            "Missing page/size/sort on " + controllerClass.getSimpleName() + "." + m.getName());
                }

                // 4. Public / Legacy counters
                if (customized.getSecurity() != null && customized.getSecurity().isEmpty()) {
                    publicOperations++;
                }
                if (Boolean.TRUE.equals(customized.getDeprecated())) {
                    legacy410Operations++;
                    assertTrue(customized.getResponses().containsKey("410"), "Missing 410 response on retired " + m.getName());
                }

                // Register into synthetic OpenAPI paths for global deduplication check
                String syntheticPath = "/" + controllerClass.getSimpleName() + "/" + m.getName() + "/" + totalOperations;
                openApi.getPaths().addPathItem(syntheticPath, new PathItem().get(customized));
            }
        }

        // Run global OpenApiCustomizer
        customizer.customise(openApi);

        // Verify all 15 groups (01..13 + 99) are populated & 0 duplicate operationIds
        assertTrue(totalOperations >= 900, "Expected >= 900 operations, got " + totalOperations);
        assertTrue(pageableOperations >= 20, "Expected >= 20 Pageable operations, got " + pageableOperations);
        assertTrue(publicOperations >= 20, "Expected >= 20 public operations, got " + publicOperations);
        assertTrue(legacy410Operations >= 8, "Expected >= 8 retired 410 operations, got " + legacy410Operations);
        for (String grp : validGroups) {
            assertTrue(groupCounts.getOrDefault(grp, 0) > 0, "Empty business group: " + grp);
        }

        // Verify all 15 GroupedOpenApi beans instantiate cleanly
        List<org.springdoc.core.models.GroupedOpenApi> beans = List.of(
                config.group00All(), config.group01Auth(), config.group02Fleet(), config.group03Ship3dBle(),
                config.group04Ports(), config.group05Suppliers(), config.group06Services(),
                config.group07CruisePlanning(), config.group08Booking(), config.group09Passenger(),
                config.group10Operations(), config.group11Pos(), config.group12Finance(),
                config.group13Admin(), config.group99Legacy());
        assertEquals(15, beans.size());
        assertEquals(CasmsOpenApiMetadata.allGroups(), beans.stream().map(org.springdoc.core.models.GroupedOpenApi::getDisplayName).toList());
        for (var b : beans) {
            assertTrue(b.getGroup().matches("^[0-9]{2}-[a-z0-9-]+$"), "Group URL slug must be URL-safe: " + b.getGroup());
        }

        System.out.printf("OPENAPI_METRICS controllers=%d operations=%d tags=%d groups=%d pageable=%d public=%d legacy410=%d%n",
                defs.size(), totalOperations, observedTags.size(), beans.size(), pageableOperations, publicOperations, legacy410Operations);

        // Verify all 9 Cruise tags are present
        for (String cruiseTag : List.of(
                CasmsOpenApiMetadata.TAG_CRUISE_PLANNING,
                CasmsOpenApiMetadata.TAG_CRUISE_ITINERARY,
                CasmsOpenApiMetadata.TAG_CRUISE_PROGRAMS,
                CasmsOpenApiMetadata.TAG_CRUISE_PRICING,
                CasmsOpenApiMetadata.TAG_CRUISE_STAFFING,
                CasmsOpenApiMetadata.TAG_CRUISE_APPROVAL,
                CasmsOpenApiMetadata.TAG_CRUISE_INSURANCE,
                CasmsOpenApiMetadata.TAG_CRUISE_REGULATIONS,
                CasmsOpenApiMetadata.TAG_CRUISE_OPERATIONS)) {
            assertTrue(observedTags.contains(cruiseTag), "Missing required Cruise tag: " + cruiseTag);
        }

        // Verify 0 duplicate operationIds
        Set<String> seenOpIds = new HashSet<>();
        openApi.getPaths().values().forEach(pi -> pi.readOperations().forEach(op ->
                assertTrue(seenOpIds.add(op.getOperationId()), "Duplicate operationId: " + op.getOperationId())));

        // Verify top-level OpenAPI tags all have Vietnamese descriptions & 0 technical names
        assertNotNull(openApi.getTags());
        assertEquals(observedTags.size(), openApi.getTags().size());
        for (var t : openApi.getTags()) {
            assertFalse(TECHNICAL_TAG.matcher(t.getName()).matches());
            assertNotNull(t.getDescription());
            assertFalse(t.getDescription().isBlank());
        }
    }

    @Test
    @DisplayName("Swagger JWT security: /auth/login and account activations are public; /auth/me, /auth/refresh, /auth/logout require bearerAuth + 401/403")
    void authEndpointsSecurityClassification() throws Exception {
        CasmsOpenApiCustomizer customizer = new CasmsOpenApiCustomizer();
        Class<?> authCls = Class.forName("com.casms.identity.controller.AuthController");

        // POST /auth/login -> public (security=[])
        Operation loginOp = customizeMethod(customizer, authCls, "login");
        assertNotNull(loginOp.getSecurity());
        assertTrue(loginOp.getSecurity().isEmpty(), "/auth/login must be public (security=[])");

        // GET /auth/me, POST /auth/refresh, POST /auth/logout -> MUST inherit bearerAuth (security != []) and document 401 & 403
        for (String name : List.of("me", "refreshToken", "logout")) {
            Operation op = customizeMethod(customizer, authCls, name);
            assertNull(op.getSecurity(), "/auth/" + name + " must inherit global bearerAuth security (not security=[])");
            assertTrue(op.getResponses().containsKey("401"), "/auth/" + name + " must document 401");
            assertTrue(op.getResponses().containsKey("403"), "/auth/" + name + " must document 403");
        }

        // POST /auth/booking-account/activate & /auth/employee-account/activate -> public (security=[])
        for (String clsName : List.of(
                "com.casms.identity.controller.BookingAccountController",
                "com.casms.identity.controller.EmployeeActivationController")) {
            Operation actOp = customizeMethod(customizer, Class.forName(clsName), "activate");
            assertNotNull(actOp.getSecurity());
            assertTrue(actOp.getSecurity().isEmpty(), clsName + ".activate must be public");
        }
    }

    private Operation customizeMethod(CasmsOpenApiCustomizer customizer, Class<?> cls, String methodName) {
        Method target = java.util.Arrays.stream(cls.getDeclaredMethods())
                .filter(m -> m.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
        Operation op = new Operation();
        op.setOperationId(methodName);
        op.setResponses(new ApiResponses().addApiResponse("200", new ApiResponse().description("OK")));
        HandlerMethod hm = new HandlerMethod(new Object(), target) {
            @Override
            public Class<?> getBeanType() {
                return cls;
            }
        };
        return customizer.customize(op, hm);
    }

    private boolean hasPageable(Method m) {
        for (Class<?> pt : m.getParameterTypes()) {
            if (Pageable.class.isAssignableFrom(pt)) return true;
        }
        return false;
    }
}

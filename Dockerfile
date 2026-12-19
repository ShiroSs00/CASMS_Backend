# syntax=docker/dockerfile:1
# ==============================================================================
# CASMS Backend — Single Official Clean Core Multi-Stage Dockerfile
# Builds ONLY be01a/pom.xml and be01a/src/ into Java 21 non-root runtime.
# ==============================================================================

FROM maven:3.9.9-eclipse-temurin-21 AS builder

WORKDIR /build

# Copy only the root aggregator and Clean Core module
COPY pom.xml ./pom.xml
COPY be01a/pom.xml ./be01a/pom.xml
COPY be01a/src ./be01a/src

# Build executable Clean Core Spring Boot JAR (Java 21) and verify zero legacy migration leakage
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -f be01a/pom.xml -DskipTests package \
    && JAR_PATH="$(ls be01a/target/casms-be01a-*.jar | grep -v '\.original$' | head -n 1)" \
    && test -f "$JAR_PATH" \
    && jar tf "$JAR_PATH" | grep -q "^BOOT-INF/classes/db/core-migration/B40__casms_core_baseline.sql$" \
    && jar tf "$JAR_PATH" | grep -q "^BOOT-INF/classes/db/core-migration/V43__sc01f_r1_approved_snapshot_and_integrity.sql$" \
    && ! jar tf "$JAR_PATH" | grep -q "^BOOT-INF/classes/db/migration/" \
    && ! jar tf "$JAR_PATH" | grep -q "^BOOT-INF/classes/db/legacy-migration/" \
    && cp "$JAR_PATH" /build/casms-backend.jar

ARG GIT_COMMIT_SHA=bundle-no-git
ARG SOURCE_DIGEST=unknown
ARG REVISION_TRUSTED=false
ARG BUILD_TIMESTAMP=unknown
ARG APP_VERSION=0.0.1-SNAPSHOT

RUN { \
        echo "module=be01a"; \
        echo "artifact=com.casms:casms-be01a:${APP_VERSION}"; \
        echo "git_commit_sha=${GIT_COMMIT_SHA}"; \
        echo "source_digest=${SOURCE_DIGEST}"; \
        echo "revision_trusted=${REVISION_TRUSTED}"; \
        echo "build_timestamp=${BUILD_TIMESTAMP}"; \
        echo "java_version=21"; \
        echo "migration_location=classpath:db/core-migration"; \
    } > /build/BUILD_PROVENANCE.txt

FROM eclipse-temurin:21-jre-jammy AS runtime

ARG GIT_COMMIT_SHA=bundle-no-git
ARG SOURCE_DIGEST=unknown
ARG REVISION_TRUSTED=false
ARG BUILD_TIMESTAMP=unknown
ARG APP_VERSION=0.0.1-SNAPSHOT

LABEL org.opencontainers.image.title="CASMS Clean Core Backend" \
      org.opencontainers.image.description="Single official CASMS Clean Core Java 21 / Spring Boot 3.3.4 runtime (be01a)" \
      org.opencontainers.image.version="${APP_VERSION}" \
      org.opencontainers.image.revision="${GIT_COMMIT_SHA}" \
      org.opencontainers.image.created="${BUILD_TIMESTAMP}" \
      com.casms.module="be01a" \
      com.casms.runtime="clean-core" \
      com.casms.source_digest="${SOURCE_DIGEST}" \
      com.casms.revision_trusted="${REVISION_TRUSTED}"

RUN groupadd --gid 10001 casms \
    && useradd --uid 10001 --gid 10001 --create-home --shell /usr/sbin/nologin casms

WORKDIR /app

COPY --from=builder --chown=casms:casms /build/casms-backend.jar /app/casms-backend.jar
COPY --from=builder --chown=casms:casms /build/BUILD_PROVENANCE.txt /app/BUILD_PROVENANCE.txt

ENV SERVER_ADDRESS=0.0.0.0 \
    SERVER_PORT=8080 \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

USER casms:casms

HEALTHCHECK --interval=15s --timeout=5s --start-period=35s --retries=5 \
    CMD curl --connect-timeout 3 --max-time 5 -fsS http://127.0.0.1:${SERVER_PORT}/api/public/cruises >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/casms-backend.jar"]

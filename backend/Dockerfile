# syntax=docker/dockerfile:1.7

# Stage 1: Build Spring Boot executable JAR using the checked-in Gradle Wrapper
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY gradlew gradlew.bat settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY shared ./shared
COPY backend ./backend
COPY mobile/measurement ./mobile/measurement

RUN sed -i '/:mobile:androidApp/d' settings.gradle.kts \
    && chmod +x ./gradlew \
    && ./gradlew :backend:bootJar --no-daemon -x test

# Stage 2: Minimal non-root JRE 21 runtime (NFR-SEC-002: zero secrets baked into image)
FROM eclipse-temurin:21-jre-alpine AS runtime
RUN apk add --no-cache curl \
    && addgroup -S signalboost \
    && adduser -S -G signalboost signalboost

WORKDIR /app
COPY --from=builder /workspace/backend/build/libs/*.jar /app/signalboost-backend.jar
RUN chown -R signalboost:signalboost /app

USER signalboost
ENV PORT=8080 \
    SIGNALBOOST_PERSISTENCE_MODE=memory \
    SIGNALBOOST_FLYWAY_ENABLED=false \
    SIGNALBOOST_AI_ENABLED=true \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${PORT}/api/v1/health" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/signalboost-backend.jar"]

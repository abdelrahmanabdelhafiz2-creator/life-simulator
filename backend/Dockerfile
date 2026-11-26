# Multi-stage Dockerfile for Life Simulator Backend
# Stage 1: Build stage
FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace

# Copy Maven wrapper and configuration files first to optimize Docker layer caching
COPY mvnw pom.xml ./
COPY .mvn .mvn

RUN chmod +x ./mvnw && ./mvnw -B -ntp dependency:go-offline || true

# Copy source code and build the executable jar
COPY src src
RUN ./mvnw -B -ntp clean package -DskipTests

# Stage 2: Minimal runtime stage
FROM eclipse-temurin:25-jre AS runner
WORKDIR /app

# Install curl for container health check
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*

# Run as non-root user for security
RUN groupadd -r appgroup && useradd -r -g appgroup -u 10001 appuser

# Copy built artifact from builder stage
COPY --from=builder --chown=appuser:appgroup /workspace/target/*.jar /app/app.jar

USER appuser:appgroup

# Support dynamic PORT environment variable (default 8080, Cloud Run overrides via PORT)
ENV PORT=8080
EXPOSE 8080

# Health check using Spring Boot Actuator
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD curl -fsS http://127.0.0.1:${PORT:-8080}/actuator/health || exit 1

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]

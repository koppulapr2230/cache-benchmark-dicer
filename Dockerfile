# Multi-stage build for cache-benchmark-dicer
# Stage 1: Build
FROM maven:3.9-eclipse-temurin-17 AS builder

WORKDIR /app

# Copy pom.xml first for dependency caching
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copy source and build
COPY src ./src
RUN mvn clean package -DskipTests -B

# Stage 2: Runtime
FROM eclipse-temurin:17-jre-alpine

WORKDIR /app

# Install curl for health checks
RUN apk add --no-cache curl

# Copy built artifact
COPY --from=builder /app/target/cache-benchmark.jar /app/cache-benchmark.jar

# Create non-root user
RUN addgroup -g 1000 benchmark && \
    adduser -u 1000 -G benchmark -s /bin/sh -D benchmark
USER benchmark

# Expose port
EXPOSE 8080

# Health check
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
    CMD curl -f http://localhost:8080/health || exit 1

# Default: Run server mode
ENV PORT=8080
ENV JAVA_OPTS="-Xms512m -Xmx1g"

# Entrypoint allows running different modes
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/cache-benchmark.jar $0 $@"]

# Default command: server mode
CMD ["server"]

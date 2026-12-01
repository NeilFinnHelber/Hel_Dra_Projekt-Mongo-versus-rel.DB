# ── Stage 1: Build ──────────────────────────────────────────────────────────
FROM eclipse-temurin:24-jdk AS builder

WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw dependency:go-offline -q

COPY src/ src/
RUN ./mvnw package -DskipTests -q

# ── Stage 2: Runtime ─────────────────────────────────────────────────────────
FROM eclipse-temurin:24-jre

LABEL maintainer="White Wolf Team" \
      description="White Wolf Video Store – Spring Boot Application"

WORKDIR /app

# Create a non-root user
RUN groupadd --system appgroup && useradd --system --gid appgroup appuser
USER appuser

COPY --from=builder /workspace/target/*.jar app.jar

# k6 (statisches binary) + skripte: das frontend kann den write benchmark starten,
# die app ruft dann "k6 run /app/k6/benchmark.js" auf (K6Launcher), gemessen wird in k6
COPY --from=grafana/k6:2.4.0 /usr/bin/k6 /usr/local/bin/k6
COPY k6/ /app/k6/

EXPOSE 8080

ENTRYPOINT ["java", \
            "-Djava.security.egd=file:/dev/./urandom", \
            "-jar", "app.jar"]

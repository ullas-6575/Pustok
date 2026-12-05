# Requires BuildKit (the default in current Docker) for the Maven cache mount.

# ---- build: JDK 17 + Maven ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
# Tests are not compiled or run here; CI runs "mvn verify" before the image is built.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -Dmaven.test.skip=true package

# ---- runtime: JRE 17, non-root ----
FROM eclipse-temurin:17-jre
RUN groupadd --system --gid 10001 pustok \
    && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin pustok
WORKDIR /app
COPY --from=build /build/target/*.jar app.jar
USER 10001:10001

ENV PORT=8081 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0"
EXPOSE 8081

# /actuator/health is public and answers 200 only while the application and its database are up.
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD test "$(curl -s -o /dev/null -w '%{http_code}' --max-time 4 "http://127.0.0.1:${PORT}/actuator/health")" = "200" || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]

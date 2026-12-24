# The combined app (every module in one process) for hosting on Render (DR-053, docs/DEPLOY.md).
# Render builds this file on its own servers; nothing here needs Docker on the developer machine.
# GitHub Actions builds it too and starts it with 512 MB of memory as a check (.github/workflows/ci.yml).

FROM eclipse-temurin:21-jdk AS build
# The Maven wrapper needs unzip: without it, mvnw silently downloads Maven's .tar.gz instead of the .zip, and
# the .zip's distributionSha256Sum (.mvn/wrapper/maven-wrapper.properties) then fails the checksum check.
# Build stage only; the runtime image below does not get it.
RUN apt-get update \
 && apt-get install -y --no-install-recommends unzip \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . .
RUN ./mvnw -B -ntp -q -DskipTests -pl apps/combined -am package \
 && cp apps/combined/target/tabletap.jar /app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 tabletap
USER tabletap
WORKDIR /app
COPY --from=build /app.jar /app/app.jar

# Combined mode with the production settings; every value comes from Render's environment variables, and
# the app refuses to start if a required one is missing (ProductionSettingsCheck).
ENV SPRING_PROFILES_ACTIVE=combined,prod

# Memory for a 512 MB instance with 0.1 CPU (Render's free type), with every JVM area capped (DR-053):
# heap 224 MB, metaspace 160 MB, compiled code 64 MB, thread stacks 512 KB (at most 50 request threads),
# off-heap buffers 32 MB. The serial collector needs no extra threads or memory, which suits one tenth of a
# CPU. Out of memory stops the process, so Render restarts it instead of leaving it half-working.
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -Xms128m -Xmx224m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=64m -Xss512k -XX:MaxDirectMemorySize=32m -XX:+ExitOnOutOfMemoryError"

# Render sets PORT (default 10000) and sends traffic there; application.yml reads it (server.port=${PORT}).
EXPOSE 10000
# Render's health check path: /actuator/health/readiness (set in the Render dashboard; docs/DEPLOY.md).
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

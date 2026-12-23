# One image per microservices-mode service, built inside Docker (no local Maven needed):
#   docker build -f docker/service.Dockerfile --build-arg SERVICE=ordering-service -t tabletap/ordering-service .
# Used by docker-compose.microservices.yml. Optional: nothing in local development requires Docker.
FROM eclipse-temurin:21-jdk AS build
ARG SERVICE
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -ntp -q -DskipTests -pl "apps/${SERVICE}" -am package \
 && cp "apps/${SERVICE}/target/${SERVICE}-0.1.0-SNAPSHOT.jar" /app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 tabletap
USER tabletap
COPY --from=build /app.jar /app/app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

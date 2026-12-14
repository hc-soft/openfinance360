# syntax=docker/dockerfile:1
# Empty unless the build passes the repository .git as the "git" context.
FROM scratch AS git

FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies > /dev/null
COPY src src
ARG RELEASE_VERSION=""
ARG GIT_COMMIT=""
# Commit shown in the app: GIT_COMMIT (CI) or the repository's .git, given as the "git" build context
# by docker-compose.yml. Without either, the version shows "-dev".
RUN --mount=type=bind,from=git,target=/git \
    if [ -z "$GIT_COMMIT" ] && [ -f /git/HEAD ]; then \
      head=$(cat /git/HEAD); \
      case "$head" in \
        ref:*) ref=${head#ref: }; \
               if [ -f "/git/$ref" ]; then GIT_COMMIT=$(cat "/git/$ref"); \
               elif [ -f /git/packed-refs ]; then GIT_COMMIT=$(grep " $ref\$" /git/packed-refs | cut -d' ' -f1); fi ;; \
        *) GIT_COMMIT=$head ;; \
      esac; \
    fi; \
    echo "$GIT_COMMIT" | cut -c1-7 > /tmp/commit
RUN GIT_COMMIT=$(cat /tmp/commit) ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:25-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/build/libs/openfinance360.jar app.jar
USER app
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s CMD curl -fsS http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

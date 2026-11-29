# syntax=docker/dockerfile:1
# Build context: repository root (the backend depends on :core:protocol).

FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace

# Gradle wrapper and build definition first, so dependency downloads are cached.
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY core/protocol/build.gradle.kts core/protocol/
COPY backend/build.gradle.kts backend/
# Gradle 9 requires every project in settings.gradle.kts to have a directory. The backend uses only
# :core:protocol, so the others are empty (no build script, so not even the Android plugin is applied).
RUN mkdir -p core/mesh core/crypto core/lifesignal app
RUN chmod +x gradlew \
    && ./gradlew --no-daemon --console=plain :backend:dependencies > /dev/null

COPY core/protocol/src core/protocol/src
COPY backend/src backend/src
RUN ./gradlew --no-daemon --console=plain :backend:bootJar -x test

FROM eclipse-temurin:21-jre-noble
WORKDIR /app

RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build --chown=app:app /workspace/backend/build/libs/backend.jar app.jar
USER app

EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

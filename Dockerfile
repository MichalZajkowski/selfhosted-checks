# --- build stage ---
FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /src
COPY settings.gradle.kts build.gradle.kts gradle.properties gradlew gradlew.bat ./
COPY gradle ./gradle
COPY src ./src
RUN chmod +x gradlew && ./gradlew --no-daemon test shadowJar

# --- runtime stage ---
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S -g 10001 selfhosted && adduser -S -u 10001 -G selfhosted selfhosted
WORKDIR /app
COPY --from=build /src/build/libs/selfhosted-checks.jar /app/selfhosted-checks.jar
USER selfhosted
ENTRYPOINT ["java", "-jar", "/app/selfhosted-checks.jar"]

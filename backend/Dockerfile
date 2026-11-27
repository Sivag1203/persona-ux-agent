# --- build ---
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q -DskipTests package && cp target/backend-*.jar /src/app.jar

# --- runtime: official Playwright for Java image (Chromium + OS dependencies matching Playwright 1.65.1) ---
FROM mcr.microsoft.com/playwright/java:v1.65.1-noble
WORKDIR /app
# The Playwright image ships OpenJDK 25; the project targets Java 21 LTS, so run on a Temurin 21 JRE.
COPY --from=eclipse-temurin:21-jre /opt/java/openjdk /opt/java/temurin-21
ENV JAVA_HOME=/opt/java/temurin-21 \
    PATH=/opt/java/temurin-21/bin:$PATH
COPY --from=build /src/app.jar /app/app.jar
# Browsers are pre-installed in the image; never download at runtime.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
    ARTIFACTS_DIR=/data/artifacts \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -Duser.timezone=UTC"
RUN mkdir -p /data/artifacts && chown -R pwuser:pwuser /data /app
USER pwuser
EXPOSE 8080
ENTRYPOINT ["/opt/java/temurin-21/bin/java", "-jar", "/app/app.jar"]

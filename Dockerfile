# syntax=docker/dockerfile:1
FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS build
WORKDIR /workspace
COPY gradlew build.gradle.kts settings.gradle.kts ./
COPY gradle/ gradle/
COPY src/ src/
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21.0.13.1_2-jre-noble
RUN groupadd --system --gid 10001 matrixcodes && \
    useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin matrixcodes
WORKDIR /app
COPY --from=build /workspace/build/libs/*.jar /app/application.jar
USER 10001:10001
ENV SERVER_ADDRESS=0.0.0.0 \
    SPRING_PROFILES_ACTIVE=stateless,prod
EXPOSE 8081
ENTRYPOINT ["java", "-Djava.awt.headless=true", "-jar", "/app/application.jar"]

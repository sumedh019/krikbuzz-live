FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src/main src/main
RUN --mount=type=cache,target=/root/.m2 sh mvnw -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build --chmod=0444 /build/target/*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENV SPRING_PROFILES_ACTIVE=production
HEALTHCHECK --start-period=60s --interval=10s --timeout=5s --retries=3 \
    CMD wget -Y off -q -T 4 -O /dev/null http://127.0.0.1:8080/internal/ready || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=60","-XX:+ExitOnOutOfMemoryError","-jar","app.jar"]

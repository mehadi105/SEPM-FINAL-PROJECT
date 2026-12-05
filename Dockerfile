FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

COPY pom.xml .
RUN mvn -B -ntp dependency:resolve dependency:resolve-plugins

COPY src ./src
RUN mvn -B -ntp clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S tenderhaat && adduser -S tenderhaat -G tenderhaat

COPY --from=builder /build/target/*.jar /app/app.jar
RUN chown tenderhaat:tenderhaat /app/app.jar

USER tenderhaat

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD sh -c 'PORT_NUM="${SERVER_PORT:-${PORT:-8080}}"; wget -q -O /dev/null "http://127.0.0.1:${PORT_NUM}/actuator/health" || exit 1'

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

# 【Java24升级】容器镜像升级为 Eclipse Temurin 24（构建与运行两阶段）
FROM maven:3.9.9-eclipse-temurin-24 AS build

WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -DskipTests package

FROM eclipse-temurin:24-jre

WORKDIR /app
COPY --from=build /workspace/target/peeragent-agent-0.1.0.jar /app/peeragent-agent.jar

ENV SERVER_PORT=8080
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/peeragent-agent.jar"]

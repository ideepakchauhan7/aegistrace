FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY gateway/pom.xml gateway/pom.xml
COPY demo-mcp-server/pom.xml demo-mcp-server/pom.xml
COPY gateway/src gateway/src
RUN mvn -B -pl gateway -am package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system aegistrace && useradd --system --gid aegistrace aegistrace
COPY --from=build /workspace/gateway/target/aegistrace-gateway-0.1.0-SNAPSHOT.jar /app/app.jar
USER aegistrace
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

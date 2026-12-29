FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY gateway/pom.xml gateway/pom.xml
COPY demo-mcp-server/pom.xml demo-mcp-server/pom.xml
COPY demo-mcp-server/src demo-mcp-server/src
RUN mvn -B -pl demo-mcp-server -am package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system aegistrace && useradd --system --gid aegistrace aegistrace
COPY --from=build /workspace/demo-mcp-server/target/aegistrace-demo-mcp-server-0.1.0-SNAPSHOT.jar /app/app.jar
USER aegistrace
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

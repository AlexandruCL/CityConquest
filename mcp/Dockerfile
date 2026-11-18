FROM eclipse-temurin:25-jdk AS build
WORKDIR /src/mcp
COPY mcp/mvnw mcp/pom.xml ./
COPY mcp/.mvn .mvn
COPY mcp/src src
COPY contracts/mcp/tools.json /src/contracts/mcp/tools.json
RUN sh ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/mcp/target/arena-mcp.jar app.jar
EXPOSE 8090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65", "-jar", "app.jar"]

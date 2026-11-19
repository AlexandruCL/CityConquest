FROM eclipse-temurin:25-jdk AS build
WORKDIR /src/query
COPY query/mvnw query/pom.xml ./
COPY query/.mvn .mvn
COPY query/src src
COPY contracts/openapi/query.yaml /src/contracts/openapi/query.yaml
RUN sh ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /src/query/target/arena-query.jar app.jar
EXPOSE 8085
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65", "-jar", "app.jar"]

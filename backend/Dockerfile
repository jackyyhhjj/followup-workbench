FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/followup.jar"]

FROM runtime AS from-package
COPY target/followup-workbench-*.jar /app/followup.jar

FROM runtime AS from-source
COPY --from=build /src/target/*.jar /app/followup.jar

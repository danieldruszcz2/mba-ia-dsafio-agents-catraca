FROM eclipse-temurin:21-jdk AS source
WORKDIR /workspace
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -ntp -q dependency:go-offline
COPY src src

FROM source AS build
RUN ./mvnw -B -ntp -q package -Dmaven.test.skip=true

FROM source AS gates
ENTRYPOINT ["./mvnw", "-B", "-ntp", "verify"]

FROM eclipse-temurin:21-jre AS app
RUN groupadd --system catraca && useradd --system --gid catraca --no-create-home catraca
WORKDIR /app
COPY --from=build /workspace/target/catraca.jar /app/app.jar
USER catraca
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]

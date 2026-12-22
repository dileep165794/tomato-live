FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 tomato
COPY --from=build /app/target/tomato-live.jar app.jar
USER tomato
EXPOSE 8080
# Small fixed heap: hosts bill by memory, and this app needs about 150 MB of it. Override with JAVA_OPTS.
ENV JAVA_OPTS="-XX:+UseSerialGC -Xms64m -Xmx400m -XX:MaxMetaspaceSize=160m -Xss512k"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

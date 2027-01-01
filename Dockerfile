FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B -ntp -DskipTests package
COPY docker/HealthCheck.java /build/HealthCheck.java
RUN javac --release 21 -d /probe HealthCheck.java

FROM gcr.io/distroless/java21-debian13:nonroot
WORKDIR /app
COPY --from=build /build/target/event-ticket-booking-engine-*.jar app.jar
COPY --from=build /probe/HealthCheck.class /probe/HealthCheck.class
USER 65532:65532
HEALTHCHECK --interval=10s --timeout=6s --start-period=45s --retries=5 \
    CMD ["java","-XX:+UseSerialGC","-Xmx24m","-cp","/probe","HealthCheck"]
CMD ["/app/app.jar"]

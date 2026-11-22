FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradle gradle
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
RUN ./gradlew dependencies --no-daemon -q
COPY src src
RUN ./gradlew bootJar --no-daemon -q && \
    java -Djarmode=tools -jar build/libs/ledger-*-SNAPSHOT.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25-jre
RUN groupadd -r ledger && useradd -r -g ledger -u 1001 ledger
WORKDIR /app
COPY --from=build --chown=ledger:ledger /src/extracted/dependencies/ ./
COPY --from=build --chown=ledger:ledger /src/extracted/spring-boot-loader/ ./
COPY --from=build --chown=ledger:ledger /src/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=ledger:ledger /src/extracted/application/ ./
USER ledger
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=15s --retries=3 \
    CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]

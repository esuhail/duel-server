# Two stages: a full JDK + Maven image builds the jar, a slim JRE image runs it.
# The runtime image has no compiler or build cache, so it's smaller (~200 MB
# vs ~600 MB) and has less attack surface.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
# Copy the pom first and resolve dependencies in their own layer: they change
# rarely, so code-only rebuilds reuse the cached layer.
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
# curl for the container health check; then drop apt's cache to keep the layer small.
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 1001 duel
COPY --from=build /app/target/duel-server-*.jar app.jar
USER duel
EXPOSE 8080
# Heap as a share of the container's memory limit. Overridable per deployment
# (the 1 GB-VM compose file lowers it), so it's an env var, not a fixed flag.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]

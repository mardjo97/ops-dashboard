# syntax=docker/dockerfile:1.7
# Lean remote build: BuildKit m2 cache + capped heap (avoids OOM on small VPS).

FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build

# Cap Maven/JVM so Quarkus augment doesn't thrash a small VPS (CPX11 ~2 vCPU)
ENV MAVEN_OPTS="-Xmx512m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC"

COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -T 1 -DskipTests -DskipITs -Dquarkus.analytics.disabled=true dependency:go-offline || true

COPY src ./src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -T 1 -DskipTests -DskipITs -Dquarkus.analytics.disabled=true package

# Runtime
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

# Docker CLI + compose from official image (fast, no apt docker repo)
COPY --from=docker:27-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker:27-cli /usr/local/libexec/docker/cli-plugins/ /usr/local/lib/docker/cli-plugins/

# git + openssh-client: UI Deploy runs `git pull` inside this container for git@ remotes
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates git openssh-client \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /data /tmp/docker-config \
    && ln -sf /usr/local/lib/docker/cli-plugins/docker-compose /usr/local/libexec/docker/cli-plugins/docker-compose 2>/dev/null || true \
    && test -x "${JAVA_HOME}/bin/java"

ENV JAVA_OPTS_APPEND="-Dquarkus.http.host=0.0.0.0 -Djava.util.logging.manager=org.jboss.logmanager.LogManager"
ENV OPS_DATA_DIR=/data
ENV OPS_DEPLOY_ROOT=/host/opt
ENV DOCKER_CONFIG=/tmp/docker-config

COPY --from=build /build/target/quarkus-app/lib/ /app/lib/
COPY --from=build /build/target/quarkus-app/*.jar /app/
COPY --from=build /build/target/quarkus-app/app/ /app/app/
COPY --from=build /build/target/quarkus-app/quarkus/ /app/quarkus/

USER root
EXPOSE 8090
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
  CMD curl -fsS http://127.0.0.1:8090/q/health/ready || exit 1
# Use JAVA_HOME explicitly — plain `java` was missing from PATH in this image layout
ENTRYPOINT ["bash", "-c", "exec \"$JAVA_HOME/bin/java\" $JAVA_OPTS_APPEND -jar /app/quarkus-run.jar"]

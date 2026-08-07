# Build
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

# Runtime (docker CLI for compose actions on host socket)
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl ca-certificates gnupg git \
    && install -m 0755 -d /etc/apt/keyrings \
    && curl -fsSL https://download.docker.com/linux/ubuntu/gpg | gpg --dearmor -o /etc/apt/keyrings/docker.gpg \
    && chmod a+r /etc/apt/keyrings/docker.gpg \
    && echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu jammy stable" > /etc/apt/sources.list.d/docker.list \
    && apt-get update \
    && apt-get install -y --no-install-recommends docker-ce-cli docker-compose-plugin \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -r ops && useradd -r -g ops ops \
    && mkdir -p /data && chown ops:ops /data

COPY --from=build --chown=ops:ops /build/target/quarkus-app/lib/ /app/lib/
COPY --from=build --chown=ops:ops /build/target/quarkus-app/*.jar /app/
COPY --from=build --chown=ops:ops /build/target/quarkus-app/app/ /app/app/
COPY --from=build --chown=ops:ops /build/target/quarkus-app/quarkus/ /app/quarkus/

ENV JAVA_OPTS_APPEND="-Dquarkus.http.host=0.0.0.0 -Djava.util.logging.manager=org.jboss.logmanager.LogManager"
ENV OPS_DATA_DIR=/data
ENV OPS_DEPLOY_ROOT=/opt

# Keep root so container can talk to docker.sock (host docker group). Tighten later if needed.
USER root
EXPOSE 8090
HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
  CMD curl -fsS http://127.0.0.1:8090/q/health/ready || exit 1
ENTRYPOINT ["bash", "-c", "exec java $JAVA_OPTS_APPEND -jar /app/quarkus-run.jar"]

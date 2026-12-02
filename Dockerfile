FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src/main ./src/main
RUN mvn -B -ntp -C -Dmaven.test.skip=true package

FROM node:22-bookworm-slim AS javascript

FROM eclipse-temurin:21-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg python3-venv \
    && rm -rf /var/lib/apt/lists/* \
    && python3 -m venv /opt/yt-dlp \
    && /opt/yt-dlp/bin/pip install --no-cache-dir 'yt-dlp[default]==2026.11.23'
COPY --from=javascript /usr/local/bin/node /usr/local/bin/node
ENV PATH="/opt/yt-dlp/bin:${PATH}" SERVER_ADDRESS=0.0.0.0
WORKDIR /app
COPY --from=build /build/target/workhub-backend-0.0.1-SNAPSHOT.jar app.jar
USER 10001:10001
EXPOSE 10000
ENTRYPOINT ["sh", "-c", "export SERVER_PORT=\"${SERVER_PORT:-${PORT:-10000}}\"; exec java -XX:MaxRAMPercentage=60.0 -jar /app/app.jar"]

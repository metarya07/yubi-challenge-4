FROM node:26.13.1-bookworm-slim@sha256:0042e17d232a87a2cd485be1da7900fca4d10a4ad11b29e9285da1d2e54798c9 AS frontend-build
WORKDIR /workspace/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/index.html ./
COPY frontend/src ./src
ENV VITE_API_URL=/api
RUN npm run build

FROM eclipse-temurin:25.0.2_10-jdk-jammy@sha256:66d861051c68d11df129f04ff7a2c6aac3974ae0da7cff9b4b438c8765a0e536 AS backend-build
ADD --checksum=sha256:5af3b743dd8b876b5c45da33b676251e5f1687712644abb4ee519ca56e1d89ce https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip /tmp/maven.zip
WORKDIR /opt/maven
RUN jar --extract --file /tmp/maven.zip
WORKDIR /workspace/src
COPY pom.xml ./
COPY backend ./backend
COPY resources ./resources
COPY --from=fixtures /calls.tsv /workspace/tests/fixtures/calls.tsv
COPY --from=frontend-build /workspace/frontend/dist/ ./resources/static/
RUN sh /opt/maven/apache-maven-3.9.16/bin/mvn -B -Dmaven.test.skip=true package

FROM eclipse-temurin:25.0.2_10-jre-jammy@sha256:d36843a6f1af5d0aca01ef3d926e2220444eb19fe38e1b23cef3d663ef29b306 AS runtime
WORKDIR /app
RUN mkdir audit-data && chown 10001:10001 audit-data
COPY --from=backend-build /workspace/src/target/voice-audit-1.0.0.jar ./app.jar
USER 10001:10001
ENV SERVER_ADDRESS=0.0.0.0 AUDIT_DATA_DIRECTORY=/app/audit-data
EXPOSE 8080
ENTRYPOINT ["java", "-Xmx512m", "-jar", "/app/app.jar"]

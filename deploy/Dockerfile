# Aufruf aus dem Hauptordner: docker build -f deploy/Dockerfile -t lauftakt-server .
FROM node:24-slim AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-fund --no-audit
COPY web/ ./
RUN npm run check && npm run build

FROM eclipse-temurin:21-jdk AS server
WORKDIR /build
COPY handy/json handy/json
COPY handy/kern handy/kern
COPY server server
RUN --mount=type=cache,target=/root/.gradle cd server && ./gradlew --no-daemon --console=plain :installDist

FROM eclipse-temurin:21-jre
RUN useradd --uid 1000 --user-group --no-create-home lauftakt 2>/dev/null || true \
    && install -d -o 1000 -g 1000 -m 700 /daten
COPY --from=server /build/server/build/install/lauftakt /app
COPY --from=web /web/dist /app/web
ENV PATH="/app/bin:${PATH}" \
    LAUFTAKT_DATEN=/daten \
    LAUFTAKT_WEB=/app/web \
    LAUFTAKT_OPTS="-XX:MaxRAMPercentage=60"
USER 1000:1000
VOLUME /daten
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s CMD \
    ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"ok\"' <&3"]
CMD ["lauftakt"]

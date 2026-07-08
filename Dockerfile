# ========== Dockerfile for support-copilot ==========
# 多阶段构建:第一阶段用 Maven 编译,第二阶段用精简 JRE 运行,最终镜像约 200MB。

# ---------- Stage 1: Build ----------
FROM maven:3.9-eclipse-temurin-17 AS builder

WORKDIR /build

# 先只拷 pom,利用 Docker 缓存依赖层(改代码不重下依赖)
COPY pom.xml ./
COPY support-copilot-common/pom.xml        ./support-copilot-common/
COPY support-copilot-domain/pom.xml        ./support-copilot-domain/
COPY support-copilot-intent/pom.xml        ./support-copilot-intent/
COPY support-copilot-rag/pom.xml           ./support-copilot-rag/
COPY support-copilot-search/pom.xml        ./support-copilot-search/
COPY support-copilot-reflection/pom.xml    ./support-copilot-reflection/
COPY support-copilot-graph/pom.xml         ./support-copilot-graph/
COPY support-copilot-web/pom.xml           ./support-copilot-web/

RUN mvn -B -ntp dependency:go-offline -DskipTests || true

# 拷源码并编译
COPY . .
RUN mvn -B -ntp clean package -DskipTests -pl support-copilot-web -am

# ---------- Stage 2: Runtime ----------
FROM eclipse-temurin:17-jre-alpine

LABEL org.opencontainers.image.title="support-copilot" \
      org.opencontainers.image.description="智能客服助手" \
      org.opencontainers.image.source="https://github.com/hmoob/support-copilot"

# curl 用于 healthcheck(wget 在 alpine 上对 HEAD 请求兼容性差)
RUN apk add --no-cache curl

WORKDIR /app

# 从 builder 阶段拷贝打包好的 jar
COPY --from=builder /build/support-copilot-web/target/support-copilot-web.jar /app/app.jar

# 容器内统一 UTC,应用层自己处理时区
ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/logs" \
    SERVER_PORT=8080

EXPOSE 8080

# 健康检查:每 30s 探测一次,启动给 60s 缓冲
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1

# logs 目录给 HeapDump 用
RUN mkdir -p /app/logs

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]

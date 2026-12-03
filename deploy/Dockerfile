# ============================================================
# llmai-app 生产镜像（多阶段构建）
#
# 用法：
#   docker build -f deploy/Dockerfile -t llmai-app:latest .
#   或在项目根执行：bash deploy/build.sh docker
#
# 注意：
#   - 构建上下文必须是【项目根目录】，因为要先 mvn package 再拷 jar。
#     只拷 app 模块会失败（依赖 llmai-common / llmai-agent 等模块的产物）。
#   - 运行镜像不含 Maven / JDK 源码，只含 JRE + jar，体积更小、攻击面更少。
# ============================================================

# ---------- 阶段 1：构建 ----------
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

# 先只拷 pom，利用 Docker 层缓存把依赖下载单独缓存一层。
# 改 .java 不会重新下依赖，能省几分钟。
COPY pom.xml ./
COPY llmai-annotation/pom.xml llmai-annotation/
COPY llmai-common/pom.xml     llmai-common/
COPY llmai-auth/pom.xml       llmai-auth/
COPY llmai-bot/pom.xml        llmai-bot/
COPY llmai-git/pom.xml        llmai-git/
COPY llmai-file/pom.xml       llmai-file/
COPY llmai-agent/pom.xml      llmai-agent/
COPY llmai-oa/pom.xml         llmai-oa/
COPY llmai-user/pom.xml       llmai-user/
COPY llmai-mes/pom.xml        llmai-mes/
COPY llmai-flowable/pom.xml   llmai-flowable/
COPY llmai-rbac/pom.xml       llmai-rbac/
COPY app/pom.xml              app/
RUN mvn -B -q dependency:go-offline -DskipTests || true

# 再拷源码（.dockerignore 已排除 target/ .git/ 等）
COPY . .

# 只打 app 及其依赖模块，跳过测试
RUN mvn -B clean package -DskipTests -pl app -am

# 校验产物是 fat jar（防 spring-boot-maven-plugin 未绑 repackage 时只出 81KB 普通 jar）
RUN JAR=$(ls app/target/llmai-app-*.jar | head -1) \
 && unzip -p "$JAR" META-INF/MANIFEST.MF | grep -q "Start-Class: com.yangyun.app.AppApplication" \
 && echo "✅ fat jar 校验通过: $JAR"


# ---------- 阶段 2：运行 ----------
FROM eclipse-temurin:21-jre-alpine

# tzdata：容器内时区设 Asia/Shanghai，否则日志时间与业务时间差 8 小时
RUN apk add --no-cache tzdata curl \
 && cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime \
 && echo "Asia/Shanghai" > /etc/timezone

WORKDIR /opt/llmai

# 只拷构建产物；.env 由运行时挂载或 env_file 注入，绝不烤进镜像
COPY --from=builder /build/app/target/llmai-app-*.jar ./llmai-app.jar

# 非 root 运行：容器逃逸时降低危害面
RUN addgroup -S llmai && adduser -S llmai -G llmai \
 && mkdir -p /opt/llmai/logs /opt/llmai/ai_image_files \
 && chown -R llmai:llmai /opt/llmai
USER llmai

EXPOSE 8081

# 健康检查：/actuator/health 已在 SecurityConfig 中免鉴权
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
    CMD curl -fsS http://localhost:${PORT:-8081}/actuator/health || exit 1

# 容器内存感知参数：让 JVM 按 cgroup 限额算堆，而不是按宿主机内存
ENTRYPOINT ["java", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:InitialRAMPercentage=50.0", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-Duser.timezone=Asia/Shanghai", \
    "-jar", "/opt/llmai/llmai-app.jar"]

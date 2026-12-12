# syntax=docker/dockerfile:1
# 多模块参数化构建：同一份 Dockerfile 产出 5 个服务镜像之一
#   SERVICE       必填，目标模块：gateway | user-service | data-service | ai-service | course-service
#   SERVICE_PORT  可选，容器暴露端口（须与该模块 application.yml 的 server.port 一致；默认 8080 = gateway）
#   APP_VERSION   可选，与父 pom <version> 保持一致（默认 1.0.0-SNAPSHOT）
# 示例：
#   docker build --build-arg SERVICE=gateway --build-arg SERVICE_PORT=8080 -t forcast/gateway:1.0.0-SNAPSHOT .

########## builder：编译打包 ##########
FROM maven:3.9.9-eclipse-temurin-8 AS builder
# 编译目标为 Java 8（父 pom：maven.compiler.release=8），builder 与目标字节码主版本一致
ARG SERVICE
ARG APP_VERSION=1.0.0-SNAPSHOT
WORKDIR /build

# 1) 先复制构建描述文件（父 pom + 全部子模块 pom；Maven reactor 建模需要模块 pom 齐全）
#    独立缓存层：依赖预下载只随 pom 变化失效，不随源码变化失效
COPY pom.xml ./
COPY gateway/pom.xml gateway/
COPY user-service/pom.xml user-service/
COPY data-service/pom.xml data-service/
COPY ai-service/pom.xml ai-service/
COPY course-service/pom.xml course-service/
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B dependency:go-offline -pl ${SERVICE}

# 2) 复制目标模块源码并打包（只构建目标模块，服务模块间无相互依赖）
#    跳过测试：测试套件依赖 Testcontainers/WireMock，需独立环境执行，由 CI 负责，不进镜像构建
COPY ${SERVICE}/src ${SERVICE}/src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B package -DskipTests -pl ${SERVICE} && \
    cp ${SERVICE}/target/${SERVICE}-${APP_VERSION}.jar /build/app.jar

########## runtime：精简运行时 ##########
FROM eclipse-temurin:8-jre-jammy AS runtime
# JRE 而非 JDK：产物是可执行 fat jar（spring-boot-maven-plugin repackage），java -jar 直接运行
ARG SERVICE_PORT=8080
ENV TZ=Asia/Shanghai \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0"

# 非 root 运行：固定工作目录、最小权限
RUN groupadd --system app && \
    useradd --system --gid app --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=builder --chown=app:app /build/app.jar app.jar

USER app
EXPOSE ${SERVICE_PORT}
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

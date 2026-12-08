# 运行阶段用的镜像。平时用只有 JRE 的小镜像；排查内存问题时换成完整 JDK（带 jcmd），见 docker-compose.diag.yml
ARG RUNTIME_IMAGE=eclipse-temurin:21-jre

# ===== 第一阶段：编译打包（"工厂"）=====
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 用阿里云 Maven 镜像，国内下载依赖快
COPY docker/maven-settings.xml /root/.m2/settings.xml
COPY pom.xml .
COPY src ./src

# --mount=type=cache：把下载的依赖缓存起来，下次构建不用重新下载
# -DskipTests：构建时不跑测试，因为测试要连数据库，构建环境里没有
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B package -DskipTests

# 把 jar 拆成 4 层
RUN cp target/*.jar application.jar && \
    java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ===== 第二阶段：运行（干净的小镜像，只有 JRE）=====
FROM ${RUNTIME_IMAGE}
WORKDIR /app

# 容器默认是 UTC 时区，不设的话 Java 里的 LocalDateTime.now() 会慢 8 小时
ENV TZ=Asia/Shanghai

# 按"变化频率"从低到高，一层一层复制
COPY --from=build /build/extracted/dependencies/ ./
COPY --from=build /build/extracted/spring-boot-loader/ ./
COPY --from=build /build/extracted/snapshot-dependencies/ ./
COPY --from=build /build/extracted/application/ ./

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "application.jar"]

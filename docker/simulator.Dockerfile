# 常驻演示用的司机模拟器：让线上大屏随时打开都有车在跑。
# 只在服务器上手动启用（见 docker-compose.yml 的 simulator 服务，profiles: demo）。
#
# 模拟器在 src/test 里，不会打进应用的 jar，所以单独编译：
# 第一阶段 test-compile 编出 test-classes，再只复制它用到的 Jackson（其余测试依赖用不到，不复制）；
# 第二阶段只放编译结果和这几个 jar，跑在 JRE 上。

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY docker/maven-settings.xml /root/.m2/settings.xml
COPY pom.xml .
COPY src ./src
# 和应用镜像共用同一个 Maven 依赖缓存，第二次构建不用重新下载
RUN --mount=type=cache,target=/root/.m2/repository \
    mvn -B -q test-compile dependency:copy-dependencies \
        -DincludeGroupIds=tools.jackson.core,com.fasterxml.jackson.core \
        -DoutputDirectory=target/sim-libs

FROM eclipse-temurin:21-jre
WORKDIR /sim
ENV TZ=Asia/Shanghai
COPY --from=build /build/target/test-classes ./classes
COPY --from=build /build/target/sim-libs ./libs
# 参数从环境变量 SIM_OPTS 传入（司机数、下单速度等），exec 让 java 成为 1 号进程，docker stop 时能收到信号正常退出
ENTRYPOINT ["sh", "-c", "exec java $SIM_OPTS -cp 'classes:libs/*' com.caojie.ridedispatch.simulator.DriverSimulator"]

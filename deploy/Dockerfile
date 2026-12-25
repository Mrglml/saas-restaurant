# 通用服务镜像：先在本机执行 `mvn -DskipTests package` 产出各模块 jar，再构建镜像
# 用法示例（在仓库根目录）：
#   docker build -f deploy/Dockerfile --build-arg JAR_FILE=saas-gateway/target/saas-gateway-2.0.0-SNAPSHOT.jar -t saas/saas-gateway:2.0.0-SNAPSHOT .
FROM eclipse-temurin:8-jre

WORKDIR /app

ARG JAR_FILE
COPY ${JAR_FILE} /app/app.jar

ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:MaxMetaspaceSize=256m" \
    TZ=Asia/Shanghai

EXPOSE 8100

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]

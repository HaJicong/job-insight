# 智岗罗盘后端镜像。构建上下文为仓库根目录（compose：context ../、dockerfile app/backend/Dockerfile），
# 上下文白名单见同目录 Dockerfile.dockerignore。
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY app/backend/pom.xml ./
COPY app/backend/src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -DskipTests package

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin jobcompass
WORKDIR /app
COPY --from=build /build/target/app.jar /app/app.jar
COPY prompts/ /app/prompts/
COPY domain_packs/it/ /app/domain_packs/it/
COPY eval/text2sql/questions.jsonl /app/eval/text2sql/questions.jsonl
ENV JI_PROMPTS_DIR=/app/prompts \
    JI_TEXT2SQL_QUESTIONS=/app/eval/text2sql/questions.jsonl
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

# Etapa 1: Build con Maven y OpenJDK 21
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .

RUN chmod +x ./mvnw && ./mvnw dependency:go-offline -B

COPY src src
RUN ./mvnw clean package -DskipTests

# Etapa 2: Imagen final de ejecucion
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Directorio /app/efs donde se monta el volumen real de Amazon EFS
RUN mkdir -p /app/efs && chmod 777 /app/efs

COPY --from=builder /workspace/target/ticket-service-3.0.0.jar app.jar

ENV PORT=8080 \
    EFS_PATH=/app/efs \
    AWS_REGION=us-east-1 \
    AWS_S3_BUCKET=duoc-tickets

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]

FROM node:24-alpine AS frontend
WORKDIR /src/frontend
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk AS backend
WORKDIR /src/backend
COPY backend/ ./
COPY docs/ /src/docs/
COPY --from=frontend /src/frontend/dist/ src/main/resources/static/
RUN ./mvnw -B -ntp package -Dmaven.test.skip=true

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=backend /src/backend/target/flowlab-0.1.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]

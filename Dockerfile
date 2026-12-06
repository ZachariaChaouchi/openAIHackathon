FROM maven:3.9-eclipse-temurin-21 AS dependencies
RUN mvn -B org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy \
    -Dartifact=org.postgresql:postgresql:42.7.14 -DoutputDirectory=/driver

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY *.java *.html *.properties ./
RUN mkdir /classes && javac --release 21 -encoding UTF-8 -d /classes *.java && \
    jar --create --file /PlateNotes.jar --main-class PlateNotes -C /classes . \
    layout.html recipes.html 2026-12-05.properties

FROM eclipse-temurin:21-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends libheif-examples libheif-plugin-libde265 && \
    command -v heif-convert && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /PlateNotes.jar .
COPY --from=dependencies /driver/*.jar /app/lib/
COPY plate-data /app/plate-data
COPY prod-ca-2021.crt .
ENV SEED_DATA_DIR=/app/plate-data CLOUD_REQUIRED=true
EXPOSE 8080
CMD ["java", "-cp", "/app/PlateNotes.jar:/app/lib/*", "PlateNotes"]

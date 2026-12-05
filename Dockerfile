FROM eclipse-temurin:21-jre
WORKDIR /app
COPY PlateNotes.jar .
ENV DATA_DIR=/data
EXPOSE 8080
CMD ["java","-jar","PlateNotes.jar"]

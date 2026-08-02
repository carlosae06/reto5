FROM apache/kafka:3.7.0
USER root
WORKDIR /app
COPY target/notifications-service-*.jar app.jar
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

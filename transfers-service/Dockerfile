FROM apache/kafka:3.7.0
USER root
WORKDIR /app
COPY target/transfers-service-*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM apache/kafka:3.7.0
USER root
WORKDIR /app
COPY target/gateway-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

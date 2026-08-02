FROM apache/kafka:3.7.0
USER root
WORKDIR /app
COPY target/modular-bank-java-*.jar app.jar
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

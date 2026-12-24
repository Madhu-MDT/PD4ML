FROM eclipse-temurin:17-jdk-jammy

RUN apt-get update && apt-get install -y --no-install-recommends \
    fontconfig \
    fonts-dejavu-core \
    fonts-liberation \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY lib ./lib
COPY src ./src
COPY ui ./ui
COPY samples ./samples

RUN mkdir -p build/classes output \
    && javac -cp "lib/pd4ml-4.2.0.jar" -d build/classes \
       src/main/java/com/example/pd4ml/Pd4mlRendererApp.java \
       src/main/java/com/example/pd4ml/Pd4mlWebServer.java

EXPOSE 8080

CMD ["java", "-Djava.awt.headless=true", "-cp", "build/classes:lib/pd4ml-4.2.0.jar", "com.example.pd4ml.Pd4mlWebServer"]

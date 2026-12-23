FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN mkdir -p out && javac -d out ParkingWebServer.java

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/out .
EXPOSE 8080
CMD ["java", "ParkingWebServer"]

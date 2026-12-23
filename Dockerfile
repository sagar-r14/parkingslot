FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY . .
RUN mkdir -p out && javac -d out ParkingGUI.java

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/out .
CMD ["java", "ParkingGUI"]

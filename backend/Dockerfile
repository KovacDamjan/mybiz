FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml maven-central-mirror.xml ./
COPY src src
RUN if mvn -B -C verify > /tmp/mybiz-maven.log 2>&1; then \
      cat /tmp/mybiz-maven.log; \
    else \
      cat /tmp/mybiz-maven.log; \
      grep -Eq 'repo[.]maven[.]apache[.]org.*status code: 429' /tmp/mybiz-maven.log || exit 1; \
      echo 'Maven Central rate limited this build; retrying verify via its Google Cloud mirror'; \
      mvn -B -C -U -s maven-central-mirror.xml verify; \
    fi
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/target/mybiz-0.1.0-SNAPSHOT.jar app.jar
COPY --from=build /src/target/classes/si/mybiz/directory/FursDirectorySync*.class /app/directory/si/mybiz/directory/
RUN install -d -m 0750 -o 10001 -g 10001 /app/partner-directory && touch /app/partner-directory/.mybiz
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]

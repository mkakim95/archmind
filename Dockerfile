# select image
FROM harbor.pulsar.kazdream.kz/general/maven:3.9 AS build

# copy the project files
COPY pom.xml ./pom.xml
COPY settings.xml /root/.m2/
COPY .mvn/docker-unzip /usr/local/bin/unzip

# build all dependencies for offline use
RUN chmod +x /usr/local/bin/unzip \
    && mvn dependency:go-offline -B

# copy the application files
COPY ./backend ./backend
COPY ./frontend ./frontend

# build for release
RUN NPM_CONFIG_FETCH_RETRIES=5 \
    NPM_CONFIG_FETCH_RETRY_FACTOR=2 \
    NPM_CONFIG_FETCH_RETRY_MINTIMEOUT=10000 \
    NPM_CONFIG_FETCH_RETRY_MAXTIMEOUT=120000 \
    mvn -Dmaven.test.skip=true package -U -X

FROM harbor.pulsar.kazdream.kz/general/openjdk:21
VOLUME /tmp
COPY --from=build target/*.jar app.jar
ENV JAVA_OPTS=""
ENTRYPOINT exec java $JAVA_OPTS -Djava.security.egd=file:/dev/./urandom -XX:+ExitOnOutOfMemoryError -jar /app.jar

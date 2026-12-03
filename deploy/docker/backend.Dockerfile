ARG CASECIRCUIT_JAVA_IMAGE=eclipse-temurin:25-jre
FROM ${CASECIRCUIT_JAVA_IMAGE}
WORKDIR /opt/casecircuit
COPY --chown=10001:10001 backend/target/casecircuit-api-0.2.0.jar app.jar
COPY deploy/docker/backend-health.sh /opt/casecircuit/backend-health.sh
USER 10001:10001
HEALTHCHECK --interval=20s --timeout=6s --start-period=30s --retries=3 CMD ["/bin/bash", "/opt/casecircuit/backend-health.sh"]
ENTRYPOINT ["java", "-jar", "/opt/casecircuit/app.jar"]

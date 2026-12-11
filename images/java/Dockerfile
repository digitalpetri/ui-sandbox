# check=skip=InvalidDefaultArgInFrom

# The desktop with one JDK, at /opt/java/<version>. bin/ui passes BASE, JDK and VERSION from
# images/java/versions.
ARG BASE
ARG JDK
FROM ${JDK} AS jdk

FROM ${BASE}
ARG VERSION
COPY --from=jdk /opt/java/openjdk /opt/java/${VERSION}
ENV JAVA_HOME=/opt/java/${VERSION} \
    PATH=/opt/java/${VERSION}/bin:${PATH}

ARG IMAGE=unknown
COPY --chmod=0644 <<EOF /etc/desktop/image
${IMAGE}
EOF

# Small HTTP echo server for the sample project. Writes /data/id once on first start and
# preserves it across `tools/ui down` and `up` via the service's `keep` list.
#
# Runs as root (the base image's default) because `tools/ui` stores kept files on the host at
# mode 0600 and copies them into the created container with `docker cp`, which sets owner 0:0.
FROM python:3.13.18-slim-trixie@sha256:168d3a5d10f2152f8e8d77b6843ac82c22a846cfefeef7afdf9aa630404e82a7

RUN install --directory --mode 0755 /data

COPY --chmod=0755 server.py /usr/local/bin/echo-server

WORKDIR /data

ENTRYPOINT ["python3", "-I", "/usr/local/bin/echo-server"]

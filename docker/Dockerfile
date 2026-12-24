# syntax=docker/dockerfile:1.7

FROM ubuntu:24.04 AS build

ARG HEX_VERSION=3.9.1
ARG HEX_SHA256=c954afdfa9cc596fe56c4b8cd4f7c48a72544ff62c453c1ab85669a2d8a5889e
ARG GIGAAM_VERSION=442d9ac7b0e71f6db48ad8021600a51bf48509c8
ARG GIGAAM_FILE=gigaam-v4-e2e-rnnt-Q8_0.gguf
ARG GIGAAM_SHA256=debd6179b9948beba5c60c0944285e577f732610dd50dee1233884e4b46e3e29

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl gcc libc6-dev \
    && rm -rf /var/lib/apt/lists/*

RUN curl -fsSL -o /usr/local/bin/hex \
        "https://github.com/anomalyco/hex/releases/download/v${HEX_VERSION}/hex-${HEX_VERSION}-linux-x64" \
    && echo "${HEX_SHA256}  /usr/local/bin/hex" | sha256sum -c - \
    && chmod 0755 /usr/local/bin/hex

RUN mkdir -p /opt/models \
    && curl -fsSL -o "/opt/models/${GIGAAM_FILE}" \
        "https://huggingface.co/handy-computer/gigaam-v4-e2e-rnnt-gguf/resolve/${GIGAAM_VERSION}/${GIGAAM_FILE}" \
    && echo "${GIGAAM_SHA256}  /opt/models/${GIGAAM_FILE}" | sha256sum -c -

COPY proxy.c /tmp/proxy.c
RUN gcc -O2 -s -o /usr/local/bin/proxy /tmp/proxy.c \
    && rm -f /tmp/proxy.c

FROM ubuntu:24.04

RUN apt-get update \
    && apt-get install -y --no-install-recommends libasound2t64 libvulkan1 libxkbcommon0 \
    && rm -rf /var/lib/apt/lists/* /usr/share/doc /usr/share/man /usr/share/locale/*

COPY --from=build /usr/local/bin/hex /usr/local/bin/proxy /usr/local/bin/
COPY --from=build /opt/models/gigaam-v4-e2e-rnnt-Q8_0.gguf /opt/models/
COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN sed -i 's/\r$//' /usr/local/bin/entrypoint.sh \
    && chmod 0755 /usr/local/bin/entrypoint.sh /usr/local/bin/proxy /usr/local/bin/hex \
    && mkdir -p /data /shared \
    && printf '{"transcription_device":"cpu"}\n' > /data/settings.json \
    && chown -R ubuntu:ubuntu /data /shared

ENV HOME=/home/ubuntu \
    HEX_APPLICATION_SUPPORT_DIR=/data \
    HEX_SHARED_DIR=/shared \
    HEX_MODEL_FILE=/opt/models/gigaam-v4-e2e-rnnt-Q8_0.gguf \
    HEX_MODEL_NAME="GigaAM v4" \
    HEX_MODEL_ID=custom-debd6179b9948beb \
    HEX_LANGUAGE=ru \
    HEX_PORT=47800

USER ubuntu
VOLUME ["/data"]
EXPOSE 47800
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]

#!/bin/sh
set -eu

DATA="${HEX_APPLICATION_SUPPORT_DIR:-/data}"
SHARED="${HEX_SHARED_DIR:-/shared}"
MODEL_FILE="${HEX_MODEL_FILE:-/opt/models/gigaam-v4-e2e-rnnt-Q8_0.gguf}"
MODEL_NAME="${HEX_MODEL_NAME:-GigaAM v4}"
MODEL_ID="${HEX_MODEL_ID:-custom-debd6179b9948beb}"
LANGUAGE="${HEX_LANGUAGE:-ru}"
PORT="${HEX_PORT:-47800}"

mkdir -p "$DATA/logs" "$SHARED"
DIGITS="${MODEL_ID#custom-}"

if [ ! -f "$DATA/models/custom/${DIGITS}.json" ] \
    || [ ! -f "$DATA/models/custom/${DIGITS}.gguf" ] \
    || [ ! -f "$DATA/models/custom/${DIGITS}.gguf.verified.json" ]; then
    echo "Importing ${MODEL_NAME} into ${DATA}..." >&2
    /usr/local/bin/hex model import "$MODEL_FILE" --name "$MODEL_NAME" >&2
fi

rm -f "$DATA/local-api.json"

/usr/local/bin/hex service >>"$DATA/logs/container.log" 2>&1 &
SVC_PID=$!
PROXY_PID=""

cleanup() {
    if [ -n "$PROXY_PID" ]; then kill "$PROXY_PID" 2>/dev/null || true; fi
    kill "$SVC_PID" 2>/dev/null || true
    wait 2>/dev/null || true
}
trap cleanup TERM INT

i=0
while [ "$i" -lt 300 ]; do
    [ -s "$DATA/local-api.json" ] && break
    if ! kill -0 "$SVC_PID" 2>/dev/null; then
        echo "hex service exited during startup:" >&2
        tail -n 40 "$DATA/logs/container.log" >&2 || true
        exit 1
    fi
    i=$((i + 1))
    sleep 0.2
done
if [ ! -s "$DATA/local-api.json" ]; then
    echo "hex service did not publish local-api.json" >&2
    exit 1
fi

INNER_PORT=$(sed -n 's/.*"port"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$DATA/local-api.json")
TOKEN=$(sed -n 's/.*"token"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "$DATA/local-api.json")
if [ -z "$INNER_PORT" ] || [ -z "$TOKEN" ]; then
    echo "could not read local-api.json" >&2
    exit 1
fi

ENDPOINT="$SHARED/hex-endpoint.json"
TMP="$ENDPOINT.tmp"
printf '{"url":"http://127.0.0.1:%s","port":%s,"token":"%s","model":"%s","language":"%s"}\n' \
    "$PORT" "$PORT" "$TOKEN" "$MODEL_ID" "$LANGUAGE" >"$TMP"
mv "$TMP" "$ENDPOINT"

/usr/local/bin/proxy 0.0.0.0 "$PORT" 127.0.0.1 "$INNER_PORT" >>"$DATA/logs/proxy.log" 2>&1 &
PROXY_PID=$!

wait "$SVC_PID" || true

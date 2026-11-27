#!/bin/sh
# Spike S3: push one full 32 MiB upload chunk through <base-url> and check it arrives intact.
# Usage: sh sync/spikes/s3/run.sh <base-url> <admin-token> [<web-ui-url>]
# <web-ui-url> (default <base-url>) is where to sign in and get a pairing code, for when Access guards the web UI.
# Pairs a throwaway Device "s3-spike" through the web UI (revoke it afterwards on the Devices page).
set -eu
BASE=${1:?base url}; ADMIN=${2:?admin token}; WEB=${3:-$BASE}
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
CHUNK=$((32 * 1024 * 1024))

curl -fsS -c "$W/jar" --data-urlencode "token=$ADMIN" -o /dev/null "$WEB/login"
CODE=$(curl -fsS -b "$W/jar" -X POST "$WEB/pairing-codes" | grep -o 'class="code">[A-Z0-9-]*' | cut -d'>' -f2)
TOKEN=$(curl -fsS -H 'Content-Type: application/json' -d "{\"code\":\"$CODE\",\"device_name\":\"s3-spike\",\"kind\":\"desktop\"}" "$BASE/api/v1/pair" | sed 's/.*"token":"\([0-9a-f]*\)".*/\1/')
AUTH="Authorization: Bearer $TOKEN"

{ printf '%%PDF-1.7\n'; head -c $((CHUNK - 9)) /dev/urandom; } > "$W/book.pdf"
SHA=$(sha256sum "$W/book.pdf" | cut -d' ' -f1)
START=$(curl -fsS -H "$AUTH" -H 'Content-Type: application/json' -d "{\"sha256\":\"$SHA\",\"size\":$CHUNK}" "$BASE/api/v1/uploads")
UP=$(echo "$START" | sed -n 's/.*"upload_id":"\([^"]*\)".*/\1/p')
[ -n "$UP" ] || { echo "unexpected start response: $START"; exit 1; }

echo "PUT 32 MiB chunk to $BASE"
curl -sS -o "$W/put.txt" -w 'HTTP %{http_code}, %{size_upload} bytes in %{time_total}s (%{speed_upload} B/s)\n' \
  -H "$AUTH" -H 'Content-Type: application/octet-stream' -X PUT --data-binary "@$W/book.pdf" "$BASE/api/v1/uploads/$UP/chunks/0"
cat "$W/put.txt"; echo
DONE=$(curl -sS -H "$AUTH" -X POST "$BASE/api/v1/uploads/$UP/complete")
echo "complete: $DONE"
BOOK=$(echo "$DONE" | sed -n 's/.*"book_id":"\([^"]*\)".*/\1/p')
[ -n "$BOOK" ] || exit 1
curl -fsS -H "$AUTH" -o "$W/back.pdf" "$BASE/api/v1/books/$BOOK/file"
[ "$(sha256sum "$W/back.pdf" | cut -d' ' -f1)" = "$SHA" ] && echo "S3 PASS: 32 MiB chunk round-tripped intact" || { echo "S3 FAIL: hash differs"; exit 1; }

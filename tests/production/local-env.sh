#!/bin/sh
# Generate a throwaway loopback configuration in a NEW private directory, outside the repo.
set -eu
umask 077
dir=${1:?Supply an unused absolute directory}
case "$dir" in /*) ;; *) exit 2 ;; esac
mkdir -m 700 "$dir"
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj /CN=localhost \
  -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' \
  -keyout "$dir/privkey.pem" -out "$dir/fullchain.pem" 2>/dev/null
# Only these files are mounted individually into the unprivileged container.
chmod 644 "$dir/privkey.pem" "$dir/fullchain.pem"
cat >"$dir/.env" <<VARS
POSTGRES_DB=krikbuzz
POSTGRES_USER=krikbuzz
POSTGRES_PASSWORD=$(openssl rand -hex 24)
DB_BOOTSTRAP_PASSWORD=$(openssl rand -hex 24)
JWT_SECRET=$(openssl rand -base64 32)
TLS_DIR=$dir
HTTPS_BIND=127.0.0.1
HTTPS_PORT=18443
ADMIN_NAME=Operator
ADMIN_EMAIL=admin@example.invalid
ADMIN_PASSWORD=$(openssl rand -hex 24)
GEMINI_API_KEY=
VARS

#!/usr/bin/env bash
set -euo pipefail

# Fetches an Admin Bearer JWT and writes it to monitoring/prometheus/token (gitignored).
# Prometheus re-reads /etc/prometheus/token automatically on every scrape.

APP_URL="${APP_URL:-http://localhost:8081}"
ADMIN_EMAIL="${ADMIN_EMAIL:-admin@demo.pustok.local}"
ADMIN_PASSWORD="${ADMIN_PASSWORD:-PustokDemo-2026}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOKEN_FILE="${SCRIPT_DIR}/prometheus/token"

jar="$(mktemp)"
trap 'rm -f "$jar"' EXIT

csrf="$(curl -fsS -c "$jar" "${APP_URL}/api/auth/csrf" | sed -E 's/.*"token":"([^"]+)".*/\1/')"
if [[ -z "$csrf" ]]; then
  echo "Failed to fetch CSRF token from ${APP_URL}/api/auth/csrf" >&2
  exit 1
fi

response="$(curl -fsS -b "$jar" -H "X-XSRF-TOKEN: ${csrf}" -H "Content-Type: application/json" \
  -d "{\"email\":\"${ADMIN_EMAIL}\",\"password\":\"${ADMIN_PASSWORD}\"}" \
  "${APP_URL}/api/auth/login")"

token="$(printf '%s' "$response" | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')"
if [[ -z "$token" || "$token" == "$response" ]]; then
  echo "Failed to extract accessToken from login response" >&2
  exit 1
fi

umask 077
printf '%s' "$token" > "$TOKEN_FILE"
chmod 644 "$TOKEN_FILE"
echo "Wrote Admin Bearer token to ${TOKEN_FILE}. Prometheus will pick it up on the next scrape (15s)."

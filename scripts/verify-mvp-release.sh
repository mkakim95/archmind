#!/usr/bin/env bash

set -Eeuo pipefail
IFS=$'\n\t'

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
PROJECT_ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)
TEMP_DIR=$(mktemp -d "${TMPDIR:-/tmp}/archmind-release-verify.XXXXXX")
JAR_PATH="$PROJECT_ROOT/target/archmind.jar"

cleanup() {
  rm -r -- "$TEMP_DIR"
}

trap cleanup EXIT

fail() {
  printf 'release verification failed: %s\n' "$*" >&2
  exit 1
}

note() {
  printf '==> %s\n' "$*"
}

require_command() {
  command -v "$1" >/dev/null 2>&1 || fail "required command is unavailable: $1"
}

verify_live_http_target() {
  local base_url=${1%/}
  local deadline=$((SECONDS + 60))
  local api_content_type='unavailable'
  local ready=false

  note "Waiting up to 60 seconds for the deployed ArchMind application"
  while (( SECONDS < deadline )); do
    if curl --fail --silent --show-error \
      --location --max-redirs 3 --connect-timeout 2 --max-time 5 \
      --output "$TEMP_DIR/release-root.html" \
      "$base_url/" \
      2> "$TEMP_DIR/root-curl-error.txt"; then
      if api_content_type=$(curl --fail --silent --show-error \
        --location --max-redirs 3 --connect-timeout 2 --max-time 5 \
        --output "$TEMP_DIR/release-api-services.json" \
        --write-out '%{content_type}' \
        "$base_url/api/services" \
        2> "$TEMP_DIR/services-curl-error.txt") \
        && [[ "$api_content_type" == application/json* ]] \
        && "$FRONTEND_NODE" -e \
          'const fs = require("node:fs"); const value = JSON.parse(fs.readFileSync(process.argv[1], "utf8")); if (!Array.isArray(value)) process.exit(1)' \
          "$TEMP_DIR/release-api-services.json" \
          2> "$TEMP_DIR/services-json-error.txt"; then
        ready=true
        break
      fi
    fi
    sleep 1
  done

  [[ "$ready" == true ]] \
    || fail "the deployed application did not expose /archmind/ and /archmind/api/services within 60 seconds (last API content type: $api_content_type)"

  cp -- "$TEMP_DIR/release-api-services.json" target/release-api-services.json
}

require_command docker
require_command jar
require_command rg
require_command curl

cd "$PROJECT_ROOT"

note "Checking Docker availability for the mandatory PostgreSQL/pgvector tests"
docker info >/dev/null 2>&1 \
  || fail "Docker daemon is unavailable; database tests are mandatory"

note "Running the clean combined backend/frontend verification suite"
./mvnw --batch-mode --no-transfer-progress clean verify

shopt -s nullglob
SUREFIRE_REPORTS=(target/surefire-reports/TEST-*.xml)
shopt -u nullglob
(( ${#SUREFIRE_REPORTS[@]} > 0 )) || fail "Surefire produced no XML test reports"

if rg --line-number '<skipped(?:[ />])' "${SUREFIRE_REPORTS[@]}" > "$TEMP_DIR/skipped-tests.txt"; then
  cat "$TEMP_DIR/skipped-tests.txt" >&2
  fail "one or more Surefire tests were skipped"
fi

note "Verifying the executable JAR and embedded Vue bundle"
[[ -s "$JAR_PATH" ]] || fail "expected executable JAR is missing: $JAR_PATH"
jar tf "$JAR_PATH" > "$TEMP_DIR/jar-contents.txt"
rg --quiet '^BOOT-INF/classes/static/index\.html$' "$TEMP_DIR/jar-contents.txt" \
  || fail "the Vue index is not embedded in the executable JAR"
rg --quiet '^BOOT-INF/classes/static/assets/.+\.js$' "$TEMP_DIR/jar-contents.txt" \
  || fail "the executable JAR contains no compiled Vue JavaScript assets"
rg --quiet '^BOOT-INF/classes/db/migration/V[0-9]+__.+\.sql$' "$TEMP_DIR/jar-contents.txt" \
  || fail "the executable JAR contains no Flyway migrations"

note "Verifying the corporate deployment contract"
rg --quiet 'IMAGE_NAME: harbor\.pulsar\.kazdream\.kz/antifraud/archmind' .gitlab-ci.yml \
  || fail "the GitLab pipeline does not publish the ArchMind Harbor image"
rg --quiet "file: 'pipelines/pipeline-java\.yml'" .gitlab-ci.yml \
  || fail "the shared Java pipeline is not included"
rg --quiet '^FROM harbor\.pulsar\.kazdream\.kz/general/maven:3\.9 AS build$' Dockerfile \
  || fail "the corporate Maven builder is not configured"
rg --quiet '^FROM harbor\.pulsar\.kazdream\.kz/general/openjdk:21$' Dockerfile \
  || fail "the corporate Java 21 runtime is not configured"
rg --quiet -- '-jar /app\.jar$' Dockerfile \
  || fail "the runtime image does not start /app.jar"

if [[ -z "${ARCHMIND_BASE_URL:-}" ]]; then
  note "Repository verification passed; the shared GitLab pipeline owns image publication and deployment"
  note "Set ARCHMIND_BASE_URL to the deployed URL ending in /archmind to run live browser checks"
  exit 0
fi

[[ "$ARCHMIND_BASE_URL" == http://* || "$ARCHMIND_BASE_URL" == https://* ]] \
  || fail "ARCHMIND_BASE_URL must start with http:// or https://"
ARCHMIND_BASE_URL=${ARCHMIND_BASE_URL%/}
[[ "$ARCHMIND_BASE_URL" == */archmind ]] \
  || fail "ARCHMIND_BASE_URL must end with /archmind"

FRONTEND_NODE="$PROJECT_ROOT/target/frontend-toolchain/node/node"
FRONTEND_NPM_CLI="$PROJECT_ROOT/target/frontend-toolchain/node/node_modules/npm/bin/npm-cli.js"
[[ -x "$FRONTEND_NODE" && -f "$FRONTEND_NPM_CLI" ]] \
  || fail "the Maven-managed Node/npm toolchain is unavailable below target/frontend-toolchain"

verify_live_http_target "$ARCHMIND_BASE_URL"

note "Running real-browser tests against $ARCHMIND_BASE_URL"
ARCHMIND_BASE_URL="$ARCHMIND_BASE_URL/" \
  "$FRONTEND_NODE" "$FRONTEND_NPM_CLI" --prefix frontend run test:e2e

note "Repository verification and deployed-candidate browser checks passed"

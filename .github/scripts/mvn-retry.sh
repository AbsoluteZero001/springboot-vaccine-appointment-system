#!/usr/bin/env bash
set -uo pipefail

# Bounded exponential backoff wrapper for transient Maven download / HTTP 429 errors.
# Retries strictly on rate-limit or transport/resolution failures (10s -> 20s -> 40s, max 3 retries).
# Compile errors, test failures, and OWASP vulnerability findings fail fast without retry.

MAX_RETRIES=3
BACKOFF_SECONDS=(10 20 40)
MAX_WAIT_SECONDS=40

if [ "$#" -eq 0 ]; then
  echo "::error::Usage: $0 <command...>"
  exit 2
fi

log_file="$(mktemp)"
trap 'rm -f "$log_file"' EXIT

attempt=0
while true; do
  attempt=$((attempt + 1))
  echo "==> [Maven Attempt $attempt/$((MAX_RETRIES + 1))] $*"

  : > "$log_file"
  set +e
  "$@" 2>&1 | tee "$log_file"
  cmd_status=${PIPESTATUS[0]}
  set -e

  if [ "$cmd_status" -eq 0 ]; then
    exit 0
  fi

  if grep -Eqi "(status code: 429|Too Many Requests|status code: 50[234]|Connection reset|Connection timed out|Connect timed out|Read timed out|ConnectTimeoutException|SocketTimeoutException|UnknownHostException|Temporary failure in name resolution|Could not transfer (artifact|metadata))" "$log_file"; then
    if [ "$attempt" -le "$MAX_RETRIES" ]; then
      wait_sec="${BACKOFF_SECONDS[$((attempt - 1))]:-$MAX_WAIT_SECONDS}"
      if [ "$wait_sec" -gt "$MAX_WAIT_SECONDS" ]; then
        wait_sec="$MAX_WAIT_SECONDS"
      fi
      echo "::warning::Retryable Maven download/HTTP 429 error detected on attempt $attempt. Retrying in ${wait_sec}s..."
      sleep "$wait_sec"
      continue
    else
      echo "::error::Maven failed after ${MAX_RETRIES} retries (max wait ${MAX_WAIT_SECONDS}s). Aborting."
      exit "$cmd_status"
    fi
  fi

  echo "::error::Non-retryable Maven error (exit code ${cmd_status}); failing immediately."
  exit "$cmd_status"
done

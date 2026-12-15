#!/usr/bin/env bash
# Retry a transient repository failure during dependency resolution only.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
if ./gradlew "$@" 2>&1 | tee "$log"; then
  exit 0
fi
if grep -Eq '(^e: |Compilation error|There were failing tests|Lint found .* errors)' "$log" ||
   ! grep -Eiq 'could not resolve plugin artifact|Could not (GET|HEAD) .https://|Could not download .*\.jar|Could not resolve all files for configuration' "$log"; then
  exit 1
fi
echo 'Retrying Gradle dependency resolution once'
sleep 12
./gradlew --refresh-dependencies "$@"

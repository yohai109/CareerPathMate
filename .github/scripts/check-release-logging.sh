#!/usr/bin/env bash
#
# Fails when Timber's DebugTree is planted outside debug-only code.
#
# CareerPathMate stores personal job-search data, so release builds must never install a
# logging tree that writes to logcat. Keep DebugTree behind a BuildConfig.DEBUG guard (or in
# app/src/debug) and use ReleaseLogTree for release builds.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT_DIR"

# Only production source sets are shipped in release builds; unit and instrumentation tests
# may use DebugTree freely.
mapfile -t matches < <(
  grep -rn --include='*.kt' --include='*.java' -E \
    'Timber[[:space:]]*\.[[:space:]]*plant[[:space:]]*\([[:space:]]*Timber[[:space:]]*\.[[:space:]]*DebugTree[[:space:]]*\([[:space:]]*\)[[:space:]]*\)' \
    app/src/main app/src/release 2>/dev/null || true
)

violations=0

for match in "${matches[@]}"; do
  file="${match%%:*}"
  remainder="${match#*:}"
  line="${remainder%%:*}"

  # In production source sets the plant must sit inside an `if (BuildConfig.DEBUG)` guard.
  # Allow a few lines in between so comments or formatting do not defeat the check.
  if ! awk -v target="$line" '
      NR < target && NR >= target - 10 && /if[[:space:]]*\([[:space:]]*BuildConfig\.DEBUG[[:space:]]*\)/ {
        found = 1
      }
      END { exit(found ? 0 : 1) }
    ' "$file"; then
    echo "ERROR: ${file}:${line}: Timber.DebugTree() must be planted inside a BuildConfig.DEBUG guard." >&2
    violations=$((violations + 1))
  fi
done

if (( violations > 0 )); then
  echo "Release logging privacy check failed with ${violations} violation(s)." >&2
  echo "Use ReleaseLogTree for release builds; never plant DebugTree unconditionally." >&2
  exit 1
fi

echo "Release logging privacy check passed."

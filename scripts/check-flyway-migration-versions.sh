#!/usr/bin/env bash
set -euo pipefail

migration_root="document/numou-document-adapter/src/main/resources/db/migration"
if [[ ! -d "$migration_root" ]]; then
  echo "Migration directory not found: $migration_root" >&2
  exit 1
fi

duplicates="$(find "$migration_root" -type f -name 'V*__*.sql' \
  -printf '%f\n' \
  | sed -E 's/^V([0-9]+)__.*/\1/' \
  | sort -n \
  | uniq -d)"

if [[ -n "$duplicates" ]]; then
  echo "Duplicate Flyway migration version(s):" >&2
  while IFS= read -r version; do
    find "$migration_root" -type f -name "V${version}__*.sql" -print >&2
  done <<< "$duplicates"
  exit 1
fi

echo "Flyway migration versions are unique."

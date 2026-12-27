#!/usr/bin/env bash
set -euo pipefail

# Precompile any raw Rime *.schema.yaml files under app/src/main/assets/rime into
# build/*.prism.bin + build/*.table.bin + build/*.schema.yaml using rime_deployer --compile,
# without disturbing pre-existing vendored binaries (pinyin, english, stroke, double_pinyin_*).
# Pass --prune-raw-dicts (used in CI) to drop huge raw *.dict.yaml files from the packaged
# APK once their compiled .table.bin and .prism.bin artifacts are verified.

RIME_DIR="app/src/main/assets/rime"
PRUNE_RAW=0
for arg in "$@"; do
  if [[ "$arg" == "--prune-raw-dicts" ]]; then
    PRUNE_RAW=1
  elif [[ "$arg" != --* ]]; then
    RIME_DIR="$arg"
  fi
done

if ! command -v rime_deployer >/dev/null 2>&1; then
  echo "rime_deployer not found; skipping Rime precompilation." >&2
  exit 0
fi

mkdir -p "$RIME_DIR/build"

# Snapshot existing vendored build artifacts so compiling extra schemas never clobbers them
BACKUP_BUILD="$(mktemp -d)"
trap 'rm -rf "$BACKUP_BUILD"' EXIT
cp -a "$RIME_DIR/build/." "$BACKUP_BUILD/"

# Use system /usr/share/rime-data (from librime-data-prelude) as shared_data_dir when present
# so schemas that use `import_preset: default` compile cleanly.
SHARED_DIR="$RIME_DIR"
if [[ -f /usr/share/rime-data/default.yaml ]]; then
  SHARED_DIR="/usr/share/rime-data"
fi

echo "==> Compiling raw Rime schemas in $RIME_DIR (shared_data_dir=$SHARED_DIR)"
for schema in "$RIME_DIR"/*.schema.yaml; do
  [[ -e "$schema" ]] || continue
  echo "  -> compiling $(basename "$schema")"
  rime_deployer --compile "$schema" "$RIME_DIR" "$SHARED_DIR"
done

# Restore any pre-existing vendored build files if missing
for f in "$BACKUP_BUILD"/*; do
  base="$(basename "$f")"
  if [[ ! -e "$RIME_DIR/build/$base" ]]; then
    cp -a "$f" "$RIME_DIR/build/$base"
  fi
done

ls -lh "$RIME_DIR/build/"

if [[ "$PRUNE_RAW" -eq 1 ]]; then
  for dict in "$RIME_DIR"/*.dict.yaml; do
    [[ -e "$dict" ]] || continue
    stem="$(basename "$dict" .dict.yaml)"
    if [[ -s "$RIME_DIR/build/$stem.table.bin" && -s "$RIME_DIR/build/$stem.prism.bin" ]]; then
      echo "==> Pruning raw $dict (compiled binaries verified)"
      rm -f "$dict"
    else
      echo "WARN: Keeping raw $dict (compiled binaries not found for $stem)" >&2
    fi
  done
fi

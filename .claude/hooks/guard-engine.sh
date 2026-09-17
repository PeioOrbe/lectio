#!/usr/bin/env bash
# Bloquea dependencias de Android y temporización por delay en los motores (CLAUDE.md, reglas 1 y 4).
# Va en PreToolUse: ahí exit 2 impide la edición, así que se revisa el contenido PROPUESTO.
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}                                   # rutas de Windows → barras normales
[[ "$FILE" == *.kt ]] || exit 0
[[ "$FILE" == */engine/* || "$FILE" == */domain/* ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

if grep -qE '^[[:space:]]*import (android|androidx)\.' <<< "$CONTENT"; then
  echo "❌ $FILE importaría Android. engine/ y domain/ son módulos JVM puros (CLAUDE.md, regla 1)." >&2
  exit 2
fi
if grep -qE '(^|[^[:alnum:]_])(delay|Thread\.sleep)[[:space:]]*\(' <<< "$CONTENT"; then
  echo "❌ $FILE usaría delay/sleep. La temporización va con withFrameNanos (docs/02 §2.3)." >&2
  exit 2
fi
if grep -q 'System.currentTimeMillis' <<< "$CONTENT"; then
  echo "❌ $FILE usaría currentTimeMillis. Para medir, System.nanoTime." >&2
  exit 2
fi
exit 0

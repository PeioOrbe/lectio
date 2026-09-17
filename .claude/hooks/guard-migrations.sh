#!/usr/bin/env bash
# La regla dura 3 de CLAUDE.md como código: los datos del usuario son meses de entrenamiento.
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}
[[ "$FILE" == *.kt || "$FILE" == *.kts ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

if grep -q 'fallbackToDestructiveMigration' <<< "$CONTENT"; then
  echo "❌ $FILE usaría fallbackToDestructiveMigration. Cada cambio de esquema lleva su Migration y su test (CLAUDE.md, regla 3)." >&2
  exit 2
fi
exit 0

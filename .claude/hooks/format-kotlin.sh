#!/usr/bin/env bash
# PostToolUse: formatea el .kt recién escrito. Nunca bloquea, ni aunque falten jq o ktlint:
# un problema de formato no justifica parar a Claude.
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh" 2>/dev/null || exit 0
JQ=$(find_jq) || exit 0

FILE=$("$JQ" -r '.tool_input.file_path // empty' 2>/dev/null) || exit 0
FILE=${FILE//\\//}
[[ "$FILE" == *.kt || "$FILE" == *.kts ]] || exit 0
command -v ktlint >/dev/null 2>&1 && ktlint -F "$FILE" >/dev/null 2>&1
exit 0

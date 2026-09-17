#!/usr/bin/env bash
# Afirmaciones prohibidas de docs/00 §4 en las cadenas de la app (CLAUDE.md, regla 5).
set -euo pipefail
# shellcheck source=lib.sh
source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"
JQ=$(jq_o_bloquea)

INPUT=$(cat)
FILE=$("$JQ" -r '.tool_input.file_path // empty' <<< "$INPUT")
FILE=${FILE//\\//}
[[ "$(basename "$FILE")" == strings*.xml ]] || exit 0
CONTENT=$("$JQ" -r '.tool_input.content // .tool_input.new_string // empty' <<< "$INPUT")

# Alternancias (í|i) y no clases [íi]: con una configuración regional que no sea UTF-8,
# grep trata [íi] byte a byte y el patrón deja de coincidir sin avisar.
PATRONES=(
  'ampl(í|i)a[a-z]* (tu |el )?campo visual'
  'cient(í|i)ficamente (demostrado|probado)'
  'garantiza[a-z]* (una )?(mejor|mayor)'
  'como una foto(graf(í|i)a)? de la p(á|a)gina'
  '(^|[^0-9])[123][.,]?[0-9]{3} (palabras por minuto|wpm)'
)
# Excepciones: la cadena lleva tools:ignore="ForbiddenClaim" en su línea y su clave está en la
# lista `allowed` de ForbiddenClaimsTest, con su motivo (docs/08 §6.2). Sin la clave, el test falla.
FALLO=0
for p in "${PATRONES[@]}"; do
  HITS=$(grep -iE "$p" <<< "$CONTENT" | grep -v 'tools:ignore="[^"]*ForbiddenClaim' || true)
  # Se descartan las líneas que niegan la afirmación: «No amplían tu campo visual» es un aviso
  # obligatorio (docs/07 §4). El filtro es por línea y tosco; el juez definitivo es el test.
  if [[ -n "$HITS" ]] && grep -viqE '(^|[^a-z])(no|nunca) ampl' <<< "$HITS"; then
    echo "⚠️  $FILE contendría una afirmación prohibida (docs/00 §4): $p" >&2
    FALLO=1
  fi
done
[[ $FALLO -eq 1 ]] && exit 2
exit 0

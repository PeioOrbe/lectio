#!/usr/bin/env bash
# Utilidades comunes de los hooks de Lectio. No se ejecuta sola: los hooks la cargan con `source`.

# Localiza jq sin depender del PATH del proceso que lanzó el hook. En Windows, winget instala jq
# en WinGet\Links y modifica el PATH del usuario, pero los procesos ya arrancados —Claude Code
# incluido— siguen con el PATH que tenían, así que `command -v jq` falla hasta reiniciar la app.
find_jq() {
  if command -v jq >/dev/null 2>&1; then
    echo jq
    return 0
  fi
  local candidato="${LOCALAPPDATA:-$HOME/AppData/Local}/Microsoft/WinGet/Links/jq.exe"
  if [[ -x "$candidato" ]]; then
    echo "$candidato"
    return 0
  fi
  return 1
}

# Los guardianes fallan cerrado: sin jq no pueden leer su entrada, y un guardián que no puede
# comprobar nada y deja pasar todo es peor que ninguno, porque parece que protege.
jq_o_bloquea() {
  local jq_bin
  if ! jq_bin=$(find_jq); then
    echo "❌ Falta jq: los hooks de Lectio no pueden comprobar nada (docs/11 §7)." >&2
    echo "   Instálalo con: winget install jqlang.jq   (y reinicia Claude Code)" >&2
    exit 2
  fi
  echo "$jq_bin"
}

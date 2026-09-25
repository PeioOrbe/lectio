#!/usr/bin/env bash
# Genera CHANGELOG.md a partir de los commits (docs/10 §165b), que siguen Conventional Commits
# con ámbito de módulo (§162d): `feat(engine/orp): …`.
#
# Se ejecuta al cerrar cada fase y al etiquetar una versión, no en cada commit: un registro que
# cita hashes no puede incluir el del commit que lo actualiza.
#
#   scripts/changelog.sh            # reescribe CHANGELOG.md
#   scripts/changelog.sh --stdout   # lo imprime sin tocar nada
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

# Un clon superficial no ve toda la historia, y este fichero se genera de ella: regenerarlo en uno
# **borra en silencio** las entradas de los commits que el clon no tiene. Pasó: en un contenedor con
# `--depth` se perdían seis, todas de las fases 1 y 2. Sale con error en vez de escribir un registro
# incompleto; `git fetch --unshallow` lo arregla.
if [[ -f "$(git rev-parse --git-dir)/shallow" ]]; then
  echo "El clon es superficial: regenerar aquí borraría las entradas que no están." >&2
  echo "Ejecuta antes: git fetch --unshallow" >&2
  exit 1
fi

TYPES=(feat fix perf refactor test docs build ci chore)

label() {
  case "$1" in
    feat) echo "Funcionalidad" ;;
    fix) echo "Correcciones" ;;
    perf) echo "Rendimiento" ;;
    refactor) echo "Reorganización del código" ;;
    test) echo "Tests" ;;
    docs) echo "Documentación" ;;
    build) echo "Build" ;;
    ci) echo "Integración continua" ;;
    chore) echo "Mantenimiento" ;;
  esac
}

# Una sección por versión: $1 es el título y $2 el rango de commits.
section() {
  local title=$1 range=$2 body="" type lines
  for type in "${TYPES[@]}"; do
    # --abbrev fijo: `%h` abrevia según el tamaño del repositorio y de la configuración de
    # quien lo ejecuta, así que sin fijarlo regenerar el fichero en otra máquina cambia los
    # cientos de hashes a la vez y el cambio de verdad se pierde en el ruido.
    lines=$(git log --no-merges --abbrev=8 --format='%s (%h)' "$range" | grep -E "^${type}(\([^)]*\))?!?: " || true)
    [[ -z "$lines" ]] && continue
    body+=$'\n'"### $(label "$type")"$'\n\n'
    body+=$(sed -E "s/^${type}\(([^)]*)\)!?: /- **\1:** /; s/^${type}!?: /- /" <<< "$lines")
    body+=$'\n'
  done
  [[ -z "$body" ]] && return 0
  printf '\n## %s\n%s' "$title" "$body"
}

generate() {
  cat <<'EOF'
# Registro de cambios

Generado a partir de los commits con `scripts/changelog.sh` (docs/10 §165b): no se edita a mano.
Se regenera al cerrar cada fase y al etiquetar una versión.
EOF
  local tags previous=""
  mapfile -t tags < <(git tag --list 'v*' --sort=-v:refname)
  if ((${#tags[@]} == 0)); then
    section "Sin publicar" HEAD
    return
  fi
  section "Sin publicar" "${tags[0]}..HEAD"
  for i in "${!tags[@]}"; do
    previous=${tags[i + 1]:-}
    if [[ -n "$previous" ]]; then
      section "${tags[i]}" "$previous..${tags[i]}"
    else
      section "${tags[i]}" "${tags[i]}"
    fi
  done
}

if [[ "${1:-}" == "--stdout" ]]; then
  generate
else
  generate > CHANGELOG.md
  echo "CHANGELOG.md regenerado."
fi

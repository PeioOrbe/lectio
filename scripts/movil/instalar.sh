#!/usr/bin/env bash
# Instala Lectio en el móvil, o la actualiza, sin poder perder lo que ya hay dentro (docs/02 §7).
#
#   bash scripts/movil/instalar.sh                   # instala la versión que dice app/build.gradle.kts
#   bash scripts/movil/instalar.sh --nueva-version   # sube la versión en 1, en un commit propio, e instala esa
#   bash scripts/movil/instalar.sh -s SERIE          # elige el dispositivo si hay más de uno conectado
#   bash scripts/movil/instalar.sh --sin-copia       # no copia antes los datos exportados del móvil
#
# Lo que garantiza, y por qué:
#  - Nunca desinstala ni baja de versión. Android solo actualiza una app con un APK firmado con la misma
#    clave y con un versionCode igual o mayor; si no se cumple, la única salida es desinstalar, y desinstalar
#    borra lectio.db. El script no lo hace nunca: se para antes de tocar el móvil y dice por qué.
#  - Comprueba las firmas: la del APK contra scripts/movil/huella-clave.txt, y la de la app instalada contra
#    la del APK.
#  - Cada versión es un commit: exige los ficheros versionados sin cambios y deja la etiqueta movil-v<N> en el
#    commit compilado. Cada sesión guarda ese N (appVersionCode), y es lo único que dice después con qué
#    código se midió; por eso un N ya instalado no se vuelve a usar para otro commit.
#  - Antes de actualizar, copia al PC lo que la app ha exportado en el móvil (Documents/Lectio), y guarda el
#    APK instalado, para poder reinstalar exactamente esa versión.
#
# Para probarlo contra el emulador con una clave de usar y tirar, sin tocar nada de verdad:
# LECTIO_GRADLE_PROPERTIES (el fichero con lectio.signing.*), LECTIO_HUELLA_FILE, LECTIO_COPIAS_DIR y
# LECTIO_ETIQUETA (el prefijo de las etiquetas, movil-v por defecto).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

APP_ID=app.lectio.trainer
GRADLE_FILE=app/build.gradle.kts
PROPS="${LECTIO_GRADLE_PROPERTIES:-${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties}"
HUELLA_FILE="${LECTIO_HUELLA_FILE:-scripts/movil/huella-clave.txt}"
COPIAS="${LECTIO_COPIAS_DIR:-$HOME/lectio-copias}"
PREFIX="${LECTIO_ETIQUETA:-movil-v}"
DEVICE_EXPORT_DIR=/sdcard/Documents/Lectio

die() {
  printf '\nERROR: %s\n' "$1" >&2
  shift
  for line in "$@"; do printf '       %s\n' "$line" >&2; done
  exit 1
}
step() { printf '\n== %s\n' "$*"; }

# Las herramientas de Windows (adb, java) no entienden /c/Users/…: se les pasa C:/Users/….
winpath() {
  if command -v cygpath > /dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi
}

usage() { sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//'; }

NEW_VERSION=no
BACKUP=yes
SERIAL="${ANDROID_SERIAL:-}"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --nueva-version) NEW_VERSION=yes ;;
    --sin-copia) BACKUP=no ;;
    -s)
      [[ $# -ge 2 ]] || die "Falta la serie del dispositivo después de -s."
      SERIAL="$2"
      shift
      ;;
    -h | --help)
      usage
      exit 0
      ;;
    *) die "No entiendo «$1»." "$(usage)" ;;
  esac
  shift
done

# --- Herramientas ----------------------------------------------------------------------------------------
sdk_dir() {
  local candidates=("${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}")
  if [[ -n "${LOCALAPPDATA:-}" ]]; then
    candidates+=("$( (cygpath -u "$LOCALAPPDATA" 2> /dev/null || printf '%s' "$LOCALAPPDATA") | tr -d '\r')/Android/Sdk")
  fi
  candidates+=("$HOME/Android/Sdk" "$HOME/Library/Android/sdk")
  local c
  for c in "${candidates[@]}"; do
    if [[ -n "$c" && -d "$c/platform-tools" ]]; then
      printf '%s' "$c"
      return 0
    fi
  done
  return 1
}
SDK="$(sdk_dir)" || die "No encuentro el SDK de Android: define ANDROID_HOME."
ADB="$SDK/platform-tools/adb"
[[ -x "$ADB" || -x "$ADB.exe" ]] || die "No encuentro adb en $SDK/platform-tools."

if [[ -n "${JAVA_HOME:-}" ]]; then JAVA="$JAVA_HOME/bin/java"; else JAVA=java; fi
"$JAVA" -version > /dev/null 2>&1 || die "No encuentro java: define JAVA_HOME (el jbr de Android Studio sirve)."

APKSIGNER_JAR=""
for dir in $(ls -1 "$SDK/build-tools" 2> /dev/null | sort -V -r); do
  if [[ -f "$SDK/build-tools/$dir/lib/apksigner.jar" ]]; then
    APKSIGNER_JAR="$SDK/build-tools/$dir/lib/apksigner.jar"
    break
  fi
done
[[ -n "$APKSIGNER_JAR" ]] || die "No encuentro apksigner en $SDK/build-tools."

# adb sin la conversión de rutas de Git Bash: si no, /sdcard/… llegaría al móvil como C:/Program Files/Git/sdcard/….
# Las rutas del PC se le pasan ya convertidas, con winpath.
adb_() { MSYS_NO_PATHCONV=1 "$ADB" ${SERIAL:+-s "$SERIAL"} "$@"; }
adb_shell() { adb_ shell "$@" | tr -d '\r'; }

# Lo que dice el móvil se guarda entero en una variable y se filtra después, con un solo proceso. Con pipefail,
# un `| grep -q` o un `| head -1` que deja de leer antes de tiempo mata de SIGPIPE a quien escribe y la tubería
# «falla» aunque haya encontrado lo que buscaba: con la salida larga de dumpsys, una comprobación se daría por
# superada sin mirar, o el script moriría sin decir nada.
package_dump() { adb_shell dumpsys package "$APP_ID" || die "No consigo leer el estado de Lectio en el móvil."; }
version_in() { sed -n '/^ *versionCode=[0-9]/{s/^ *versionCode=\([0-9][0-9]*\).*/\1/p;q;}' <<< "$1"; }

# La huella del certificado de un APK, como la escribe crear-clave.sh. Vacía si no está firmado o si lleva más
# de un firmante, que Lectio no tiene.
cert_digest() {
  local out
  out="$("$JAVA" -jar "$(winpath "$APKSIGNER_JAR")" verify --print-certs "$(winpath "$1")" 2> /dev/null | tr -d '\r')" || return 0
  if grep -q '^Signer #2' <<< "$out"; then return 0; fi
  sed -n 's/^Signer #1 certificate SHA-256 digest: \([0-9a-f]\{64\}\)$/\1/p' <<< "$out"
}

# --- Lo que se va a instalar -----------------------------------------------------------------------------
[[ -f "$HUELLA_FILE" ]] || die "No está $HUELLA_FILE: Lectio no tiene clave todavía." \
  "Créala una vez con: bash scripts/movil/crear-clave.sh"
EXPECTED="$(grep -m1 -E '^[0-9a-f]{64}$' "$HUELLA_FILE" || true)"
[[ -n "$EXPECTED" ]] || die "$HUELLA_FILE no tiene una huella SHA-256."

git diff --quiet && git diff --cached --quiet \
  || die "Hay cambios sin commitear en ficheros versionados." \
    "Cada versión que va al móvil es un commit, para que su número diga después qué código midió."

CURRENT="$(sed -n 's/^val releaseNumber = \([0-9][0-9]*\)$/\1/p' "$GRADLE_FILE")"
[[ "$CURRENT" =~ ^[0-9]+$ ]] || die "No encuentro «val releaseNumber = N» en $GRADLE_FILE."
LATEST_TAG="$(git tag -l "${PREFIX}*" | sed -n "s/^${PREFIX}\([0-9][0-9]*\)$/\1/p" | sort -n | tail -1)"
LATEST_TAG="${LATEST_TAG:-0}"
HEAD_SHA="$(git rev-parse HEAD)"

tag_commit() { git rev-list -n 1 "$PREFIX$1" 2> /dev/null || true; }

TARGET="$CURRENT"
if [[ "$NEW_VERSION" == yes ]]; then
  if [[ -z "$(tag_commit "$CURRENT")" && "$CURRENT" -gt "$LATEST_TAG" ]]; then
    echo "La versión $CURRENT no se ha instalado nunca: se instala esa, sin subir el número."
  else
    TARGET=$((CURRENT > LATEST_TAG ? CURRENT + 1 : LATEST_TAG + 1))
  fi
fi

[[ "$TARGET" -ge 2 ]] || die "La versión 1 es la de las compilaciones de desarrollo y no va al móvil." \
  "Usa --nueva-version."
if [[ "$TARGET" -lt "$LATEST_TAG" ]]; then
  die "Ya se instaló la versión $LATEST_TAG ($PREFIX$LATEST_TAG) y este commit dice $TARGET." \
    "Es un código más viejo que el que puede haber en el móvil: Android no lo deja entrar." \
    "Compila desde una rama al día (o desde la etiqueta $PREFIX$LATEST_TAG si quieres reinstalar esa)."
fi
TAGGED="$(tag_commit "$TARGET")"
if [[ -n "$TAGGED" && "$TAGGED" != "$HEAD_SHA" ]]; then
  die "La versión $TARGET ya se instaló desde otro commit (${TAGGED:0:9}, etiqueta $PREFIX$TARGET)." \
    "Con código nuevo, sube la versión: bash scripts/movil/instalar.sh --nueva-version"
fi

# --- El dispositivo --------------------------------------------------------------------------------------
step "Dispositivo"
mapfile -t DEVICES < <(MSYS_NO_PATHCONV=1 "$ADB" devices | tr -d '\r' | sed -n '2,$p' | awk 'NF >= 2 { print $1 " " $2 }')
if [[ -z "$SERIAL" ]]; then
  READY=()
  for d in "${DEVICES[@]}"; do [[ "${d#* }" == device ]] && READY+=("${d%% *}"); done
  if [[ ${#DEVICES[@]} -eq 0 ]]; then
    die "No hay ningún móvil conectado." \
      "En el móvil: Ajustes → Información del teléfono → toca 7 veces «Número de compilación»;" \
      "después, Opciones de desarrollador → Depuración USB. Conéctalo y vuelve a ejecutar esto."
  fi
  if [[ ${#READY[@]} -eq 0 ]]; then
    die "El móvil está conectado pero no autorizado (${DEVICES[*]})." \
      "Desbloquéalo y acepta el aviso «¿Permitir depuración USB?» que sale en la pantalla."
  fi
  if [[ ${#READY[@]} -gt 1 ]]; then
    die "Hay más de un dispositivo: ${READY[*]}." "Elige uno con -s SERIE."
  fi
  SERIAL="${READY[0]}"
fi
STATE="$(MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" get-state 2> /dev/null | tr -d '\r' || true)"
[[ "$STATE" == device ]] || die "El dispositivo $SERIAL no está listo (${STATE:-no responde})."
MODEL="$(adb_shell getprop ro.product.manufacturer) $(adb_shell getprop ro.product.model)"
SDK_INT="$(adb_shell getprop ro.build.version.sdk)"
echo "$SERIAL: $MODEL, Android API $SDK_INT"
[[ "$SDK_INT" -ge 26 ]] || die "Lectio pide Android 8.0 (API 26) o superior."

INSTALLED_CODE=""
PACKAGES="$(adb_shell pm list packages "$APP_ID")" || die "No consigo leer qué apps hay en el móvil."
if grep -qx "package:$APP_ID" <<< "$PACKAGES"; then
  PKG_DUMP="$(package_dump)"
  INSTALLED_CODE="$(version_in "$PKG_DUMP")"
  [[ -n "$INSTALLED_CODE" ]] || die "Lectio está instalada pero no consigo leer su versión."
  echo "Instalada: versión $INSTALLED_CODE."
  if [[ "$INSTALLED_CODE" -gt "$TARGET" ]]; then
    die "En el móvil está la versión $INSTALLED_CODE, más nueva que la $TARGET que se compilaría." \
      "Android no deja bajar de versión sin desinstalar, y desinstalar borra los datos." \
      "Compila desde una rama al día."
  fi
  # Android sí deja instalar el mismo número encima, y ahí está el hueco: un código distinto con el mismo número
  # podría traer otro esquema de Room, que no abriría la base. El mismo número solo vale para el mismo commit.
  if [[ "$INSTALLED_CODE" -eq "$TARGET" && "$(tag_commit "$TARGET")" != "$HEAD_SHA" ]]; then
    die "En el móvil ya está la versión $TARGET y no sé si salió de este commit." \
      "Con código nuevo, sube la versión: bash scripts/movil/instalar.sh --nueva-version"
  fi
  # Instalar encima mata el proceso: con una lectura en marcha, el bloque se cortaría a medias.
  ACTIVITIES="$(adb_shell dumpsys activity activities)" || die "No consigo saber qué app está en primer plano."
  if grep -qE "ResumedActivity.*[ {]$APP_ID/" <<< "$ACTIVITIES"; then
    die "Lectio está abierta en primer plano en el móvil." \
      "Instalar encima la cierra de golpe, y una lectura en marcha se cortaría. Sal de la app y vuelve a ejecutar esto."
  fi
else
  echo "Lectio no está instalada: será la primera instalación."
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# La firma de la app instalada, antes de compilar nada: si no es la de Lectio, ninguna versión entrará encima
# y no tiene sentido seguir.
if [[ -n "$INSTALLED_CODE" ]]; then
  APK_PATHS="$(adb_shell pm path "$APP_ID")" || die "No encuentro el APK instalado de Lectio en el móvil."
  INSTALLED_PATH="$(sed -n '/base\.apk$/{s/^package://p;q;}' <<< "$APK_PATHS")"
  [[ -n "$INSTALLED_PATH" ]] || die "No encuentro el APK instalado de Lectio en el móvil."
  adb_ pull "$INSTALLED_PATH" "$(winpath "$WORK/instalada.apk")" > /dev/null \
    || die "No he podido copiar el APK instalado para comprobar su firma."
  INSTALLED_DIGEST="$(cert_digest "$WORK/instalada.apk")"
  if [[ "$INSTALLED_DIGEST" != "$EXPECTED" ]]; then
    WHICH="otra clave (${INSTALLED_DIGEST:-sin firma legible})"
    # La de depuración se reconoce sin adivinar: es la única que Android marca como depurable. En el móvil del
    # usuario hubo una en la fase 1 (la verificación de timing del 19-09-2026).
    if grep -q 'flags=\[.*DEBUGGABLE' <<< "$PKG_DUMP"; then
      WHICH="la clave de depuración de un PC: es una compilación de depuración (la de la fase 1, o un «Run» de Android Studio)"
    fi
    die "La Lectio del móvil está firmada con $WHICH." \
      "Ninguna versión firmada con la de Lectio puede entrar encima: Android exige la misma clave." \
      "NO la desinstales para «arreglarlo»: desinstalar borra sus datos. Si tiene datos que quieres," \
      "expórtalos antes desde Ajustes → Datos (docs/02 §7 explica cómo pasarlos a la nueva)." \
      "Si es una instalación de prueba sin nada que conservar, desinstálala tú a mano, sabiéndolo."
  fi
  echo "Firma de la instalada: la de Lectio."
fi

# --- La clave y su contraseña, comprobadas antes de copiar, commitear o compilar nada ---------------------
prop() { [[ -f "$PROPS" ]] && sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*//p" "$PROPS" | tr -d '\r' | tail -1; }
STORE_FILE="$(prop 'lectio\.signing\.storeFile' || true)"
KEY_ALIAS="$(prop 'lectio\.signing\.keyAlias' || true)"
KEY_ALIAS="${KEY_ALIAS:-lectio}"
[[ -n "$STORE_FILE" ]] || die "$PROPS no dice dónde está la clave (lectio.signing.storeFile)." \
  "Si Lectio no tiene clave todavía: bash scripts/movil/crear-clave.sh"
[[ -f "$STORE_FILE" ]] || die "No está la clave en $STORE_FILE (lo dice lectio.signing.storeFile en $PROPS)." \
  "Recupérala de tu copia y ponla ahí: sin ella no se puede actualizar la app del móvil."
if [[ -z "${LECTIO_SIGNING_PASSWORD:-}" ]]; then
  LECTIO_SIGNING_PASSWORD="$(prop 'lectio\.signing\.storePassword' || true)"
fi
if [[ -z "${LECTIO_SIGNING_PASSWORD:-}" ]]; then
  [[ -t 0 ]] || die "Falta la contraseña de la clave y esto no es una terminal donde pedirla." \
    "Ejecuta el script tú mismo, o define LECTIO_SIGNING_PASSWORD."
  read -r -s -p "Contraseña de la clave de Lectio: " LECTIO_SIGNING_PASSWORD
  echo
fi
export LECTIO_SIGNING_PASSWORD
if [[ -n "${JAVA_HOME:-}" ]]; then KEYTOOL="$JAVA_HOME/bin/keytool"; else KEYTOOL=keytool; fi
"$KEYTOOL" -list -keystore "$(winpath "$STORE_FILE")" -alias "$KEY_ALIAS" \
  -storepass:env LECTIO_SIGNING_PASSWORD < /dev/null > /dev/null 2>&1 \
  || die "La contraseña no abre la clave $STORE_FILE (o no tiene la entrada «$KEY_ALIAS»)." \
    "No se ha tocado nada."

# --- Copia de lo exportado -------------------------------------------------------------------------------
STAMP="$(date +%Y-%m-%d_%H%M%S)"
if [[ -n "$INSTALLED_CODE" && "$BACKUP" == yes ]]; then
  step "Copia de $DEVICE_EXPORT_DIR"
  if [[ -n "$(adb_shell "ls -d $DEVICE_EXPORT_DIR 2> /dev/null" || true)" ]]; then
    DEST="$COPIAS/$STAMP-antes-de-la-$TARGET"
    mkdir -p "$DEST"
    adb_ pull "$DEVICE_EXPORT_DIR" "$(winpath "$DEST")" > /dev/null \
      || die "No he podido copiar $DEVICE_EXPORT_DIR al PC. No se ha instalado nada." \
        "Si quieres seguir sin copia: --sin-copia."
    echo "Copiado en $DEST"
    # La copia diaria no es una foto de ahora: la escribe un trabajo diario y solo los días con actividad, así
    # que lo leído después de la última no está en ella (docs/03 §5.2).
    LAST="$(find "$DEST" -name 'lectio-full-*.json' -printf '%f\n' 2> /dev/null | sort | tail -1)"
    if [[ -z "$LAST" ]]; then
      echo "AVISO: no hay ninguna copia diaria (lectio-full-*.json) entre lo copiado."
    elif [[ "$LAST" != *"$(date +%Y-%m-%d)"* ]]; then
      echo "AVISO: la última copia diaria es $LAST: lo leído después no está en ninguna copia."
      echo "       Si quieres una al minuto: Ajustes → Datos → «Exportar el volcado (.json)», y vuelve a ejecutar esto."
    fi
  else
    echo "AVISO: el móvil no tiene $DEVICE_EXPORT_DIR, así que no hay nada que copiar."
    echo "       La copia diaria va ahí desde Android 10; antes, exporta a mano desde Ajustes → Datos."
  fi
fi

# --- Subir la versión ------------------------------------------------------------------------------------
if [[ "$TARGET" != "$CURRENT" ]]; then
  step "Versión $TARGET"
  sed "s/^val releaseNumber = $CURRENT\$/val releaseNumber = $TARGET/" "$GRADLE_FILE" > "$WORK/build.gradle.kts"
  grep -qx "val releaseNumber = $TARGET" "$WORK/build.gradle.kts" || die "No he podido cambiar la versión en $GRADLE_FILE."
  cp "$WORK/build.gradle.kts" "$GRADLE_FILE"
  git add "$GRADLE_FILE"
  git commit -q -m "chore(app): versión $TARGET para el móvil" -- "$GRADLE_FILE"
  HEAD_SHA="$(git rev-parse HEAD)"
  echo "Commit ${HEAD_SHA:0:9}: chore(app): versión $TARGET para el móvil"
fi

# --- Compilar --------------------------------------------------------------------------------------------
step "Compilar la versión $TARGET"
GRADLE_ARGS=(":app:assembleRelease" "-Plectio.signing.storeFile=$STORE_FILE" "-Plectio.signing.keyAlias=$KEY_ALIAS")
BEFORE_BUILD="$(git status --porcelain)"
./gradlew "${GRADLE_ARGS[@]}" --console=plain > "$WORK/gradle.log" 2>&1 || {
  tail -40 "$WORK/gradle.log" >&2
  die "La compilación ha fallado (arriba, el final del registro). No se ha instalado nada."
}
# Compilar no debe cambiar nada versionado. Si lo hace, casi siempre es Room escribiendo un esquema que no está
# en git: un esquema a medias en el móvil es la base «rancia» de G431, que no se arregla sin borrar los datos.
AFTER_BUILD="$(git status --porcelain)"
if [[ "$AFTER_BUILD" != "$BEFORE_BUILD" ]]; then
  die "La compilación ha cambiado ficheros del repositorio, y lo instalado no sería ningún commit:" \
    "$(diff <(echo "$BEFORE_BUILD") <(echo "$AFTER_BUILD") | sed -n 's/^> //p')" \
    "Si es un esquema de Room (core/database/schemas), commitéalo con su migración y su test. No se ha instalado nada."
fi

APK=app/build/outputs/apk/release/app-release.apk
[[ -f "$APK" ]] || die "Gradle ha terminado pero no está $APK."
BUILT_CODE="$(sed -n '/"versionCode"/{s/.*"versionCode": *\([0-9][0-9]*\).*/\1/p;q;}' app/build/outputs/apk/release/output-metadata.json)"
[[ "$BUILT_CODE" == "$TARGET" ]] || die "El APK dice versión ${BUILT_CODE:-?} y debería decir $TARGET."
BUILT_DIGEST="$(cert_digest "$APK")"
[[ "$BUILT_DIGEST" == "$EXPECTED" ]] \
  || die "El APK no está firmado con la clave de Lectio (${BUILT_DIGEST:-sin firma})." \
    "La de $HUELLA_FILE es $EXPECTED." \
    "Revisa lectio.signing.storeFile en $PROPS. No se ha instalado nada."
echo "APK firmado con la clave de Lectio, versión $BUILT_CODE."

# --- Instalar --------------------------------------------------------------------------------------------
step "Instalar en $SERIAL"
echo "(Si el móvil pregunta —Play Protect, «instalar por USB»—, acepta en la pantalla.)"
# -r reemplaza conservando los datos. Ni -d (bajar de versión) ni -t: lo que no entre así no entra.
if ! OUT="$(adb_ install -r "$(winpath "$APK")" 2>&1 | tr -d '\r')"; then :; fi
echo "$OUT" | tail -3
if ! grep -q '^Success' <<< "$OUT"; then
  case "$OUT" in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*) hint="La app del móvil está firmada con otra clave." ;;
    *INSTALL_FAILED_VERSION_DOWNGRADE*) hint="La app del móvil es una versión más nueva." ;;
    *INSTALL_FAILED_USER_RESTRICTED* | *INSTALL_FAILED_ABORTED*) hint="Se ha rechazado en el móvil: acepta el aviso de la pantalla." ;;
    *INSTALL_FAILED_INSUFFICIENT_STORAGE*) hint="No queda espacio en el móvil." ;;
    *) hint="Arriba está lo que dice Android." ;;
  esac
  die "No se ha instalado. $hint" "Lo que había en el móvil sigue igual. NO lo desinstales para arreglarlo."
fi

NOW_CODE="$(version_in "$(package_dump)")"
[[ "$NOW_CODE" == "$TARGET" ]] || die "Android dice Success pero la versión instalada es ${NOW_CODE:-?}, no $TARGET."

# --- Dejar constancia ------------------------------------------------------------------------------------
if [[ -z "$(tag_commit "$TARGET")" ]]; then
  git tag -a "$PREFIX$TARGET" -m "Lectio 0.$TARGET, instalada en $MODEL ($SERIAL) el $(date +%Y-%m-%d)" "$HEAD_SHA"
  echo "Etiqueta $PREFIX$TARGET en ${HEAD_SHA:0:9}."
fi
mkdir -p "$COPIAS/apk"
cp "$APK" "$COPIAS/apk/lectio-0.$TARGET-${HEAD_SHA:0:9}.apk"

cat << EOF

Instalada Lectio 0.$TARGET en $MODEL.
  El APK, por si hay que reinstalar exactamente esta: $COPIAS/apk/lectio-0.$TARGET-${HEAD_SHA:0:9}.apk
  Sube el commit y la etiqueta para no perderlos:  git push origin HEAD $PREFIX$TARGET
EOF
if [[ -z "$INSTALLED_CODE" ]]; then
  cat << EOF

Primera vez en este móvil:
  - Antes de medir nada, Ajustes → Diagnóstico → Verificación de timing (docs/08 §7, en cada dispositivo
    nuevo), con el ahorro de batería apagado. Haz antes un bloque de prueba y pulsa «Entendido» en el aviso
    de pantalla completa, que sale la primera vez.
  - Los avisos de las pruebas de retención: la app no pide el permiso sola. En Ajustes → Entrenamiento,
    elige la «Hora del aviso» y pulsa «Permitir los avisos».
EOF
fi

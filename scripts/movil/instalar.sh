#!/usr/bin/env bash
# Instala Lectio en el móvil, o la actualiza, sin poder perder lo que ya hay dentro (docs/02 §7).
#
#   bash scripts/movil/instalar.sh                   # instala la versión que dice app/build.gradle.kts
#   bash scripts/movil/instalar.sh --nueva-version   # sube la versión, en un commit propio, e instala esa
#   bash scripts/movil/instalar.sh -s SERIE          # elige el dispositivo (un emulador, así o con ANDROID_SERIAL)
#   bash scripts/movil/instalar.sh --sin-copia       # no copia antes lo que hay en Documents/Lectio del móvil
#
# Lo que garantiza, y por qué:
#  - Nunca desinstala ni baja de versión. Android solo actualiza una app con un APK firmado con la misma
#    clave y con un versionCode igual o mayor; si no se cumple, la única salida es desinstalar, y desinstalar
#    borra lectio.db. El script no lo hace nunca: se para antes de tocar el móvil y dice por qué.
#  - Comprueba las firmas: la del APK contra scripts/movil/huella-clave.txt, y la de la app instalada contra
#    la del APK.
#  - Lo instalado es un commit: exige los ficheros versionados sin cambios y sin ficheros nuevos sin seguimiento
#    en lo que se compila, y deja la etiqueta movil-v<N> en el commit compilado. Cada sesión guarda ese N
#    (appVersionCode), y es lo que dice después con qué código se abrió; por eso un N ya instalado no se vuelve
#    a usar para otro commit, y no se instala un commit que no contenga lo último instalado.
#  - Antes de actualizar, copia al PC lo que hay en Documents/Lectio del móvil, donde la app deja su copia
#    diaria, y guarda cada APK instalado, para poder reinstalar exactamente esa versión.
#
# Para probarlo contra el emulador con una clave de usar y tirar, sin tocar nada de verdad:
# LECTIO_GRADLE_PROPERTIES (el fichero con lectio.signing.*), LECTIO_HUELLA_FILE, LECTIO_COPIAS_DIR y
# LECTIO_ETIQUETA (el prefijo de las etiquetas, movil-v por defecto).
set -euo pipefail
SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd "$(git rev-parse --show-toplevel)"

APP_ID=app.lectio.trainer
APP_ID_RE="${APP_ID//./\\.}"
GRADLE_FILE=app/build.gradle.kts
DEFAULT_HUELLA=scripts/movil/huella-clave.txt
PROPS="${LECTIO_GRADLE_PROPERTIES:-${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties}"
HUELLA_FILE="${LECTIO_HUELLA_FILE:-$DEFAULT_HUELLA}"
COPIAS="${LECTIO_COPIAS_DIR:-$HOME/lectio-copias}"
PREFIX="${LECTIO_ETIQUETA:-movil-v}"
DEVICE_EXPORT_DIR=/sdcard/Documents/Lectio
STAMP="$(date +%Y-%m-%d_%H%M%S)"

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

usage() { sed -n '2,7p' "$SELF" | sed 's/^# \{0,1\}//'; }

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

# java y keytool del mismo JDK. Sin keytool, comprobar la contraseña fallaría y el error diría que la contraseña
# está mal, que no es lo que hay que arreglar.
if [[ -n "${JAVA_HOME:-}" ]]; then
  JAVA="$JAVA_HOME/bin/java"
  KEYTOOL="$JAVA_HOME/bin/keytool"
else
  JAVA="$(command -v java || true)"
  KEYTOOL="$(command -v keytool || true)"
fi
[[ -n "$JAVA" ]] && "$JAVA" -version > /dev/null 2>&1 \
  || die "No encuentro java: define JAVA_HOME (el jbr de Android Studio sirve)."
[[ -n "$KEYTOOL" ]] && { [[ -x "$KEYTOOL" || -x "$KEYTOOL.exe" ]] || command -v "$KEYTOOL" > /dev/null 2>&1; } \
  || die "No encuentro keytool junto a java: define JAVA_HOME (el jbr de Android Studio sirve)."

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
package_dump() { adb_shell dumpsys package "$APP_ID" || die "No consigo leer el estado de Lectio en $EL_D."; }
version_in() { sed -n '/^ *versionCode=[0-9]/{s/^ *versionCode=\([0-9][0-9]*\).*/\1/p;q;}' <<< "$1"; }

# Instalar encima mata el proceso: con una lectura en marcha, el bloque se cortaría a medias.
in_foreground() {
  local activities
  activities="$(adb_shell dumpsys activity activities)" || die "No consigo saber qué app está en primer plano."
  grep -qE "ResumedActivity.*[ {]$APP_ID_RE/" <<< "$activities"
}

# La huella del certificado de un APK, como la escribe crear-clave.sh. Vacía si no está firmado o si lleva más
# de un firmante, que Lectio no tiene.
cert_digest() {
  local out
  out="$("$JAVA" -jar "$(winpath "$APKSIGNER_JAR")" verify --print-certs "$(winpath "$1")" 2> /dev/null | tr -d '\r')" || return 0
  if grep -q '^Signer #2' <<< "$out"; then return 0; fi
  sed -n 's/^Signer #1 certificate SHA-256 digest: \([0-9a-f]\{64\}\)$/\1/p' <<< "$out"
}

prop() { [[ -f "$PROPS" ]] && sed -n "s/^[[:space:]]*$1[[:space:]]*=[[:space:]]*//p" "$PROPS" | tr -d '\r' | tail -1; }
STORE_FILE="$(prop 'lectio\.signing\.storeFile' || true)"

# --- El repositorio ----------------------------------------------------------------------------------------
# La huella tiene que estar commiteada: es lo que impide que, en otro PC, crear-clave.sh haga una segunda clave.
if [[ "$HUELLA_FILE" == "$DEFAULT_HUELLA" ]] && ! git ls-files --error-unmatch "$HUELLA_FILE" > /dev/null 2>&1; then
  if [[ -f "$HUELLA_FILE" ]]; then
    die "$HUELLA_FILE no está commiteada, y tiene que estarlo antes de instalar nada:" \
      "es lo que impide que en otro PC se cree una segunda clave." \
      "git add $HUELLA_FILE && git commit -m \"chore(scripts/movil): la huella de la clave de Lectio\""
  elif [[ -n "$STORE_FILE" ]]; then
    die "Este PC tiene clave ($STORE_FILE) pero este commit no tiene su huella ($HUELLA_FILE)." \
      "Lectio ya tiene clave: no crees otra. Busca el commit de la huella: git log --all -- $HUELLA_FILE"
  else
    die "No está $HUELLA_FILE en este commit." \
      "Si Lectio ya tiene clave, la huella está en otra rama: git log --all -- $HUELLA_FILE" \
      "Si de verdad no la tiene todavía, créala una vez con: bash scripts/movil/crear-clave.sh"
  fi
fi
[[ -f "$HUELLA_FILE" ]] || die "No está $HUELLA_FILE."
EXPECTED="$(grep -m1 -E '^[0-9a-f]{64}$' "$HUELLA_FILE" || true)"
[[ -n "$EXPECTED" ]] || die "$HUELLA_FILE no tiene una huella SHA-256."

git diff --quiet && git diff --cached --quiet \
  || die "Hay cambios sin commitear en ficheros versionados." \
    "Lo que se instala es un commit, para que su número diga después con qué código se abrió cada sesión."
# Lo que no está en git también se compila: un .kt, un esquema de Room, un JSON del corpus o un módulo de Hilt
# nuevos sin `git add` entrarían en el APK, y la etiqueta nombraría un commit que no los tiene.
UNTRACKED="$(git ls-files --others --exclude-standard \
  | grep -E '(^|/)src/|\.gradle\.kts$|^gradle/|^build-logic/|(^|/)schemas/|(^|/)gradle\.properties$' || true)"
[[ -z "$UNTRACKED" ]] || die "Hay ficheros sin seguimiento en lo que se compila, y entrarían en el APK:" \
  "$UNTRACKED" "Commitéalos (o bórralos) antes de instalar."

CURRENT="$(sed -n 's/^val releaseNumber = \([0-9][0-9]*\)$/\1/p' "$GRADLE_FILE")"
[[ "$CURRENT" =~ ^[0-9]+$ ]] || die "No encuentro «val releaseNumber = N» en $GRADLE_FILE."
LATEST_TAG="$(git tag -l "${PREFIX}*" | sed -n "s/^${PREFIX}\([0-9][0-9]*\)$/\1/p" | sort -n | tail -1)"
LATEST_TAG="${LATEST_TAG:-0}"
HEAD_SHA="$(git rev-parse HEAD)"
BRANCH="$(git symbolic-ref -q --short HEAD || echo '(sin rama)')"

tag_commit() { git rev-list -n 1 "$PREFIX$1" 2> /dev/null || true; }

# Un commit que no contiene lo último instalado puede traer un esquema de Room más viejo que la base del móvil, y
# con un número más alto Android lo dejaría entrar: la app no abriría la base nunca más (regla 3, sin migraciones
# hacia abajo).
if [[ "$LATEST_TAG" -gt 0 ]] && ! git merge-base --is-ancestor "$(tag_commit "$LATEST_TAG")" HEAD; then
  die "Este commit no contiene lo último que se instaló ($PREFIX$LATEST_TAG)." \
    "Su código puede ser más viejo que el instalado, y su base no se abriría. Compila desde una rama que lo contenga" \
    "(git merge $PREFIX$LATEST_TAG), o desde la propia etiqueta si quieres reinstalar esa."
fi

# --- El dispositivo --------------------------------------------------------------------------------------
step "Dispositivo"
mapfile -t DEVICES < <(MSYS_NO_PATHCONV=1 "$ADB" devices | tr -d '\r' | sed -n '2,$p' | awk 'NF >= 2 { print $1 " " $2 }')
if [[ -z "$SERIAL" ]]; then
  READY=()
  NOT_READY=()
  for d in "${DEVICES[@]}"; do
    if [[ "${d#* }" == device ]]; then READY+=("${d%% *}"); else NOT_READY+=("$d"); fi
  done
  [[ ${#DEVICES[@]} -gt 0 ]] || die "No hay ningún móvil ni tableta conectados." \
    "En el móvil: Ajustes → Información del teléfono; en una tableta Samsung: Ajustes → Información de la tableta" \
    "→ Información de software. Toca 7 veces «Número de compilación» y después, en Opciones de desarrollador," \
    "activa Depuración USB. Conéctalo y vuelve a ejecutar esto."
  # Con uno sin autorizar y otro listo, elegir solo podría ser elegir el que no era.
  [[ ${#NOT_READY[@]} -eq 0 ]] || die "Hay un dispositivo que no está listo: ${NOT_READY[*]}." \
    "Si es tu móvil o tu tableta, desbloquéalo y acepta el aviso «¿Permitir depuración USB?». Para elegir otro: -s SERIE."
  [[ ${#READY[@]} -eq 1 ]] || die "Hay más de un dispositivo: ${READY[*]}." "Elige uno con -s SERIE."
  SERIAL="${READY[0]}"
  if [[ "$SERIAL" == emulator-* || "$(adb_shell getprop ro.kernel.qemu)" == 1 ]]; then
    die "El único dispositivo conectado es un emulador ($SERIAL), no un móvil ni una tableta." \
      "Si de verdad quieres instalar ahí, dilo con -s $SERIAL."
  fi
fi
STATE="$(MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" get-state 2> /dev/null | tr -d '\r' || true)"
[[ "$STATE" == device ]] || die "El dispositivo $SERIAL no está listo (${STATE:-no responde})."
MODEL="$(adb_shell getprop ro.product.manufacturer) $(adb_shell getprop ro.product.model)"
SDK_INT="$(adb_shell getprop ro.build.version.sdk)"
echo "$SERIAL: $MODEL, Android API $SDK_INT"
# Los mensajes de aquí en adelante nombran lo que hay conectado: «el móvil» o «la tableta».
if [[ "$(adb_shell getprop ro.build.characteristics)" == *tablet* ]]; then
  EL_D="la tableta" DEL_D="de la tableta"
else
  EL_D="el móvil" DEL_D="del móvil"
fi
[[ "$SDK_INT" -ge 26 ]] || die "Lectio pide Android 8.0 (API 26) o superior."

INSTALLED_CODE=0
PKG_DUMP=""
PACKAGES="$(adb_shell pm list packages "$APP_ID")" || die "No consigo leer qué apps hay en $EL_D."
if grep -qx "package:$APP_ID" <<< "$PACKAGES"; then
  PKG_DUMP="$(package_dump)"
  INSTALLED_CODE="$(version_in "$PKG_DUMP")"
  [[ -n "$INSTALLED_CODE" ]] || die "Lectio está instalada pero no consigo leer su versión."
  echo "Instalada: versión $INSTALLED_CODE."
else
  echo "Lectio no está instalada: será la primera instalación."
fi

# --- La versión que se instala -----------------------------------------------------------------------------
# Se decide después de mirar el móvil: una versión que se instaló y no llegó a etiquetarse (un cable que se suelta
# justo después) también cuenta como usada.
max() { local m=$1 v; for v in "$@"; do ((v > m)) && m=$v; done; echo "$m"; }
TARGET="$CURRENT"
if [[ "$NEW_VERSION" == yes ]]; then
  if [[ -z "$(tag_commit "$CURRENT")" && "$CURRENT" -gt "$LATEST_TAG" && "$CURRENT" -gt "$INSTALLED_CODE" ]]; then
    echo "La versión $CURRENT no tiene etiqueta ni está en $EL_D: se instala esa, sin subir el número."
  else
    TARGET=$(($(max "$CURRENT" "$LATEST_TAG" "$INSTALLED_CODE") + 1))
  fi
fi

[[ "$TARGET" -ge 2 ]] || die "La versión 1 es la de las compilaciones de desarrollo y no se instala." \
  "Usa --nueva-version."
if [[ "$TARGET" -lt "$LATEST_TAG" ]]; then
  die "Ya se instaló la versión $LATEST_TAG ($PREFIX$LATEST_TAG) y este commit dice $TARGET." \
    "Con código nuevo, sube la versión: bash scripts/movil/instalar.sh --nueva-version"
fi
TAGGED="$(tag_commit "$TARGET")"
if [[ -n "$TAGGED" && "$TAGGED" != "$HEAD_SHA" ]]; then
  die "La versión $TARGET ya se instaló desde otro commit (${TAGGED:0:9}, etiqueta $PREFIX$TARGET)." \
    "Con código nuevo, sube la versión: bash scripts/movil/instalar.sh --nueva-version"
fi
if [[ "$INSTALLED_CODE" -gt "$TARGET" ]]; then
  die "En $EL_D está la versión $INSTALLED_CODE, más nueva que la $TARGET que se compilaría." \
    "Android no deja bajar de versión sin desinstalar, y desinstalar borra los datos." \
    "Con código nuevo: bash scripts/movil/instalar.sh --nueva-version"
fi
# Android sí deja instalar el mismo número encima, y ahí está el hueco: un código distinto con el mismo número
# podría traer otro esquema de Room, que no abriría la base. El mismo número solo vale para el mismo commit.
if [[ "$INSTALLED_CODE" -eq "$TARGET" && "$TAGGED" != "$HEAD_SHA" ]]; then
  die "En $EL_D ya está la versión $TARGET y este commit no tiene la etiqueta $PREFIX$TARGET." \
    "Puede ser una instalación que no llegó a etiquetarse. Con código nuevo: --nueva-version, que subirá a la $((TARGET + 1))." \
    "Si sabes de qué commit salió la $DEL_D, etiquétalo: git tag -a $PREFIX$TARGET <commit> -m \"Lectio 0.$TARGET\""
fi
[[ "$INSTALLED_CODE" -eq 0 ]] || ! in_foreground || die "Lectio está abierta en primer plano en $EL_D." \
  "Instalar encima la cierra de golpe, y una lectura en marcha se cortaría. Sal de la app y vuelve a ejecutar esto."

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# --- La firma de la instalada, antes de compilar nada -------------------------------------------------------
# Si no es la de Lectio, ninguna versión entrará encima y no tiene sentido seguir.
if [[ "$INSTALLED_CODE" -gt 0 ]]; then
  APK_PATHS="$(adb_shell pm path "$APP_ID")" || die "No encuentro el APK instalado de Lectio en $EL_D."
  INSTALLED_PATH="$(sed -n '/base\.apk$/{s/^package://p;q;}' <<< "$APK_PATHS")"
  [[ -n "$INSTALLED_PATH" ]] || die "No encuentro el APK instalado de Lectio en $EL_D."
  adb_ pull "$INSTALLED_PATH" "$(winpath "$WORK/instalada.apk")" > /dev/null \
    || die "No he podido copiar el APK instalado para comprobar su firma."
  INSTALLED_DIGEST="$(cert_digest "$WORK/instalada.apk")"
  if [[ "$INSTALLED_DIGEST" != "$EXPECTED" ]]; then
    if grep -q 'flags=\[.*DEBUGGABLE' <<< "$PKG_DUMP"; then
      # Una depurable se deja leer con run-as: sus datos se copian al PC tal cual antes de decir nada más, para
      # que desinstalarla, si el usuario decide hacerlo, no sea perderlos.
      mkdir -p "$COPIAS"
      RAW="$COPIAS/$STAMP-lectio-depurable-v$INSTALLED_CODE.tar"
      if adb_ exec-out run-as "$APP_ID" tar cf - . > "$RAW" 2> /dev/null && [[ -s "$RAW" ]]; then
        SAVED="Sus datos, copiados tal cual en el PC: $RAW."
      else
        rm -f "$RAW"
        SAVED="No he podido copiar sus datos al PC (run-as no respondió)."
      fi
      die "La Lectio $DEL_D es una compilación de depuración, firmada con la clave de un PC y no con la de Lectio." \
        "Ninguna versión firmada con la de Lectio puede entrar encima: Android exige la misma clave." \
        "$SAVED" \
        "Si es la de la fase 1, no tiene Ajustes → Datos y su base no se restaura en esta: no hay camino escrito" \
        "para pasar sus sesiones a la de publicación (docs/02 §7.6). Decide tú: si no tiene nada que conservar," \
        "desinstálala desde los ajustes $DEL_D y vuelve a ejecutar esto. Este script no desinstala nunca."
    fi
    die "La Lectio $DEL_D está firmada con otra clave (${INSTALLED_DIGEST:-sin firma legible})." \
      "Ninguna versión firmada con la de Lectio puede entrar encima: Android exige la misma clave." \
      "NO la desinstales para «arreglarlo»: desinstalar borra sus datos. Antes, lee docs/02 §7.6: si tiene" \
      "Ajustes → Datos, «Exportar el volcado (.json)» guarda lo que esta versión puede restaurar (volcados v10, v11 y v12)."
  fi
  echo "Firma de la instalada: la de Lectio."
fi

# --- La clave y su contraseña, comprobadas antes de copiar, commitear o compilar nada ---------------------
KEY_ALIAS="$(prop 'lectio\.signing\.keyAlias' || true)"
KEY_ALIAS="${KEY_ALIAS:-lectio}"
[[ -n "$STORE_FILE" ]] || die "Lectio tiene clave (su huella está en $HUELLA_FILE) pero este PC no sabe dónde está." \
  "Recupera lectio-release.jks de tu copia y añade a $PROPS, con barras normales:" \
  "lectio.signing.storeFile=C:/ruta/a/lectio-release.jks" "lectio.signing.keyAlias=lectio"
[[ -f "$STORE_FILE" ]] || die "No está la clave en $STORE_FILE (lo dice lectio.signing.storeFile en $PROPS)." \
  "Recupérala de tu copia y ponla ahí: sin ella no se puede actualizar la app $DEL_D."
if [[ -z "${LECTIO_SIGNING_PASSWORD:-}" ]]; then
  LECTIO_SIGNING_PASSWORD="$(prop 'lectio\.signing\.storePassword' || true)"
fi
if [[ -z "${LECTIO_SIGNING_PASSWORD:-}" ]]; then
  [[ -t 0 ]] || die "Falta la contraseña de la clave y esto no es una terminal donde pedirla." \
    "Ejecuta el script tú mismo, o define LECTIO_SIGNING_PASSWORD."
  # IFS vacío: sin él, read se come los espacios de los extremos y la contraseña sería otra.
  IFS= read -r -s -p "Contraseña de la clave de Lectio: " LECTIO_SIGNING_PASSWORD
  echo
fi
export LECTIO_SIGNING_PASSWORD
"$KEYTOOL" -list -keystore "$(winpath "$STORE_FILE")" -alias "$KEY_ALIAS" \
  -storepass:env LECTIO_SIGNING_PASSWORD < /dev/null > /dev/null 2>&1 \
  || die "La contraseña no abre la clave $STORE_FILE (o no tiene la entrada «$KEY_ALIAS»)." \
    "No se ha tocado nada."

# --- Copia de lo que hay en Documents/Lectio --------------------------------------------------------------
if [[ "$INSTALLED_CODE" -gt 0 && "$BACKUP" == yes ]]; then
  step "Copia de $DEVICE_EXPORT_DIR"
  LISTING="$(adb_shell "ls $DEVICE_EXPORT_DIR 2> /dev/null" || true)"
  if [[ -n "$LISTING" ]]; then
    DEST="$COPIAS/$STAMP-antes-de-la-$TARGET"
    mkdir -p "$DEST"
    adb_ pull "$DEVICE_EXPORT_DIR" "$(winpath "$DEST")" > /dev/null \
      || die "No he podido copiar $DEVICE_EXPORT_DIR al PC. No se ha instalado nada." \
        "Si quieres seguir sin copia: --sin-copia."
    echo "Copiado en $DEST"
    # La copia diaria no es una foto de ahora: la escribe un trabajo diario, solo los días con actividad, y una
    # vez escrita la de hoy no se rehace hasta mañana (docs/03 §5.2). Se dice siempre de cuándo es la última.
    NEWEST="$(adb_shell "stat -c '%Y %n' $DEVICE_EXPORT_DIR/* 2> /dev/null" | sort -n | tail -1 || true)"
    if [[ -n "$NEWEST" ]]; then
      WHEN="$(date -d "@${NEWEST%% *}" '+%Y-%m-%d %H:%M' 2> /dev/null || echo "${NEWEST%% *}")"
      NEWEST_NAME="${NEWEST#* }"
      echo "Lo más reciente que había es ${NEWEST_NAME##*/} ($WHEN): lo leído después no está en ninguna copia."
      echo "Para una al minuto: Ajustes → Datos → «Exportar el volcado (.json)», guárdala en Documents/Lectio"
      echo "y vuelve a ejecutar esto, que copia esa carpeta entera."
    fi
  else
    echo "AVISO: $EL_D no tiene nada en $DEVICE_EXPORT_DIR, así que no hay nada que copiar."
    echo "       La copia diaria va ahí desde Android 10 y solo los días con actividad; antes, exporta a mano"
    echo "       desde Ajustes → Datos y guárdalo en Documents/Lectio."
  fi
fi

# --- Subir la versión ------------------------------------------------------------------------------------
if [[ "$TARGET" != "$CURRENT" ]]; then
  step "Versión $TARGET"
  sed "s/^val releaseNumber = $CURRENT\$/val releaseNumber = $TARGET/" "$GRADLE_FILE" > "$WORK/build.gradle.kts"
  grep -qx "val releaseNumber = $TARGET" "$WORK/build.gradle.kts" || die "No he podido cambiar la versión en $GRADLE_FILE."
  cp "$WORK/build.gradle.kts" "$GRADLE_FILE"
  git add "$GRADLE_FILE"
  git commit -q -m "chore(app): versión $TARGET para instalar" -- "$GRADLE_FILE"
  HEAD_SHA="$(git rev-parse HEAD)"
  echo "Commit ${HEAD_SHA:0:9}: chore(app): versión $TARGET para instalar"
fi

# --- Compilar --------------------------------------------------------------------------------------------
step "Compilar la versión $TARGET"
# Sin la caché de configuración: guardaría la contraseña en .gradle/configuration-cache, cifrada con una clave que
# está en el mismo PC, y para una compilación suelta no ahorra nada.
GRADLE_ARGS=(":app:assembleRelease" "--no-configuration-cache"
  "-Plectio.signing.storeFile=$STORE_FILE" "-Plectio.signing.keyAlias=$KEY_ALIAS")
BEFORE_BUILD="$(git status --porcelain --untracked-files=all)"
./gradlew "${GRADLE_ARGS[@]}" --console=plain > "$WORK/gradle.log" 2>&1 || {
  tail -40 "$WORK/gradle.log" >&2
  die "La compilación ha fallado (arriba, el final del registro). No se ha instalado nada."
}
# Otra sesión en el mismo checkout puede cambiar de rama mientras se compila: lo compilado no sería este commit.
[[ "$(git rev-parse HEAD)" == "$HEAD_SHA" && "$(git symbolic-ref -q --short HEAD || echo '(sin rama)')" == "$BRANCH" ]] \
  || die "El checkout ha cambiado de commit o de rama mientras se compilaba: lo compilado no es ${HEAD_SHA:0:9}." \
    "No se ha instalado nada. Vuelve a ejecutarlo cuando nadie más esté usando este checkout."
# Compilar no debe cambiar nada que git vea. Si lo hace, casi siempre es Room escribiendo un esquema nuevo: un
# esquema que no está en git en el móvil es la base «rancia» de G431, que no se arregla sin borrar los datos.
AFTER_BUILD="$(git status --porcelain --untracked-files=all)"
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
# Otra vez, justo antes: compilar tarda minutos, y en ese rato se puede haber abierto una lectura.
[[ "$INSTALLED_CODE" -eq 0 ]] || ! in_foreground || die "Lectio se ha abierto en $EL_D mientras se compilaba." \
  "Instalar encima la cerraría de golpe. Sal de la app y vuelve a ejecutar esto: el APK ya está compilado."
echo "(Si $EL_D pregunta —Play Protect, «instalar por USB»—, acepta en la pantalla.)"
# -r reemplaza conservando los datos. Ni -d (bajar de versión) ni -t: lo que no entre así no entra.
if ! OUT="$(adb_ install -r "$(winpath "$APK")" 2>&1 | tr -d '\r')"; then :; fi
echo "$OUT" | tail -3
if ! grep -q '^Success' <<< "$OUT"; then
  case "$OUT" in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*) hint="La app $DEL_D está firmada con otra clave." ;;
    *INSTALL_FAILED_VERSION_DOWNGRADE*) hint="La app $DEL_D es una versión más nueva." ;;
    *INSTALL_FAILED_USER_RESTRICTED* | *INSTALL_FAILED_ABORTED*) hint="Se ha rechazado en $EL_D: acepta el aviso de la pantalla." ;;
    *INSTALL_FAILED_INSUFFICIENT_STORAGE*) hint="No queda espacio en $EL_D." ;;
    *) hint="Arriba está lo que dice Android." ;;
  esac
  die "No se ha instalado. $hint" "Lo que había en $EL_D sigue igual. NO lo desinstales para arreglarlo."
fi

# La etiqueta, en cuanto Android dice que está: si algo falla después, el número ya consta como usado.
if [[ -z "$(tag_commit "$TARGET")" ]]; then
  git tag -a "$PREFIX$TARGET" -m "Lectio 0.$TARGET, instalada en $MODEL ($SERIAL) el $(date +%Y-%m-%d)" "$HEAD_SHA" \
    || die "Instalada, pero no he podido crear la etiqueta: git tag -a $PREFIX$TARGET ${HEAD_SHA:0:9} -m \"Lectio 0.$TARGET\""
  echo "Etiqueta $PREFIX$TARGET en ${HEAD_SHA:0:9}."
fi
mkdir -p "$COPIAS/apk"
cp "$APK" "$COPIAS/apk/lectio-0.$TARGET-${HEAD_SHA:0:9}.apk"

NOW_CODE="$(version_in "$(package_dump)")"
[[ "$NOW_CODE" == "$TARGET" ]] || die "Android dice Success pero la versión instalada es ${NOW_CODE:-?}, no $TARGET."

cat << EOF

Instalada Lectio 0.$TARGET en $MODEL.
  El APK, por si hay que reinstalar exactamente esta: $COPIAS/apk/lectio-0.$TARGET-${HEAD_SHA:0:9}.apk
  Sube el commit y la etiqueta para no perderlos:  git push origin HEAD $PREFIX$TARGET
EOF
if [[ "$INSTALLED_CODE" -gt 0 ]]; then
  cat << EOF
  Una sesión que dejaste a medias antes de actualizar se puede retomar, pero guarda la versión con que se abrió:
  lo leído en ella desde ahora contará como de la $INSTALLED_CODE.
EOF
else
  cat << EOF

Primera vez en $EL_D:
  - Lectio sin restricciones de batería (en una Samsung, también fuera de «Apps en suspensión»): si no, el
    sistema se lleva los avisos de retención y la copia diaria.
  - Antes de medir nada, Ajustes → Diagnóstico → Verificación de timing (docs/08 §7, en cada dispositivo
    nuevo), con el ahorro de batería apagado. Haz antes un bloque de prueba y pulsa «Entendido» en el aviso
    de pantalla completa, que sale la primera vez.
  - Los avisos de las pruebas de retención: la app no pide el permiso sola. En Ajustes → Entrenamiento,
    elige la «Hora del aviso» y pulsa «Permitir los avisos».
EOF
fi

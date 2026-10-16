#!/usr/bin/env bash
# Crea la clave con la que se firma Lectio para el móvil (docs/02 §7). Se ejecuta UNA vez en la vida de la
# app, y la ejecutas tú en una terminal, porque la contraseña tiene que ser tuya:
#
#   bash scripts/movil/crear-clave.sh
#
# Android solo instala una versión encima de otra si las dos llevan la misma clave. Si la clave se pierde,
# ninguna versión nueva entra encima de la del móvil y la única salida es desinstalar, que borra lectio.db.
# Por eso este script se niega a crear una segunda, y al terminar te pide guardarla en dos sitios.
#
# Deja tres cosas:
#  - la clave, en ~/lectio-clave/lectio-release.jks (PKCS12, RSA de 4096 bits, cien años);
#  - su ruta en ~/.gradle/gradle.properties (`lectio.signing.storeFile`), fuera del repositorio;
#  - su huella, en scripts/movil/huella-clave.txt, que sí va al repositorio: es pública, no sirve para firmar,
#    e instalar.sh no instala un APK firmado con otra.
#
# Para probarlo sin tocar nada de verdad: LECTIO_CLAVE_DIR, LECTIO_GRADLE_PROPERTIES y LECTIO_HUELLA_FILE
# cambian los tres destinos, y LECTIO_SIGNING_PASSWORD evita la pregunta.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

die() {
  printf '\nERROR: %s\n' "$1" >&2
  shift
  for line in "$@"; do printf '       %s\n' "$line" >&2; done
  exit 1
}

# Las herramientas de Windows (keytool, java) no entienden /c/Users/…: se les pasa C:/Users/….
winpath() {
  if command -v cygpath > /dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi
}

KEY_DIR="${LECTIO_CLAVE_DIR:-$HOME/lectio-clave}"
KEYSTORE="$KEY_DIR/lectio-release.jks"
ALIAS=lectio
PROPS="${LECTIO_GRADLE_PROPERTIES:-${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties}"
HUELLA_FILE="${LECTIO_HUELLA_FILE:-scripts/movil/huella-clave.txt}"

# --- Nunca una segunda clave -----------------------------------------------------------------------------
if [[ -e "$KEYSTORE" ]]; then
  if [[ -f "$PROPS" ]] && grep -qE '^[[:space:]]*lectio\.signing\.storeFile[[:space:]]*=' "$PROPS"; then
    die "Ya hay una clave en $KEYSTORE y no se crea otra encima." \
      "$PROPS ya apunta a una clave: instalar.sh comprueba al instalar que su huella es la de Lectio."
  fi
  # El caso de un PC nuevo con la clave recuperada de la copia: lo que falta no es una clave, es decirle a
  # Gradle dónde está. instalar.sh comprueba la huella al compilar, así que una clave equivocada no pasaría.
  die "Ya hay una clave en $KEYSTORE y no se crea otra encima. Si es la de Lectio, a este PC solo le falta" \
    "saber dónde está: añade a $PROPS estas dos líneas y ejecuta instalar.sh, que comprueba su huella." \
    "lectio.signing.storeFile=$(winpath "$KEYSTORE")" "lectio.signing.keyAlias=$ALIAS"
fi
if [[ -f "$HUELLA_FILE" ]] && grep -qE '^[0-9a-f]{64}$' "$HUELLA_FILE"; then
  die "$HUELLA_FILE ya guarda la huella de la clave de Lectio: la app ya tiene clave." \
    "Una clave nueva haría imposible actualizar lo que ya esté instalado en el móvil." \
    "Si de verdad la has perdido, mira docs/02 §7 antes de nada: hay que exportar los datos primero."
fi
if [[ -f "$PROPS" ]] && grep -qE '^[[:space:]]*lectio\.signing\.storeFile[[:space:]]*=' "$PROPS"; then
  die "$PROPS ya apunta a una clave (lectio.signing.storeFile) y no se cambia por otra." \
    "Si esa clave ya no existe, borra esa línea a mano sabiendo lo que implica (docs/02 §7)."
fi

# --- keytool, el del JDK con que corre Gradle ----------------------------------------------------------
if [[ -n "${JAVA_HOME:-}" && ( -x "$JAVA_HOME/bin/keytool" || -x "$JAVA_HOME/bin/keytool.exe" ) ]]; then
  KEYTOOL="$JAVA_HOME/bin/keytool"
elif command -v keytool > /dev/null 2>&1; then
  KEYTOOL=keytool
else
  die "No encuentro keytool: define JAVA_HOME (el jbr de Android Studio sirve)."
fi

# --- La contraseña ---------------------------------------------------------------------------------------
if [[ -z "${LECTIO_SIGNING_PASSWORD:-}" ]]; then
  [[ -t 0 ]] || die "La contraseña se escribe en una terminal: ejecuta el script tú mismo."
  echo "La clave se protege con una contraseña. Elige una que no uses en otro sitio y guárdala en tu"
  echo "gestor de contraseñas: sin ella la clave no sirve, y sin la clave no se puede actualizar la app."
  echo "No se ve al escribirla."
  # IFS vacío: sin él, read se come los espacios de los extremos, y la clave quedaría cifrada con otra
  # contraseña que la del gestor (que es la que usarán Android Studio o Play App Signing).
  IFS= read -r -s -p "Contraseña (6 caracteres o más): " first
  echo
  IFS= read -r -s -p "Otra vez: " second
  echo
  [[ "$first" == "$second" ]] || die "Las dos contraseñas no coinciden. No se ha creado nada."
  LECTIO_SIGNING_PASSWORD="$first"
  unset first second
fi
[[ ${#LECTIO_SIGNING_PASSWORD} -ge 6 ]] || die "keytool pide al menos 6 caracteres. No se ha creado nada."
export LECTIO_SIGNING_PASSWORD

# --- La clave --------------------------------------------------------------------------------------------
# El certificado va dentro de cada APK y lo puede leer cualquiera: solo lleva el nombre de la app y el de
# usuario de git, sin comas ni signos que keytool lea como separadores.
OWNER="$(git config user.name 2> /dev/null | tr -d ',=+<>#;"\\' || true)"
DNAME="CN=Lectio, O=${OWNER:-Lectio}"

mkdir -p "$KEY_DIR"
"$KEYTOOL" -genkeypair -keystore "$(winpath "$KEYSTORE")" -storetype PKCS12 -alias "$ALIAS" \
  -keyalg RSA -keysize 4096 -validity 36500 -dname "$DNAME" \
  -storepass:env LECTIO_SIGNING_PASSWORD < /dev/null \
  || die "keytool no ha podido crear la clave (arriba dice por qué)."

# La huella es la misma que apksigner llama «certificate SHA-256 digest»: el SHA-256 del certificado en DER.
CERT="$(mktemp)"
trap 'rm -f "$CERT"' EXIT
"$KEYTOOL" -exportcert -keystore "$(winpath "$KEYSTORE")" -alias "$ALIAS" -file "$(winpath "$CERT")" \
  -storepass:env LECTIO_SIGNING_PASSWORD < /dev/null > /dev/null 2>&1 \
  || die "La clave se ha creado en $KEYSTORE, pero no he podido leer su certificado."
if command -v sha256sum > /dev/null 2>&1; then
  HUELLA="$(sha256sum "$CERT" | cut -d' ' -f1)"
else
  HUELLA="$(shasum -a 256 "$CERT" | cut -d' ' -f1)"
fi

mkdir -p "$(dirname "$HUELLA_FILE")"
{
  echo "# Huella SHA-256 del certificado con que se firma Lectio (crear-clave.sh, $(date +%Y-%m-%d))."
  echo "# instalar.sh no instala un APK firmado con otro. Es pública: no sirve para firmar nada."
  echo "$HUELLA"
} > "$HUELLA_FILE"

# --- Gradle sabe dónde está ------------------------------------------------------------------------------
# Con barras normales: en un .properties la barra invertida es un escape y C:\Users se leería mal.
STORE_PATH="$(winpath "$KEYSTORE")"
mkdir -p "$(dirname "$PROPS")"
if [[ -s "$PROPS" && -n "$(tail -c 1 "$PROPS")" ]]; then echo >> "$PROPS"; fi
{
  echo
  echo "# Lectio: la clave de publicación (scripts/movil/crear-clave.sh, $(date +%Y-%m-%d))."
  echo "lectio.signing.storeFile=$STORE_PATH"
  echo "lectio.signing.keyAlias=$ALIAS"
} >> "$PROPS"

# Guardar la contraseña es cómodo —instalar.sh no la pregunta y una sesión de Claude puede actualizar la
# app sola— pero la deja en claro en un fichero que se lee a menudo. Por defecto, no.
SAVED=no
if [[ -t 0 && -z "${LECTIO_NO_PREGUNTAR:-}" ]]; then
  echo
  echo "¿Guardo también la contraseña en $PROPS?"
  echo "  Sí: instalar.sh no te la pedirá, y una sesión de Claude podrá instalar versiones sola."
  echo "  No: te la pedirá en cada actualización, y solo estará en tu gestor de contraseñas."
  read -r -p "¿Guardarla? [s/N] " answer
  if [[ "$answer" =~ ^[sS]$ ]]; then
    # En un .properties, «\» es un escape y lo que no es ASCII se lee como Latin-1: con eso, la contraseña
    # que leería Gradle no sería la tuya. Mejor no guardarla que guardar otra.
    if LC_ALL=C grep -q '[^ -~]' <<< "$LECTIO_SIGNING_PASSWORD" || [[ "$LECTIO_SIGNING_PASSWORD" == *\\* ]]; then
      echo "Tu contraseña lleva caracteres que un .properties no guarda tal cual (tildes, ñ o «\\»): no la guardo."
    else
      echo "lectio.signing.storePassword=$LECTIO_SIGNING_PASSWORD" >> "$PROPS"
      SAVED=yes
    fi
  fi
fi

cat << EOF

Hecho.
  Clave:   $STORE_PATH
  Huella:  $HUELLA  (en $HUELLA_FILE)
  Gradle:  $PROPS$([[ $SAVED == yes ]] && echo " (con la contraseña)")

Ahora, antes de instalar nada:
  1. Copia $STORE_PATH fuera de este PC (un USB, tu nube) y guarda la contraseña en tu gestor.
     Sin las dos cosas no podrás actualizar la app del móvil sin borrar sus datos.
  2. Commitea la huella:  git add $HUELLA_FILE && git commit -m "chore(scripts/movil): la huella de la clave de Lectio"
  3. Con el móvil conectado:  bash scripts/movil/instalar.sh
EOF

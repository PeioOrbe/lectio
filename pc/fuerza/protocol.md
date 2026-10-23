# El protocolo de la fuerza, v1

El contrato entre la tableta (Lectio dev, `:domain` y `:data:strength-remote`) y el servicio del PC
(`pc/fuerza/fuerza/`). Es la versión escrita de G798 (el formato `LFZ1`) y G799 (el protocolo), del contrato de la
capa B de la fase 12, §2, §3 y §11; de G813 (los eventos del detector) y G814 (el modo de prueba), del de la capa
D, §1 y §2; de G822 (los clips y el borrado de la grabación), del de la capa E, §1; del contrato de la capa C1 (el
detector sin calibrar: los discos en la cabecera, §1.2, y la pasada del fichero, §2.5); y del de la capa C2a (la carga
por el grosor de los discos: los tres campos nuevos de `load`, su emisión y sus ejemplos, §3.4 y §5.4). **Si este fichero y el código
de un lado no dicen lo mismo, el defecto es del código**; y si este fichero está mal, se arregla aquí y en los dos
lados a la vez.

Los ejemplos de `protocol/examples/` (§5) son la parte que se comprueba: los dos lados leen `sample.lfz` y
`truncated.lfz` en sus tests, y el del PC compara sus respuestas con los JSON. Los genera
`protocol/examples/generar.py` y **no se editan a mano**.

El servicio **recibe, guarda y responde «recibido»**, y desde la capa E corta un clip por serie de su copia de la
grabación y la borra cuando la tableta se lo pide (§2.4). Desde la capa C1, **si el PC tiene los modelos y la gráfica,
analiza el vídeo**: el directo según llega (§3.4) y cada grabación subida entera (§2.5), con el mismo detector. Es un
detector **sin calibrar** —todas sus cifras son 🟦 hasta las primeras sesiones reales (capa C2)—, que cuenta reps,
reconoce el ejercicio y, desde la capa C2a, **lee la carga por el grosor de los discos** con la barra quieta en los
soportes (los `load`, §3.4), pero no mide la técnica. Un PC sin modelos o sin
gráfica no analiza, y la tableta se porta como con el de la capa B. El **modo de prueba** (`serve --replay`,
`README.md` §8) manda los mismos eventos reproduciendo un guion, y no mide nada.

Convenciones: todos los enteros binarios van en **big-endian**; `u8`, `u32` sin signo, `i64` con signo en complemento a
dos. 1 KiB = 1.024 bytes y 1 MiB = 1.048.576 bytes. «SHA-256» es siempre su forma en **64 dígitos hexadecimales en
minúscula**. Las cifras marcadas 🟦 son hipótesis de esta capa, no medidas.

---

## 1. El formato `LFZ1` (G798)

Un fichero propio de registros, no un MP4: un MP4 de `MediaMuxer` es ilegible si el proceso muere antes de `stop()`,
y con registros que se añaden todo lo escrito hasta el último registro bueno se lee. **El mismo registro son los mismos
bytes** en el fichero de la tableta, en el WebSocket y en el fichero del PC, y la cabecera también.

Un fichero es una cabecera seguida de cero o más registros, sin nada entre ellos ni al final.

### 1.1 La cabecera

| Desde | Bytes | Campo |
|---:|---:|---|
| 0 | 4 | `LFZ1` en ASCII: `4C 46 5A 31` |
| 4 | 4 | `u32` *n*: la longitud del JSON de formato, **1 ≤ n ≤ 65.536** (64 KiB) |
| 8 | *n* | el JSON de formato, en UTF-8 |

La cabecera ocupa `8 + n` bytes.

### 1.2 El JSON de formato

Un **objeto** JSON con estos trece campos. Los once primeros son obligatorios; los dos últimos, la barra y los discos
congelados de la sesión, entraron en la capa C1 y son **opcionales al leer** —una grabación de antes no los tiene, y
`null` vale lo mismo que si no estuvieran—, pero quien escribe los pone siempre. Los campos que el lector no conoce
**se ignoran**; uno obligatorio que falte, o cualquiera que esté con otro tipo, hace la cabecera **inválida**.

| Campo | Tipo | Qué es | Válido si |
|---|---|---|---|
| `format` | texto | el nombre del formato | es exactamente `"LFZ1"` |
| `sessionId` | texto | el id de la sesión de la tableta | no está vacío; en el directo, además, es el `{id}` de la ruta (§3.3) |
| `codec` | texto | el códec del payload: `"h264"` en la v1 | no está vacío |
| `widthPx` | entero | el ancho del fotograma **codificado** | > 0 |
| `heightPx` | entero | el alto del fotograma codificado | > 0 |
| `rotationDegrees` | entero | lo que hay que girar el fotograma para verlo de pie | 0, 90, 180 o 270 |
| `mirrored` | booleano | si lo codificado está en espejo (el detector lee izquierda y derecha) | — |
| `fps` | entero | los fotogramas por segundo pedidos al códec | > 0 |
| `bitrateBps` | entero | la tasa pedida al códec, en bits por segundo | > 0 |
| `lens` | texto | la cámara: `"FRONT"` en la v1 | no está vacío |
| `startedAt` | texto | el instante de empezar, ISO-8601 en UTC (`Instant.toString()`) | es texto; el lector no lo interpreta |
| `barWeightKg` | número o `null` | el peso de la barra congelada de la sesión, en kg (`20.0`) | opcional; si está, un número finito |
| `discs` | lista o `null` | el inventario de discos congelado de la sesión, un objeto por disco, en su orden (abajo) | opcional; si está, una lista de discos válidos |

Cada disco de `discs` es un objeto con **exactamente** estas cinco claves, en este orden al escribir (el nombre del
color no viaja: al PC no le sirve):

| Clave | Tipo | Qué es |
|---|---|---|
| `weightKg` | número | lo que pesa un disco, en kg |
| `count` | entero | cuántos hay de ese disco |
| `colorArgb` | entero o `null` | su color, como un `Int` de Kotlin: 32 bits **con signo** (`-13939045`); `null`, sin color |
| `diameterMm` | entero o `null` | su diámetro, en mm; `null`, sin medir |
| `thicknessMm` | entero o `null` | su grosor, en mm; `null`, sin medir |

De los discos solo se comprueban **los tipos**, como al leer `Lfz1Disc` en Kotlin: un rango que un lado impusiera y el
otro no haría que el PC rechazara en el directo (`bad_header`) una cabecera que la tableta da por buena. Una clave que
falte o con otro tipo, un `count` o un entero que no quepa en 32 bits con signo, o un número que no sea finito, hacen
la cabecera inválida. Desde la capa C2a el PC **usa** `diameterMm` y `thicknessMm` —lee la carga por el grosor, con el
diámetro común como regla (§3.4)— e ignora `colorArgb`. **Solo cuentan los pesos utilizables**, los de `count ≥ 2`: uno
con `count` 1 no cabe en una carga simétrica y no entra en nada, tampoco en el diámetro. `D`, el diámetro común, es la
mediana de sus `diameterMm`. Si a alguno de ellos le falta el diámetro o el grosor, o sus diámetros difieren más de 5 mm
🟦 (el mayor menos el menor), el PC no lee la carga —manda los dos lados a `null`— pero sigue diciendo si los discos
cambiaron (`previous`). La misma regla, letra por letra, en `DiscWidths.check` de la tableta.

«Entero» es un número JSON sin parte decimal ni exponente (`1920`, no `1920.0` ni `1.92e3`) que cabe en 32 bits con
signo, como un `Int` de Kotlin (de −2.147.483.648 a 2.147.483.647); un booleano no es un entero. «Número» es un número
JSON finito, con decimales o sin ellos (`20.0` o `20`). El congelado de la sesión guarda el tamaño de pie (G778); la
cabecera, el codificado.

**Quien escribe** pone el JSON **compacto** (sin espacios ni saltos de línea), con las claves **en el orden de las
tablas**, en UTF-8 y sin escapar lo que no es ASCII: los once de siempre y, detrás, la barra y los discos del
congelado de la sesión, que la tableta escribe siempre; si alguno faltara, **no se escribe** (ni como `null`), que es
lo que hace Kotlin con `@EncodeDefault(NEVER)`. En Kotlin, `Lfz1Header` y `Lfz1Disc` con sus propiedades en ese orden; en Python,
`json.dumps(campos, separators=(",", ":"), ensure_ascii=False)`, con los kg siempre como `float` (`20.0`, no `20`).
Así la misma cabecera son los mismos bytes en los dos lados (§5). **Quien lee** no depende ni del orden ni de los
espacios.

### 1.3 Los registros

| Desde | Bytes | Campo |
|---:|---:|---|
| 0 | 1 | `u8 kind`: **1** = configuración del códec (SPS/PPS), **2** = fotograma |
| 1 | 1 | `u8 flags`: bit 0 = fotograma clave; los otros siete, 0 |
| 2 | 8 | `i64 ptsMicros` |
| 10 | 4 | `u32 length`: la longitud del payload, **≤ 8.388.608** (8 MiB) |
| 14 | 4 | `u32 crc32` del payload: CRC-32 de IEEE 802.3, el de `java.util.zip.CRC32` y `zlib.crc32` |
| 18 | `length` | el payload: H.264 en Annex B tal como lo da `MediaCodec` |

Un registro ocupa `18 + length` bytes.

**Quien escribe**:
- La configuración: `kind = 1`, `flags = 0`, `ptsMicros = 0`.
- Un fotograma: `kind = 2`, el bit 0 de `flags` si es clave, y `ptsMicros = presentationTimeUs − PTS₀`, con PTS₀ el
  del **primer fotograma escrito** (G776): el primero vale 0 y el último es la duración grabada.
- No escribe registros vacíos.

### 1.4 Cómo se lee

1. **La cabecera.** Si el fichero no empieza por `LFZ1`, si *n* es 0 o pasa de 65.536, si no hay *n* bytes detrás,
   si no son UTF-8 válido, si no son un objeto JSON o si a ese objeto le falta un campo o lo tiene mal (§1.2), la
   cabecera es **inválida** y eso **es un error**: no hay grabación que leer.
2. **Los registros, uno detrás de otro**, hasta el final o hasta el primero **incompleto o inválido**:
   - quedan menos de 18 bytes;
   - `kind` no es 1 ni 2;
   - `flags` tiene encendido algún bit que no es el 0;
   - `length` pasa de 8.388.608;
   - quedan menos de `length` bytes;
   - el CRC-32 del payload no es `crc32`.
3. **Ahí se para.** Lo de antes es la grabación; lo de después, empezando por el registro malo, es la **cola
   ignorada**: `tailBytesIgnored = tamaño del fichero − final del último registro bueno`. **No es un error**: un corte
   de luz deja un registro a medias, ceros o basura al final. Un fichero que acaba justo tras un registro bueno
   tiene la cola a 0.

El lector **no** mira más que eso: ni el orden ni el signo de `ptsMicros`, ni que un registro de configuración traiga
el bit 0 (allí no significa nada), ni lo que hay dentro del H.264. Un `length` de 0 con `crc32 = 0` es un registro
válido. Lo que el vídeo diga de sí mismo es cosa del detector (capa C).

---

## 2. HTTP (G799)

### 2.1 Lo común

- **HTTP/1.1 en claro**, puerto **11435** 🟦, **solo en la red local**. La tableta solo conecta a una dirección
  `http://` que `RemoteEndpoint.isLanHttp` acepte (G802), y lo comprueba antes de **cada** petición y conexión.
- **La red, primero.** El PC solo atiende a direcciones de sus redes admitidas: `192.168.0.0/16` y el propio PC
  (`127.0.0.0/8`, `::1`), más las que se le añadan con `LECTIO_FUERZA_ALLOW` (ver `README.md`). A cualquier otra le
  contesta `403 {"error": "forbidden"}` y cierra la conexión **sin mirar nada más** de la petición: ni el token ni la
  ruta. No admite `10.0.0.0/8` entero porque el PC tiene un adaptador de VPN en esa red.
- **El token.** Todas las peticiones llevan `Authorization: Bearer <token>`, **menos `hello`**. Sin esa cabecera, con
  otro esquema o con otro token: `401 {"error": "unauthorized"}`. El token es el de `token.txt` del PC; el
  usuario lo copia en la tableta al emparejar.
- **El id de sesión**, `{id}` en las rutas: `[A-Za-z0-9_-]{1,64}`. Otro: `400 {"error": "bad_session_id"}`. El
  protocolo distingue mayúsculas, pero el disco de Windows no: dos ids que solo se diferencian en eso serían la
  misma carpeta del PC. La tableta usa UUID en minúscula.
- **El orden de las comprobaciones**: red (403), token (401), id (400) y, al final, la ruta (404 si no existe, 405
  si el método no es suyo). Una petición que no pasa una no llega a la siguiente: sin token, ni siquiera se sabe si
  la ruta existe.
- **Los cuerpos** son JSON en UTF-8 (`application/json`), menos el de un `PUT` de subida, que son bytes, y el de un
  clip (§2.4), que es un MP4. Los errores llevan siempre `{"error": "<código>"}` y a veces `"message"`, un texto en
  español para el registro: **la tableta no lo enseña ni lo interpreta**.

| Estado | Cuerpo | Cuándo |
|---|---|---|
| 400 | `{"error": "bad_session_id"}` | el `{id}` no cumple el patrón |
| 400 | `{"error": "bad_offset"}` | un `PUT` sin `offset` o con uno que no es un entero decimal ≥ 0 |
| 400 | `{"error": "bad_request"}` | el cuerpo de `complete` no es el JSON de §2.3, el de `clips` no es el de §2.4, o el `{name}` de un clip no es el nombre de un clip |
| 400 | `{"error": "not_websocket"}` | `live` sin la cabecera `Upgrade: websocket` |
| 400 | `{"error": "incomplete_body", "received": R}` | el cuerpo de un `PUT` se cortó a medias (casi nunca llega: la tableta ya no está) |
| 401 | `{"error": "unauthorized"}` | sin token o con otro |
| 403 | `{"error": "forbidden"}` | la dirección de la tableta no es de una red admitida |
| 404 | `{"error": "not_found"}` | la ruta no existe, o el clip pedido no está (§2.4) |
| 404 | `{"error": "no_recording"}` | `clips` con algún clip por cortar y ninguna grabación de la que cortarlo (§2.4), o `analysis` de una sesión sin una subida que cuadrara (§2.5) |
| 405 | `{"error": "method_not_allowed"}` | la ruta existe, el método no |
| 408 | `{"error": "body_timeout", "received": R}` | el cuerpo de un `PUT` dejó de llegar 30 s 🟦 |
| 409 | `{"received": R}` | el `offset` de un `PUT` no es lo que tiene el PC |
| 422 | `{"error": "mismatch", "received": 0}` | `complete` no cuadra |
| 500 | `{"error": "storage", "message": "…"}` | el PC no pudo escribir o leer su disco |
| 500 | `{"error": "clips_unavailable", "message": "…"}` | el PC no tiene PyAV y no puede cortar clips (§2.4); lo demás funciona |

### 2.2 `GET /v1/hello`

**Público**: no pide token, pero si lo trae dice si vale.

```json
{"service": "lectio-fuerza", "protocol": 1, "version": "0.2.0", "authorized": true}
```

- `authorized` es `true` solo con `Authorization: Bearer <el token del PC>`; sin cabecera, con otro esquema o con
  otro token, `false`, y el estado sigue siendo 200.
- `replay`, `true`, solo en el **modo de prueba** (`serve --replay`, `README.md` §8), con token o sin él: es el PC de
  pega que reproduce un guion y no mide nada (§3.4). El de verdad **no lo lleva**, y quien lee toma `false` cuando
  falta. Es lo único que los distingue: por el cable (`adb reverse`) la tableta llega al `127.0.0.1` del PC, y se
  empareja con el de pega a propósito, para probarse. Con él delante la tableta **graba con directo**, que es para lo
  que existe, pero **no le sube ninguna grabación, no le pide clips ni le borra nada** (§2.3, §2.4): lo que guarda no
  es de las sesiones del usuario. Entró como campo nuevo, con `protocol` en 1 (abajo).
- Un servicio que no contesta 200 con `service = "lectio-fuerza"` **no es el de Lectio** (Ollama, por ejemplo, está
  en el 11434). Con otro `protocol`, es **otra versión** del protocolo: la tableta no le habla. `version` es la del
  servicio y solo informa.
- Un `403 {"error": "forbidden"}` **sí** puede ser este servicio: es que la red de la tableta no está entre las que
  admite (§2.1). La tableta lo dice como lo que es, «el PC no admite la red de la tableta», y no como «esa dirección
  no es de tu red local», que es lo que decide ella sola sin abrir nada: este se arregla en el PC
  (`LECTIO_FUERZA_ALLOW`, `README.md` §5), y aquel, en la dirección que se escribió.
- `protocol` cambia cuando un cambio rompe a uno de los dos lados. Añadir un campo o un `type` no lo cambia: lo que
  no se conoce se ignora (§1.2, §3.2, §3.4). Así entraron los eventos del detector (G813) y `replay`, con `protocol`
  en 1.

### 2.3 La subida de la grabación entera

La tableta sube **su fichero `LFZ1` entero**, tal cual, cuando el directo no dejó en el PC una copia exacta (G803,
G804). El PC lo guarda en `upload.lfz` de la sesión. **Una petición a la vez por sesión** entre las de subida (`PUT`
y `complete`) y las de §2.4 que tocan la grabación (`clips` y el borrado): un cerrojo por sesión, y la segunda espera
a que acabe la primera.

**`GET /v1/sessions/{id}/upload`** → `200 {"received": N}`: lo que tiene, en bytes; **0** si nada. No espera a un
`PUT` en curso: mientras uno escribe, `N` solo puede crecer, y quien mande desde un `N` que se quedó corto recibe un
409 con el bueno.

**`PUT /v1/sessions/{id}/upload?offset=N`**, con los bytes en el cuerpo (`application/octet-stream`):
- Si `N` es lo que tiene el PC, añade el cuerpo al final y contesta `200 {"received": M}`, el tamaño nuevo.
- Si no, `409 {"received": R}`, lo que tiene, **sin escribir nada**. La tableta puede seguir desde `R`. El PC puede
  contestar antes de leer el cuerpo y cerrar la conexión: con un cuerpo grande, la tableta puede ver un corte en vez
  del 409, y entonces vuelve a preguntar con `GET`.
- El cuerpo se lee **en flujo** y se escribe según llega: no hay tope de tamaño en el PC (la tableta manda trozos de
  64 MiB 🟦). **Si la conexión se corta a medias, lo que llegó se queda** y cuenta: el siguiente `GET` lo dice y la
  subida sigue desde ahí, byte a byte. Por eso la tableta pregunta siempre antes de mandar.
- Si el cuerpo deja de llegar durante 30 s 🟦, el PC contesta `408 {"error": "body_timeout", "received": R}` y
  cierra: lo que llegó también se queda. Sin eso, una conexión medio muerta dejaría la sesión bloqueada para
  cualquier otra subida.
- Un `PUT` que va a escribir quita antes `upload.ok` (abajo): `upload.lfz` deja de ser la grabación entera que dijo
  el último `complete`. Uno que contesta 409 no escribe nada y no lo toca.
- `400 {"error": "bad_offset"}` si `offset` falta o no es un entero decimal ≥ 0; `500 {"error": "storage", …}` si
  el PC no pudo escribir (lo escrito hasta ese momento se queda).

**`POST /v1/sessions/{id}/upload/complete`**, con `{"bytes": N, "sha256": "…"}`:
- El PC compara `N` con el tamaño de `upload.lfz` y `sha256` con el SHA-256 de ese fichero, que calcula leyéndolo
  entero (con gigas, segundos: la tableta espera hasta 300 s 🟦). `sha256` se acepta en mayúscula o minúscula.
- Antes de compararlo, el PC lleva `upload.lfz` **al disco** (`fsync`): lo que certifica un `200` tiene que estar en
  el disco y no solo en la caché del sistema, como en el ack final del directo (§3.3).
- Si los dos cuadran: `200 {"ok": true}`, y el PC lo apunta en **`upload.ok`** de la sesión —`{"bytes":N,"sha256":"…"}`,
  en el disco antes de contestar y después de `upload.lfz`—: desde ahí, los clips salen de `upload.lfz` (§2.4).
  Repetirlo da lo mismo, así que un `complete` cuya respuesta se perdió se puede volver a mandar.
- Si alguno no cuadra: el PC quita `upload.ok`, **trunca `upload.lfz` a 0 bytes** y contesta `422 {"error":
  "mismatch", "received": 0}`. La siguiente subida empieza de cero (G804).
- `400 {"error": "bad_request"}` si el cuerpo no es un objeto JSON con `bytes` entero ≥ 0 y `sha256` de 64 dígitos
  hexadecimales.

### 2.4 Los clips y el borrado de la grabación (capa E, G822)

El PC corta **un clip por serie** de su propia copia de la grabación y lo guarda; la tableta guarda su nombre y su
SHA-256, y se lo pide para verlo. Los clips viven en `<datos>/clips/<id>/`, fuera de `sessions/` (`README.md` §7), y
**no se borran nunca** desde la tableta: lo que se borra, cuando ella lo pide, es la grabación entera. Las tres rutas
llevan el token como todas, y `protocol` sigue en 1: son rutas nuevas, y un PC de antes contesta a ellas un 404 sin
el cuerpo de `no_recording`.

**`POST /v1/sessions/{id}/clips`**, con

```json
{"clips": [{"setId": "5d0c7a2e-1b3f-4c6d-8e9f-0a1b2c3d4e01", "orderIndex": 0, "startMicros": 4000000,
            "endMicros": 17600000}]}
```

- `setId`: el id de la serie en la tableta, un texto con algo; vuelve tal cual. `orderIndex`: su puesto en la sesión,
  un entero de 0 a 2.147.483.647, que da el número del nombre. `startMicros` ≤ `endMicros`: el inicio y el fin de la
  serie en micros del vídeo (los `ptsMicros` de §1.3), enteros de 64 bits. Dos con el mismo `orderIndex` no valen:
  serían el mismo clip. Los campos que no conoce, los ignora. Si no es eso: `400 {"error": "bad_request"}`.
- Contesta `200 {"clips": [...]}`, **uno por cada pedido y en su orden**:
  - `{"setId": "…", "name": "20261016_200000-serie-01.mp4", "bytes": B, "sha256": "…"}`: el clip está en el PC, con su
    tamaño y su SHA-256;
  - `{"setId": "…", "missing": true}`: no se pudo cortar **entero** de ninguna copia —cae en un hueco, o no hay nada—.
    La grabación de la tableta es entonces la única de la que podría salir.
- **Qué corta**: `[startMicros − 3 s 🟦, endMicros + 3 s 🟦]`, acotado a la grabación, desde el **fotograma clave** de
  ese instante o el anterior hasta el último fotograma que no pasa del final. La grabación empieza en 0 (§1.3) y acaba
  en su último fotograma: el de `upload.lfz`, o, si el clip sale del directo, el `recordedDurationMicros` del `stop`
  (§3.2). Sin un `stop` recibido el PC no sabe dónde acaba, y **no acota el final**: un clip que llegaría hasta el
  borde de lo que recibió sale `missing`.
- **De qué copia**: de `upload.lfz` si su `complete` cuadró (`upload.ok`, §2.3), que es el fichero de la tableta byte
  a byte. Si no, de los `live-<k>.lfz`: cada clip, del primero que cubra su intervalo **entero**, sin juntar dos
  conexiones. En un `live-<k>.lfz`, un registro de configuración después de algún fotograma es un hueco —así sigue la
  tableta tras un `gap`, §3.2— o un cambio del códec, que no se distinguen: un clip que lo cruce no sale de ese
  fichero. El final de `upload.lfz` es el de la grabación si el lector llega a él. Si se para antes en un registro
  malo (§1.4) con algún clip a medio cortar, el PC vuelve a calcular el SHA-256 de `upload.lfz` y lo compara con el
  de `upload.ok`: si cuadra, esa cola rota es la del propio fichero de la tableta, que se sube tal cual, la grabación
  acaba ahí y el clip está entero; si no, el fichero cambió después de su `complete`, y lo que se estaba cortando sale
  `missing`, como en un `live-<k>.lfz`. Ese cálculo lee el fichero entero otra vez, y **solo se hace en ese caso**.
  Ante la duda, `missing`. Fuera de ahí, cada fichero se lee una sola vez por petición.
- **Cómo es**: un **MP4** con el H.264 **copiado, sin recodificar**, y sus instantes los de la grabación, desde 0 en el
  fotograma clave del que empieza. **La rotación** de la cabecera (`rotationDegrees`, §1.2) va en la matriz del
  `tkhd`, para que cualquier reproductor lo enseñe de pie: la que escribe `MediaMuxer.setOrientationHint` de Android
  para esa rotación, con la traslación que deja la imagen girada en su sitio. Sin espejo: `mirrored` no se aplica.
- **El nombre**: `<AAAAMMDD>_<HHMMSS>-serie-<NN>.mp4`, con la fecha y la hora **locales del PC** del `startedAt` de la
  cabecera (si no se lee como fecha, las del primer fichero de la grabación en el PC) y `NN = orderIndex + 1`, con dos
  cifras como poco.
- **Idempotente y atómico**: si ya hay un clip de esa serie —un `…-serie-<NN>.mp4` con su `NN` en `clips/<id>/`, sea
  cual sea su fecha—, no se vuelve a cortar y se contesta con su nombre, su tamaño y su SHA-256. Lo ya cortado se da
  **antes** de buscar de dónde cortar, así que no necesita grabación: los clips de una sesión se pueden volver a pedir
  después de borrarla (una tableta que restaura una copia de antes de guardar sus nombres). Un clip aparece **entero
  o no aparece**: se escribe en `<nombre>.part`, se lleva al disco y se renombra, y el nombre también se lleva al
  disco antes de contestar, porque la tableta lo guarda y ya no lo vuelve a pedir.
- Puede tardar —lee la grabación entera, y en el caso de la cola rota dos veces— y la tableta espera hasta 300 s 🟦.
  Mientras corta, las otras peticiones de esa sesión de §2.3 y §2.4 esperan; el directo y las demás sesiones, no.
- Errores: `404 {"error": "no_recording"}` si **queda alguno por cortar** y la sesión no tiene ninguna grabación de la
  que cortarlo —ni `upload.lfz` que cuadrara ni ningún `live-<k>.lfz`—, **con ese cuerpo exacto**: un 404 sin él no es
  eso. Con todos los pedidos ya cortados es un `200`, aunque la grabación ya no esté. `500 {"error":
  "clips_unavailable", "message": "…"}` si el PC no tiene PyAV: el resto del servicio funciona. `500 {"error":
  "storage", "message": "…"}` si no pudo leer o escribir su disco: los clips que acabó se quedan, y del que fallaba no
  queda nada.

**`GET /v1/sessions/{id}/clips/{name}`** → `200` con el MP4 (`video/mp4`), en flujo y con su `Content-Length`, o
`404 {"error": "not_found"}` si no está. `{name}` tiene que ser el nombre de un clip,
`[0-9]{8}_[0-9]{6}-serie-[0-9]{2,}\.mp4`, y quedar dentro de `clips/<id>/`; si no, `400 {"error": "bad_request"}`.
No espera al cerrojo de la sesión: un clip está entero o no está.

**`DELETE /v1/sessions/{id}/recording`** → borra la grabación de la sesión y su análisis —`analysis.ok` y
`analysis.jsonl` (§2.5), que sin la grabación no son de nada; `upload.ok`, que va antes que `upload.lfz`; y los
`live-<k>.lfz`— y deja los clips y `log.jsonl`: `200 {"deleted": n}`, los ficheros que borró (0 si no había nada).
Antes, para la pasada del fichero de esa sesión si estaba en curso. La tableta lo pide cuando el registro de la sesión
es definitivo y ya tiene **todos** sus clips: hasta entonces, la grabación es la única copia de los que faltan. Si un
fichero no se puede borrar, `500 {"error": "storage", …}`: lo borrado, borrado está, y repetirlo sigue con lo que
quede.

### 2.5 La pasada del fichero: `GET /v1/sessions/{id}/analysis` (capa C1)

Tras un `complete` que cuadra (§2.3), el PC **analiza `upload.lfz` entero** con el mismo detector que el directo (§3.4)
y los mismos fotogramas, **en segundo plano** y de una sesión en una (la gráfica es una, y mientras haya un directo
analizando, espera). La tableta pregunta cómo va y, cuando está, **lo pone en lugar de lo que vio en vivo** (G815). El
modo de prueba no la hace: nunca recibe subidas (§2.2).

- El resultado queda en la carpeta de la sesión: `analysis.jsonl`, los eventos de §3.4 uno por línea —el `analyzer` el
  primero y el `progress` final el último—, y `analysis.ok`, que está entero y es de la subida con tal SHA-256. Se
  escriben como los clips (`.part`, `fsync`, `os.replace`), `analysis.ok` el último. **Un análisis es de la subida
  cuyo SHA-256 lleva**: otra subida encima lo deja sin valor, y el primer `PUT` que la empieza lo borra (§2.3).
- Al arrancar, el PC retoma las sesiones que tienen `upload.ok` y no un `analysis.ok` de esa subida; y detrás de
  ellas, **las que tienen uno de otro analizador** —otra versión del detector, u otras cifras—, que se vuelven a
  analizar (22-10-2026; antes, G863). Hasta que le toca, el `GET` de una de esas sirve el análisis que había, que la
  tableta ya aplicó; al empezar el suyo se quita su `analysis.ok`, así que mientras tanto dice `running`, y al acabar
  la tableta ve otro analizador y vuelve a pasar la sesión. Así las grabaciones que la tableta conserva —ninguna
  sesión de un detector sin calibrar es definitiva— se analizan otra vez con cada detector mejor.
- Los `progress` de la pasada son como los del directo, pero «uno por segundo como mucho» es por **segundo de vídeo**:
  así un mismo fichero da siempre los mismos eventos. Las `rep`, en el mismo orden y con los mismos valores que habría
  mandado el directo de una sola conexión sin huecos (criterio 2 de la fase).

`GET /v1/sessions/{id}/analysis`, con el token como todas, contesta **siempre 200 salvo sin grabación**:

| Estado | Cuerpo | Cuándo |
|---|---|---|
| 200 | `{"state": "unavailable"}` | este PC no analiza —sin modelos, sin gráfica, o el modo de prueba—; se contesta antes de mirar nada más |
| 404 | `{"error": "no_recording"}` | no hay una subida que cuadrara (`upload.ok`): nunca la hubo, se borró, o otra está a medias |
| 200 | `{"state": "queued"}` | está en la cola |
| 200 | `{"state": "running", "analyzedUpToMicros": N}` | se está analizando; `N` es lo que lleva prometido (el último `progress` de la pasada), 0 al empezar |
| 200 | `{"state": "done", "analyzer": {"id": …, "thresholdsHash": …}, "events": [ … ]}` | terminada: el analizador, y los eventos de §3.4 **en orden y sin el `analyzer`**, que va arriba; el último, el `progress` final con el último fotograma de la grabación (sin ningún fotograma, no hay `progress` final) |
| 200 | `{"state": "failed", "reason": "…"}` | la pasada no pudo: la cabecera no vale, el códec no es H.264 o no se decodifica ningún fotograma. Se apunta y no se reintenta. Un fallo del detector (la gráfica) también sale así, pero no se apunta: se reintenta al reiniciar el servicio |

`reason` es un texto en español para el registro, como el `message` de los errores: la tableta no lo interpreta. Un
evento de `events` se lee con las mismas reglas que en el directo (§3.4): uno malformado no se usa y la sesión no
puede ser definitiva. Las `rep` del detector llevan de la técnica lo que miden (§3.4) y `null` en lo demás. Desde la capa C2a
puede haber `load` de la lectura por el grosor (§3.4), con los mismos valores que en el directo de una conexión sin
huecos; una subida que analizó un detector anterior se sirve como quedó hasta que el de ahora la vuelve a analizar,
cosa que hace al arrancar (arriba).

---

## 3. El directo: `GET /v1/sessions/{id}/live` (WebSocket)

### 3.1 Abrir

Un WebSocket normal (RFC 6455) con `Authorization: Bearer <token>` en la petición de apertura. Si la red, el token o
el id fallan, el PC contesta con su error de §2.1 **y no abre**. **Sin compresión**: el PC no acepta
`permessage-deflate` (el H.264 no se comprime y solo gastaría CPU en los dos lados).

### 3.2 De la tableta al PC

1. **Primero, en binario, la cabecera `LFZ1` entera** (§1.1), byte a byte: un mensaje con exactamente `8 + n` bytes,
   ni más ni menos.
2. **Después, un mensaje binario por registro** (§1.3), en orden: cada uno con exactamente `18 + length` bytes.
3. **Mensajes de texto**, en cualquier momento, un objeto JSON con su `type`:
   - `{"type": "gap", "afterPtsMicros": P}` cuando la tableta tira registros porque el enlace no da abasto (G808):
     `P` es el `ptsMicros` del último registro que mandó antes del hueco; lo que falta va de después de `P` hasta el
     siguiente fotograma clave, que llega precedido de un registro de configuración.
   - `{"type": "stop", "recordedDurationMicros": N, "records": R, "bytes": B}` al parar: la duración grabada (`null` si
     no se escribió ningún fotograma) y los recuentos del **fichero de la tableta** (`RecordingOutcome`). Tras él, la
     tableta lee hasta el ack final: con un PC que analiza, antes llegan los últimos eventos y el `progress` final
     (§3.3, §3.4). El PC espera a su análisis como mucho 5 s 🟦 antes del ack final, que la tableta espera 10 s.
   - Cualquier otro `type` **se ignora**, y también un texto que no sea un objeto JSON con `type`.

### 3.3 Lo que hace el PC con cada mensaje

- **El primer mensaje binario** tiene que ser una cabecera válida (§1.4, paso 1), sin bytes de más, y su `sessionId`
  tiene que ser el `{id}` de la ruta. Si no, error `bad_header` (§3.4) y cierre. Si lo es, el PC abre un fichero
  nuevo `live-<k>.lfz` en la carpeta de la sesión —`k` = 1, 2… por cada conexión de esa sesión que llega a mandar una
  cabecera válida— y escribe la cabecera tal cual.
- **Cada mensaje binario siguiente** tiene que ser **un** registro válido (§1.4, paso 2) que ocupe el mensaje entero.
  Si lo es, lo escribe tal cual al final del fichero. Si no, error `bad_record` y cierre: ese registro **no** se
  escribe, y el fichero queda como un `LFZ1` válido con todo lo anterior.
- **El PC escribe exactamente los bytes que recibe**, sin añadir nada. Por eso, con **una sola conexión y ningún
  hueco**, `live-1.lfz` es el fichero de la tableta byte a byte y el `sha256` del ack final es el del fichero de la
  tableta: es lo que mira la tableta para decidir que no hace falta subir (G803).
- `gap`: lo apunta en el registro de la sesión. No contesta. Un PC que analiza no manda nunca nada de lo que caiga en
  el hueco (§3.4).
- `stop`: lleva el fichero al disco (`fsync`: con el ack final la tableta puede no subir su grabación, G803) y lo
  cierra; si la conexión analiza —mandó su `analyzer` (§3.4)—, manda lo que tenga a medio analizar y el **`progress`
  final**, con el `ptsMicros` del último fotograma que recibió en la sesión, aunque no suba (sin ningún fotograma en
  la sesión no hay instante que prometer ni `progress` final; si el análisis se quedó atrás, el `progress` final dice
  hasta dónde llegó, §3.4); después, el **ack final** (§3.4), y cierra el
  WebSocket con **1000**. Lo que llegue después no se lee. Si `stop` llega antes de la cabecera, ni
  `analyzer` ni `progress`: el ack final dice 0 registros, 0 bytes y el SHA-256 de cero bytes, y no hay fichero.

### 3.4 Del PC a la tableta

Mensajes de **texto**, un objeto JSON cada uno.

**`ack`**, como mucho uno por segundo 🟦: tras escribir un registro, si ha pasado al menos un segundo desde el
anterior (o desde la cabecera).

```json
{"type": "ack", "records": 3, "bytes": 456, "lastPtsMicros": 33333}
```

- `records`: los registros escritos **por esta conexión** (configuración y fotogramas), sin la cabecera.
- `bytes`: todo lo escrito por esta conexión, **cabecera incluida**: el tamaño de su `live-<k>.lfz`.
- `lastPtsMicros`: el `ptsMicros` del último **fotograma** (`kind = 2`) escrito por esta conexión; `null` si
  todavía ninguno.
- Sin nada nuevo escrito no hay ack: lo que dice si la conexión vive son los ping del WebSocket (§3.5).
- Un ack periódico **no** trae `sha256` ni `final`: quien lo lee toma `final = false` y `sha256 = null` cuando faltan.

**El ack final**, tras `stop`: los mismos tres campos y además

```json
{"type": "ack", "records": 4, "bytes": 495, "lastPtsMicros": 66667,
 "sha256": "539c70ebc6048b30d05b3bdc0990dbe7bef52280649c3ce5279c1975496b88a9", "final": true}
```

con el SHA-256 de su `live-<k>.lfz` entero, cabecera incluida. Llega en cuanto se procesa `stop`: el PC lleva el
SHA-256 en curso y no relee el fichero.

**`error`**, y a continuación el PC cierra el WebSocket:

```json
{"type": "error", "code": "bad_record", "message": "registro 3: el CRC32 no cuadra con el payload"}
```

| `code` | Cuándo | Cierre |
|---|---|---|
| `bad_header` | el primer mensaje binario no es una cabecera válida de esta sesión | 1008 |
| `bad_record` | un mensaje binario no es un registro válido | 1008 |
| `storage` | el PC no pudo crear o escribir su fichero (disco lleno, permisos) | 1011 |
| `replaced` | llegó otra conexión de la misma sesión y sustituye a esta | 1001 |

La razón del cierre (`reason`) es el mismo `code`. Lo que cuenta es el mensaje de error; el código de cierre solo
informa. Tras `storage` la tableta **no reconecta** (contrato §3.1): sigue grabando sola y sube después. Tras los
demás, una conexión que se cae es una conexión que se cae (§3.5); un `bad_header` o un `bad_record` que se repiten
son un defecto de quien escribe, y el registro del PC dice cuál. **Un `type` desconocido se ignora** en la tableta
igual que en el PC: así han entrado los eventos del detector, que vienen a continuación.

**Los eventos del detector** (G813). Un PC que analiza el vídeo —el detector de la capa C1, si tiene los modelos y la
gráfica, y el modo de prueba (`README.md` §8)— manda además estos cuatro mensajes. Un PC que no analiza no manda
ninguno, y la tableta se porta como sin ellos. Ninguno es una conclusión sobre la sesión: el PC dice lo que vio, y la
serie, el ejercicio de cada serie y la carga los decide la tableta (G780). El detector manda `analyzer`, `rep`,
`progress` y, desde la capa C2a, `load` de la lectura por el grosor; sus `rep` llevan de la técnica **lo que el plano
frontal deja medir** (desde la C2, segunda entrega, 22-10-2026: el recorrido y la velocidad de la subida con la escala
del disco de 20 kg en los soportes, y si llegó arriba —y abajo, en las dominadas—) y `null` en lo demás: la mide, no
la juzga (doc. 04 §9.11).

**`analyzer`**, **el primero** de cada conexión que analiza, en cuanto el PC acepta su cabecera: antes de cualquier
`rep`, `load` o `progress`.

```json
{"type": "analyzer", "id": "fuerza-0.2+pose-x", "thresholdsHash": "h-umbrales-1"}
```

- `id`: qué detector y en qué versión; `thresholdsHash`: con qué umbrales. Los dos, texto no vacío. El del detector
  es `uncalibrated/fuerza-<versión del servicio>+rtmpose-<modelo>+discos-grosor1`
  (`uncalibrated/fuerza-0.2.0+rtmpose-m-body7-256x192-e48f03d0+discos-grosor1`; el último tramo, desde la capa C2a, dice
  con qué lee los discos), en el directo y en la pasada del fichero (§2.5), y su `thresholdsHash`, el SHA-256 de sus
  cifras —las del detector y las del lector de los discos— y de los SHA-256 de sus modelos (`fuerza/config.py`):
  cambiar una cifra o un modelo lo cambia.
- Un `id` que empieza por **`replay/`** es el del modo de prueba: `replay/` y los 12 primeros dígitos del SHA-256 del
  guion, con `thresholdsHash` `"replay"`. Lo que manda es un guion y no una medida, y **la tableta no hace definitiva
  nunca** una sesión analizada por él.
- Un `id` que empieza por **`uncalibrated/`** es el de un detector cuyas cifras todavía no se han calibrado sobre
  sesiones reales: **la tableta no hace definitiva ninguna sesión que analice**, igual que con `replay/`. Así no se
  borra ninguna grabación (§2.4) antes de calibrar, y la capa C2 las puede volver a analizar. Es el de la C1; la C2 lo
  quita al calibrar.

**`rep`**, una repetición, con los campos de `RepObservation` del motor (`:engine:strength`) y sus mismos nombres.
**Se manda cuando el PC ha visto su `endMicros`**, y **las `rep` de una sesión salen en orden de `startMicros` no
decreciente**, también de una conexión a la siguiente: una persona no hace dos reps a la vez.

```json
{"type": "rep", "startMicros": 12000000, "turnMicros": 13900000, "endMicros": 15100000, "exercise": "SQUAT",
 "exerciseConfidence": 0.97, "confidence": 0.95, "bottomReached": null, "topReached": true,
 "meanConcentricVelocityCmPerS": 41.5, "rangeOfMotionCm": null}
```

| Campo | Tipo | Qué es |
|---|---|---|
| `startMicros`, `turnMicros`, `endMicros` | entero | el inicio, el giro (abajo en banca y sentadilla, arriba en dominadas) y el fin, en micros del vídeo (los `ptsMicros` de §1.3); `start ≤ turn ≤ end` |
| `exercise` | texto o `null` | `"BENCH_PRESS"`, `"SQUAT"` o `"PULL_UP"`; `null` si la postura no encaja en ninguno |
| `exerciseConfidence` | número de 0 a 1 | la confianza en `exercise`; va también con `null`, aunque entonces no la lea nadie |
| `confidence` | número de 0 a 1 | la confianza en que fue una rep |
| `bottomReached` | booleano o `null` | llegó abajo. **Solo en las dominadas**: los brazos extendidos al final de la rep. En banca y sentadilla, `null`: la barra al pecho y la cadera bajo la rodilla no se ven de frente |
| `topReached` | booleano o `null` | llegó arriba: en la sentadilla, la cadera de vuelta a su nivel de salida al final de la rep; en la banca, los brazos extendidos al final; en las dominadas, la nariz por encima de la línea de las muñecas en el giro. `null`, sin medir: falta el punto que hace falta, o el ejercicio de la rep no es el de su señal |
| `meanConcentricVelocityCmPerS` | número o `null` | la velocidad media de la subida —del giro al fin; en las dominadas, del inicio al giro—, en cm/s con un decimal, con la escala del disco de 20 kg en la barra quieta en los soportes: su diámetro de la cabecera sobre la altura en píxeles de sus pilas. `null` sin ese disco con su diámetro, sin una barra vista en los soportes o sin subida medida |
| `rangeOfMotionCm` | número o `null` | el recorrido —lo que la señal se aleja del inicio al giro: la cadera en la sentadilla, las muñecas en la banca, los hombros en las dominadas—, en cm con un decimal y con la misma escala; `null` sin ella |

**`load`**, una lectura de los discos (`LoadReading`), con la barra quieta en los soportes antes de una serie. La de
antes, por el color (la de los guiones de la capa D):

```json
{"type": "load", "atMicros": 11000000, "leftKg": [20.0, 10.0], "rightKg": [20.0, 10.0], "confidence": 0.93,
 "referenceCardVisible": true}
```

Y la de la capa C2a, por el grosor, con tres campos más:

```json
{"type": "load", "atMicros": 40000000, "leftKg": [20.0], "rightKg": [20.0], "confidence": 0.55,
 "referenceCardVisible": false, "method": "thickness_v1",
 "alternatives": [{"leftKg": [10.0, 5.0], "rightKg": [10.0, 5.0], "probability": 0.41},
                  {"leftKg": [20.0, 5.0], "rightKg": [20.0, 5.0], "probability": 0.02}],
 "previous": {"atMicros": 22000000, "sameConfidence": 0.4}}
```

| Campo | Tipo | Qué es |
|---|---|---|
| `atMicros` | entero | el fotograma leído, en micros del vídeo |
| `leftKg`, `rightKg` | lista de números positivos, o `null` | los discos de cada lado, de dentro afuera, en kg; vacía, ese lado no lleva discos (se **ve** la manga sin discos); `null`, no se pudo leer |
| `confidence` | número de 0 a 1 | la confianza en la lectura entera |
| `referenceCardVisible` | booleano, **obligatorio** | si la tarjeta de referencia estaba en el encuadre. Con `method` presente va siempre `false` y la tableta no lo mira: una tableta de antes ve `false`, duda y lo pregunta todo, que es el fallo seguro |
| `method` | texto no vacío, o `null`/ausente | `"thickness_v1"` 🟦 en la lectura por el grosor. Ausente o `null`: la lectura por color de antes |
| `alternatives` | lista de 0 a 3 objetos, o `null`/ausente (= lista vacía) | otras cargas **simétricas** que el PC ve posibles, de más a menos probable. Cada objeto, con las claves en este orden: `leftKg` (lista de números positivos, no `null`), `rightKg` (ídem), `probability` (número de 0 a 1) |
| `previous` | objeto o `null`/ausente | `{"atMicros": i64, "sameConfidence": número de 0 a 1}`: la confianza del PC en que **los dos lados llevan los mismos discos que en su `load` anterior de esta sesión**, cuyo `atMicros` da. `null`: no comparó (la primera lectura de la tubería, la primera tras un hueco o una conexión nueva) |

Quien escribe pone las claves en este orden: `type, atMicros, leftKg, rightKg, confidence, referenceCardVisible, method,
alternatives, previous`, y el PC las nueve siempre en una lectura por el grosor. **Estos tres** son la excepción a «un
campo que falta es malformado» (abajo): ausentes valen `null` (o la lista vacía), como la barra y los discos de §1.2. La
lista entera de lo que hace malformado un `load` por ellos —**una sola**, la misma en `replay.py` y en la tableta, que la
reparte entre `PcEvents.kt` (los tipos, 1–3) y los `init` de `LoadReading`, `LoadAlternative` y `PreviousReading` (los
valores, 4–12), sin ninguna regla de más ni de menos en ningún sitio—:

1. `method` está y no es texto (ni `null`);
2. `alternatives` está y no es una lista (ni `null`); o un elemento no es un objeto; o le falta `leftKg`, `rightKg` o
   `probability`; o `leftKg`/`rightKg` no es una lista de números; o `probability` no es un número;
3. `previous` está y no es un objeto (ni `null`); o le falta `atMicros` o `sameConfidence`; o `atMicros` no es un
   entero; o `sameConfidence` no es un número;
4. `method` es el texto vacío;
5. hay más de 3 alternativas;
6. un disco de una alternativa no es finito y > 0, o una `probability` está fuera de 0..1;
7. las `probability` crecen en algún paso (tienen que ir de más a menos);
8. los dos lados de una alternativa no suman lo mismo (en gramos, `round(kg·1000)`);
9. dos alternativas suman lo mismo por lado;
10. la lectura tiene **un solo lado** (el otro `null`), o los dos con **la misma suma**, y una alternativa tiene esa
    suma por lado (con los dos lados leídos y de suma distinta —una asimetría— no se mira: (25, 30) leída y (25, 25) o
    (30, 30) como alternativas es lo que el PC tiene que poder decir);
11. `confidence` más la suma de las `probability` pasa de 1,001;
12. `previous.sameConfidence` está fuera de 0..1, o `previous.atMicros ≥ atMicros`.

Y lo que significan:

- **El PC garantiza** que, dentro de una tubería, los `atMicros` de sus `load` son **estrictamente crecientes** y que
  `previous.atMicros` es el de un `load` que ya mandó.
- `confidence` es la probabilidad del **par de sumas por lado** de la lectura (la carga), no de la composición de un
  lado; las listas son la composición más probable **dentro** de ese par. `confidence`, las `probability` y
  `sameConfidence` son sucesos del mismo posterior y suman como mucho 1.
- **«Izquierdo» y «derecho»** son los lados de la imagen **de pie y sin espejo** (la de `frames.py`: girada
  `rotationDegrees` y, si `mirrored`, sin el espejo).
- `confidence`, `probability` y `sameConfidence` se **truncan hacia abajo** a 4 decimales (`floor(x·10⁴)/10⁴`), nunca se
  redondean: redondear podría subir un 0,94996 a 0,95 y hacer «segura» una lectura que el PC no dio por tal. Los kg, los
  del inventario de la cabecera.
- `previous` es lo que el PC vio («la pila no cambió»), no una decisión: arrastrar una carga a la serie siguiente lo
  decide la tableta (G780).

**Cuándo manda un `load` el PC** (capa C2a): solo en una posición de la barra en los soportes que ha visto **sostenida
sin manos** o **sacada hacia arriba**, (E1) al completar un periodo quieto de la pila; (E2) como mucho cada 2 s 🟦
mientras siga quieta, si cambian las listas, la confianza o el orden de las alternativas; (E3) **uno final al levantar
la barra** si desde el último hubo un toque sin su lectura, si ese periodo quieto todavía no dio ninguno o si el último
`load` es de otra barra, con `atMicros` en el último fotograma con la barra en su sitio (o en el de ahora, si la pila
estuvo tapada sin retener la promesa); y **uno al tocarla**: en cuanto ve que alguien toca la pila (las muñecas en
ella, o una caja encima más de un segundo), en ese fotograma, sin lados (`null` y `null`, confianza 0) y con su
`previous` (0,40), que dice que lo que venga después ya no son los discos de antes.

Con dos barras a la vista (la de la banca y la del rack), **E1 y E2 solo de la que está en uso**: la última que se
confirmó, que se agarró o cuya barra se fue; y la lectura del toque, tampoco de otra. Un `load` no dice de qué barra es,
y la tableta mide una serie con la última lectura de antes (`LoadForSet`): la barra quieta sin usar no puede seguir
mandando las suyas. Lo que no mandó lo manda al agarrarla, o al levantarla con su E3.

Ninguno con `atMicros` por debajo del último `progress`: la promesa de la tubería es el mínimo de la de las reps y la
del lector, y la del lector, con algo pendiente, es el último fotograma con la barra en su sitio, no el último recibido.
Una pila **tapada** (alguien delante, o cambiando sus discos) no la retiene salvo con un toque suyo todavía sin su
lectura: la tableta cierra una serie con un `progress`, y retenerlo lo que dura un cambio de discos retrasaría el
descanso y las preguntas.

**`progress`**, **una promesa**:

```json
{"type": "progress", "analyzedUpToMicros": 16000000}
```

- Después de él, el PC no manda **en esa sesión** —tampoco por una conexión posterior— ninguna `rep` con
  `startMicros < X` ni ninguna `load` con `atMicros < X`. Con eso la tableta puede cerrar una serie sin esperar a la
  rep siguiente.
- No decreciente, y como mucho uno por segundo, salvo el final del `stop`.
- Tras un hueco —un `gap` o una reconexión— el PC solo ve lo que viene después, así que cumplirla entre conexiones no
  le cuesta nada.
- **Al `stop`**, antes del ack final, el PC manda lo que tenga a medio analizar y un `progress` final con el
  `ptsMicros` del último fotograma que recibió (§3.3): así la tableta sabe que no falta nada. Lo que el vídeo no llegó
  a cubrir no se manda nunca.
- **Si el análisis se quedó atrás** —el detector no llegó a todo lo que recibía, o no acabó a tiempo para el ack
  final—, el `progress` final dice **hasta dónde llegó**, no el último fotograma: la promesa sigue siendo cierta, y la
  tableta no da la sesión por completa con lo del directo. Lo hará la pasada del fichero (§2.5). El fichero del PC no
  se resiente: se escribe antes que nada y en otro hilo que el análisis.

**Los tipos.** Los instantes —`startMicros`, `turnMicros`, `endMicros`, `atMicros` y `analyzedUpToMicros`— son
enteros como los de §1.2, pero de 64 bits (un `Long`); un número es un número JSON finito; un booleano no es un
número. **Un mensaje de un `type` conocido con un campo que falta, de otro tipo o fuera de rango** —lo que rechazaría
el constructor del tipo del motor— es **malformado**: la tableta no lo usa, lo apunta en su registro local de fallos,
y la sesión **no puede ser definitiva**. Los campos que no conoce, los ignora.

### 3.5 Cortes, reconexión y límites

- **Un corte sin `stop`** (Wi-Fi, la tableta que muere): el PC cierra el fichero, que es un `LFZ1` válido hasta el
  último registro que llegó entero, y lo apunta. No hay ack final.
- **Si nada llega en 20 s** 🟦, el PC manda un ping, y si no le contestan en 10 s 🟦, da la conexión por muerta y
  la cierra. OkHttp contesta los ping solo; el ping de la tableta (cada 10 s 🟦) lo contesta el PC solo.
- **Reconectar**: la tableta abre **otra** conexión de la misma sesión, vuelve a mandar la cabecera y sigue desde el
  siguiente **fotograma clave**, precedido del registro de configuración. Para el PC es una conexión nueva con su
  fichero nuevo (`live-2.lfz`…), y la anterior, si seguía abierta, se cierra con `replaced`. El PC **no junta** los
  ficheros de una sesión. Tras un `storage`, la tableta no reconecta.
- **Tamaño**: un mensaje de más de **9 MiB** (9.437.184 bytes) lo corta el PC con el cierre 1009. El registro más
  grande cabe (8 MiB + 18 bytes), y la cabecera más grande también.

---

## 4. Lo que no está en la v1

El detector **está, sin calibrar** (capas C1 y C2a): cuenta reps, reconoce el ejercicio y lee la carga **por el grosor
de los discos**, con el diámetro común de los discos como regla (los `load`), en el directo (§3.4) y en la pasada del
fichero (§2.5). Falta, para la capa C2 y sobre las primeras sesiones reales: **calibrar todas sus cifras** —también la
precisión absoluta del ancho de las pilas—, la escala en cm (la velocidad y el recorrido), la profundidad, la barbilla y
los brazos extendidos. Los clips y el borrado de la
grabación entraron con la capa E (§2.4, G822). Siguen fuera: listar sesiones o clips, borrar un clip, retomar una
subida a medias de otra forma que con `offset`, y cualquier cosa fuera de la red local. Ningún mensaje del PC lleva
conclusiones sobre la sesión: dice lo que recibió y lo que detectó, y lo demás lo decide la tableta (G780).

---

## 5. Los ejemplos (`protocol/examples/`)

Sintéticos: los payloads son bytes inventados con la forma de un H.264 en Annex B, **nunca vídeo de verdad**. Se rehacen
con `pc/fuerza/.venv/Scripts/python pc/fuerza/protocol/examples/generar.py`, y `tests/test_examples.py` falla si lo
que hay en git no es lo que sale de ahí.

### 5.1 `sample.lfz` (495 bytes)

La cabecera, con este JSON **exacto** (320 bytes, compacto, en este orden de claves, UTF-8). Desde la capa C1 lleva la
barra y un par de discos de 20 kg, de 450 × 50 mm y con su color, que son los del ejemplo del contrato de la C1:

```
{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,"heightPx":1080,"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT","startedAt":"2026-10-16T18:00:00Z","barWeightKg":20.0,"discs":[{"weightKg":20.0,"count":2,"colorArgb":-13939045,"diameterMm":450,"thicknessMm":50}]}
```

y cuatro registros:

| # | Desde | `kind` | `flags` | `ptsMicros` | `length` | `crc32` | Payload |
|---:|---:|---:|---:|---:|---:|---|---|
| — | 0 | | | | | | cabecera: `4C 46 5A 31 00 00 01 40` y el JSON (328 bytes en total) |
| 1 | 328 | 1 | 0 | 0 | 16 | `2E8D83B1` | `00 00 00 01 67 42 C0 1F 00 00 00 01 68 CE 3C 80` |
| 2 | 362 | 2 | 1 | 0 | 37 | `F1018B77` | `00 00 00 01 65` y 32 bytes `11` |
| 3 | 417 | 2 | 0 | 33333 | 21 | `A7232386` | `00 00 00 01 41` y 16 bytes `22` |
| 4 | 456 | 2 | 0 | 66667 | 21 | `23515F8B` | `00 00 00 01 41` y 16 bytes `33` |

SHA-256: `539c70ebc6048b30d05b3bdc0990dbe7bef52280649c3ce5279c1975496b88a9`.

### 5.2 `truncated.lfz` (488 bytes)

`sample.lfz` sin sus 7 últimos bytes: el registro 4 queda cortado. Se leen la cabecera y **3 registros**, y
`tailBytesIgnored` es **32** (los 39 bytes del registro 4 menos los 7 que faltan). SHA-256:
`c7bbd1407cb8320f0374453df09698f1bcf6a1da32f9c87f39edec8c81d07810`.

### 5.3 Los mensajes

Todos con los números de `sample.lfz`: es lo que se cruzarían la tableta y el PC al mandarlo por el directo.

| Fichero | Qué es |
|---|---|
| `hello.json` | `GET /v1/hello` con el token bueno |
| `hello-unauthorized.json` | `GET /v1/hello` sin token o con otro |
| `hello-replay.json` | `GET /v1/hello` del modo de prueba con su token: `hello.json` con `"replay": true` al final (§2.2) |
| `ack.json` | el ack periódico tras los tres primeros registros |
| `ack-final.json` | el ack final tras los cuatro y `stop`: su `sha256` es el de `sample.lfz` |
| `gap.json` | la tableta tiró registros después del de `ptsMicros = 33333` |
| `stop.json` | la tableta para con los recuentos de `sample.lfz` |
| `error.json` | un error `bad_record` |
| `error-bad-header.json`, `error-storage.json`, `error-replaced.json` | los otros tres códigos de error |
| `upload-status.json` | `GET …/upload` (y el cuerpo de un 409): el PC tiene los primeros 64 MiB |
| `complete.json` | el cuerpo de `complete` para subir `sample.lfz` |
| `complete-ok.json` | su respuesta si cuadra (200) |
| `complete-mismatch.json` | su respuesta si no (422) |
| `unauthorized.json` | la respuesta 401 |
| `forbidden.json` | la respuesta 403 |

El campo `version` de los tres `hello` es el del servicio cuando se generaron: los tests del PC lo comparan con
`fuerza.__version__`, no con el fichero.

### 5.4 Los eventos del detector y los guiones del modo de prueba (G813, G814)

| Fichero | Qué es |
|---|---|
| `analyzer.json` | el `analyzer` de un detector |
| `rep.json` | una sentadilla de 12 a 15,1 s, con el giro a 13,9; de frente no se mide la profundidad, y `bottomReached` es `null` |
| `load.json` | una lectura a los 11 s: 20 + 10 kg por lado, 80 kg con la barra de 20 |
| `load-grosor.json` | una lectura por el grosor (capa C2a) a los 55 s: 60 kg leídos con poca confianza (0,55), con 50 kg (20 frente a 10 + 5: el mismo ancho) como alternativa (0,41) y 70 (0,02), y un toque desde la lectura anterior, la de los 22 s (`sameConfidence` 0,40) |
| `progress.json` | la promesa de no mandar nada que empiece antes de los 16 s |

En compacto, cada uno es **exactamente** el del contrato de la capa D (§1) —`load-grosor.json`, el de la C2a (§3.4),
salvo su instante, que pasó de los 40 a los 55 s con las series de `guion-grosor.jsonl` (abajo)—, y
`rep.json`, `load.json` y `load-grosor.json` pasan la validación del modo de prueba, que es la del constructor del motor
(`tests/test_examples.py`).

Los guiones son la entrada del modo de prueba (`README.md` §8): **un JSON compacto por línea**, cada uno un `rep` o
un `load` de §3.4, con las claves en el orden de los ejemplos y LF al final de cada línea, también de la última.

| Fichero | Qué es |
|---|---|
| `guion-dos-series.jsonl` | doce líneas: una lectura a los 3 s (80 kg); cinco sentadillas que empiezan a los 4 s, cada 2,8 s, y duran 2,4 (la última acaba a los 17,6); otra lectura a los 40 s (90 kg); y otras cinco desde los 45 s, a 38 cm/s en vez de 41,5 y la tercera con una confianza de 0,55: el número de reps de esa serie es dudoso |
| `guion-dominadas.jsonl` | seis dominadas que empiezan a los 5 s, cada 3 s, y duran 2,6; la sexta no llega arriba. Sin lecturas, porque su carga es el peso corporal, y sin velocidad |
| `guion-grosor.jsonl` | dieciocho líneas (capa C2a): tres series de cinco sentadillas, cada una con su lectura por el grosor delante. A los 3 s, 80 kg con 0,97; las cinco de `guion-dos-series.jsonl` (de 4 a 17,6 s), iguales byte a byte; a los 22 s, 80 kg con 0,70 y los mismos discos que a los 3 s con 0,99; cinco desde los 35 s, cada 2,8 s (la última acaba a los 48,6); a los 55 s, la de `load-grosor.json`; y cinco desde los 66 s (hasta los 79,6). Con la pausa de cierre de fábrica (15 s; las series quedan a 17,4 s unas de otras, así que vale cualquiera hasta 17 s), la tableta lee la primera serie (`DETECTED` 80 kg), arrastra la segunda sin preguntar (`CARRIED` 80 kg) y pregunta la tercera, con 60, 50 y «como en la serie 2» entre los botones. Con una pausa más larga las junta en menos series, y no se ve nada de eso |

| Guion | SHA-256 | Su analizador |
|---|---|---|
| `guion-dos-series.jsonl` | `16592c4a17e2c0fc43689b1e3c5b41d9da55d210619e8f7f3a1121a92bc8823e` | `replay/16592c4a17e2` |
| `guion-dominadas.jsonl` | `e35e700891f1dada73379350946ac226b09f17f37c28e1727050965723bcb57d` | `replay/e35e700891f1` |
| `guion-grosor.jsonl` | `88c73ce77edb517748a2291554c05162d576a0856be1e8a06bdd5be6038b7be5` | `replay/88c73ce77edb` |

### 5.5 Los clips (G822)

| Fichero | Qué es |
|---|---|
| `clips.json` | `POST …/clips` con las dos series de `guion-dos-series.jsonl`, de su primera rep a su última: de 4 a 17,6 s y de 45 a 58,6 s |
| `clips-cut.json` | su respuesta de un PC que corta la primera y no tiene de dónde cortar entera la segunda. El nombre es el de `sample.lfz` (18:00 UTC) en un PC con la hora de Madrid; el tamaño y el SHA-256, inventados: en los ejemplos no hay vídeo |
| `no-recording.json` | el 404 de `clips` de una sesión sin grabación de la que cortar |
| `recording-deleted.json` | `DELETE …/recording` de una sesión con dos conexiones del directo y la subida entera, con su `upload.ok` |

Los tests del PC cortan clips de un H.264 de verdad, que no es un ejemplo del protocolo:
`tests/fixtures/escena-emulador.h264`, tres GOP de la escena sintética del emulador (no es vídeo del usuario).

### 5.6 La pasada del fichero (capa C1)

| Fichero | Qué es |
|---|---|
| `analysis-done.json` | `GET …/analysis` terminado: el analizador de `analyzer.json` con `uncalibrated/` delante, como el de la C1 (§3.4: la tableta no hace definitiva la sesión), y las dos series de `guion-dos-series.jsonl` como las daría el detector de la C1 —sin ningún `load` y con la técnica a `null`; la tercera rep de la segunda serie, dudosa (0,55)—, con dos `progress` entre medias (20 y 44 s: ninguno deja atrás el inicio de una rep posterior) y el `progress` final a los 61 s, el final de la grabación |
| `analysis-running.json` | `GET …/analysis` a medias: lleva prometidos los primeros 20 s |

`tests/test_examples.py` comprueba que el servicio contesta así, campo a campo y en su orden. Los tests del detector
analizan la escena del emulador de arriba con un modelo de pega que pone la postura según el instante
(`tests/synthetic.py`): las posturas son inventadas, nunca de vídeo del usuario.

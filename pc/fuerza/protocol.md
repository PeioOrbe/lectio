# El protocolo de la fuerza, v1

El contrato entre la tableta (Lectio dev, `:domain` y `:data:strength-remote`) y el servicio del PC
(`pc/fuerza/fuerza/`). Es la versión escrita de G741 (el formato `LFZ1`) y G742 (el protocolo), del contrato de la
capa B de la fase 12, §2, §3 y §11. **Si este fichero y el código de un lado no dicen lo mismo, el defecto es del
código**; y si este fichero está mal, se arregla aquí y en los dos lados a la vez.

Los ejemplos de `protocol/examples/` (§5) son la parte que se comprueba: los dos lados leen `sample.lfz` y
`truncated.lfz` en sus tests, y el del PC compara sus respuestas con los JSON. Los genera
`protocol/examples/generar.py` y **no se editan a mano**.

En esta capa el PC **solo recibe, guarda y responde «recibido»**: no detecta nada (capa C) ni corta clips (capa E).

Convenciones: todos los enteros binarios van en **big-endian**; `u8`, `u32` sin signo, `i64` con signo en complemento a
dos. 1 KiB = 1.024 bytes y 1 MiB = 1.048.576 bytes. «SHA-256» es siempre su forma en **64 dígitos hexadecimales en
minúscula**. Las cifras marcadas 🟦 son hipótesis de esta capa, no medidas.

---

## 1. El formato `LFZ1` (G741)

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

Un **objeto** JSON con estos once campos. Los campos que el lector no conoce **se ignoran**; uno de estos que falte,
o que tenga otro tipo, hace la cabecera **inválida**.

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

«Entero» es un número JSON sin parte decimal ni exponente (`1920`, no `1920.0` ni `1.92e3`) que cabe en 32 bits con
signo, como un `Int` de Kotlin (≤ 2.147.483.647); un booleano no es un entero. El congelado de la sesión guarda el
tamaño de pie (G721); la cabecera, el codificado.

**Quien escribe** pone el JSON **compacto** (sin espacios ni saltos de línea), con las claves **en el orden de la
tabla**, en UTF-8 y sin escapar lo que no es ASCII: en Kotlin, `Lfz1Header` con sus propiedades en ese orden y
`Json { encodeDefaults = true }`; en Python, `json.dumps(campos, separators=(",", ":"), ensure_ascii=False)`. Así la
misma cabecera son los mismos bytes en los dos lados (§5). **Quien lee** no depende ni del orden ni de los espacios.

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
  del **primer fotograma escrito** (G719): el primero vale 0 y el último es la duración grabada.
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

## 2. HTTP (G742)

### 2.1 Lo común

- **HTTP/1.1 en claro**, puerto **11435** 🟦, **solo en la red local**. La tableta solo conecta a una dirección
  `http://` que `RemoteEndpoint.isLanHttp` acepte (G745), y lo comprueba antes de **cada** petición y conexión.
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
- **Los cuerpos** son JSON en UTF-8 (`application/json`), menos el de un `PUT` de subida, que son bytes. Los errores
  llevan siempre `{"error": "<código>"}` y a veces `"message"`, un texto en español para el registro: **la tableta no
  lo enseña ni lo interpreta**.

| Estado | Cuerpo | Cuándo |
|---|---|---|
| 400 | `{"error": "bad_session_id"}` | el `{id}` no cumple el patrón |
| 400 | `{"error": "bad_offset"}` | un `PUT` sin `offset` o con uno que no es un entero decimal ≥ 0 |
| 400 | `{"error": "bad_request"}` | el cuerpo de `complete` no es el JSON de §2.3 |
| 400 | `{"error": "not_websocket"}` | `live` sin la cabecera `Upgrade: websocket` |
| 400 | `{"error": "incomplete_body", "received": R}` | el cuerpo de un `PUT` se cortó a medias (casi nunca llega: la tableta ya no está) |
| 401 | `{"error": "unauthorized"}` | sin token o con otro |
| 403 | `{"error": "forbidden"}` | la dirección de la tableta no es de una red admitida |
| 404 | `{"error": "not_found"}` | la ruta no existe |
| 405 | `{"error": "method_not_allowed"}` | la ruta existe, el método no |
| 408 | `{"error": "body_timeout", "received": R}` | el cuerpo de un `PUT` dejó de llegar 30 s 🟦 |
| 409 | `{"received": R}` | el `offset` de un `PUT` no es lo que tiene el PC |
| 422 | `{"error": "mismatch", "received": 0}` | `complete` no cuadra |
| 500 | `{"error": "storage", "message": "…"}` | el PC no pudo escribir o leer su disco |

### 2.2 `GET /v1/hello`

**Público**: no pide token, pero si lo trae dice si vale.

```json
{"service": "lectio-fuerza", "protocol": 1, "version": "0.1.0", "authorized": true}
```

- `authorized` es `true` solo con `Authorization: Bearer <el token del PC>`; sin cabecera, con otro esquema o con
  otro token, `false`, y el estado sigue siendo 200.
- Un servicio que no contesta 200 con `service = "lectio-fuerza"` **no es el de Lectio** (Ollama, por ejemplo, está
  en el 11434). Con otro `protocol`, es **otra versión** del protocolo: la tableta no le habla. `version` es la del
  servicio y solo informa.
- Un `403 {"error": "forbidden"}` **sí** puede ser este servicio: es que la red de la tableta no está entre las que
  admite (§2.1). Para quien lo enseña, se parece más a «esa dirección no es de tu red local» que a «no es el servicio
  de Lectio», y se arregla en el PC (`LECTIO_FUERZA_ALLOW`, `README.md` §5).
- `protocol` cambia cuando un cambio rompe a uno de los dos lados. Añadir un campo o un `type` no lo cambia: lo que
  no se conoce se ignora (§1.2, §3.2, §3.4).

### 2.3 La subida de la grabación entera

La tableta sube **su fichero `LFZ1` entero**, tal cual, cuando el directo no dejó en el PC una copia exacta (G746,
G747). El PC lo guarda en `upload.lfz` de la sesión. **Una petición de subida a la vez por sesión**: una segunda
(`PUT` o `complete`) de la misma sesión espera a que acabe la primera.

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
- `400 {"error": "bad_offset"}` si `offset` falta o no es un entero decimal ≥ 0; `500 {"error": "storage", …}` si
  el PC no pudo escribir (lo escrito hasta ese momento se queda).

**`POST /v1/sessions/{id}/upload/complete`**, con `{"bytes": N, "sha256": "…"}`:
- El PC compara `N` con el tamaño de `upload.lfz` y `sha256` con el SHA-256 de ese fichero, que calcula leyéndolo
  entero (con gigas, segundos: la tableta espera hasta 300 s 🟦). `sha256` se acepta en mayúscula o minúscula.
- Si los dos cuadran: `200 {"ok": true}`. Repetirlo da lo mismo, así que un `complete` cuya respuesta se perdió se
  puede volver a mandar.
- Si alguno no cuadra: el PC **trunca `upload.lfz` a 0 bytes** y contesta `422 {"error": "mismatch", "received": 0}`.
  La siguiente subida empieza de cero (G747).
- `400 {"error": "bad_request"}` si el cuerpo no es un objeto JSON con `bytes` entero ≥ 0 y `sha256` de 64 dígitos
  hexadecimales.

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
   - `{"type": "gap", "afterPtsMicros": P}` cuando la tableta tira registros porque el enlace no da abasto (G751):
     `P` es el `ptsMicros` del último registro que mandó antes del hueco; lo que falta va de después de `P` hasta el
     siguiente fotograma clave, que llega precedido de un registro de configuración.
   - `{"type": "stop", "recordedDurationMicros": N, "records": R, "bytes": B}` al parar: la duración grabada (`null` si
     no se escribió ningún fotograma) y los recuentos del **fichero de la tableta** (`RecordingOutcome`).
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
  tableta: es lo que mira la tableta para decidir que no hace falta subir (G746).
- `gap`: lo apunta en el registro de la sesión. No contesta.
- `stop`: cierra el fichero, manda el **ack final** (§3.4) y cierra el WebSocket con **1000**. Lo que llegue después
  no se lee. Si llega antes de la cabecera, el ack final dice 0 registros, 0 bytes y el SHA-256 de cero bytes, y no
  hay fichero.

### 3.4 Del PC a la tableta

Mensajes de **texto**, un objeto JSON cada uno.

**`ack`**, como mucho uno por segundo 🟦: tras escribir un registro, si ha pasado al menos un segundo desde el
anterior (o desde la cabecera).

```json
{"type": "ack", "records": 3, "bytes": 343, "lastPtsMicros": 33333}
```

- `records`: los registros escritos **por esta conexión** (configuración y fotogramas), sin la cabecera.
- `bytes`: todo lo escrito por esta conexión, **cabecera incluida**: el tamaño de su `live-<k>.lfz`.
- `lastPtsMicros`: el `ptsMicros` del último **fotograma** (`kind = 2`) escrito por esta conexión; `null` si
  todavía ninguno.
- Sin nada nuevo escrito no hay ack: lo que dice si la conexión vive son los ping del WebSocket (§3.5).
- Un ack periódico **no** trae `sha256` ni `final`: quien lo lee toma `final = false` y `sha256 = null` cuando faltan.

**El ack final**, tras `stop`: los mismos tres campos y además

```json
{"type": "ack", "records": 4, "bytes": 382, "lastPtsMicros": 66667,
 "sha256": "1bed46b7322bab3964b60b6c64337f3bbc7f9b56bf556c29e8f21607bacb8261", "final": true}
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
igual que en el PC: la capa C añadirá los eventos del detector a este canal.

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

Los eventos del detector (capa C), pedir clips (capa E), borrar o listar sesiones, retomar una subida a medias de otra
forma que con `offset`, y cualquier cosa fuera de la red local. Ningún mensaje del PC lleva conclusiones sobre la
sesión: en esta capa solo dice lo que recibió.

---

## 5. Los ejemplos (`protocol/examples/`)

Sintéticos: los payloads son bytes inventados con la forma de un H.264 en Annex B, **nunca vídeo de verdad**. Se rehacen
con `pc/fuerza/.venv/Scripts/python pc/fuerza/protocol/examples/generar.py`, y `tests/test_examples.py` falla si lo
que hay en git no es lo que sale de ahí.

### 5.1 `sample.lfz` (382 bytes)

La cabecera, con este JSON **exacto** (207 bytes, compacto, en este orden de claves, UTF-8):

```
{"format":"LFZ1","sessionId":"sample-0001","codec":"h264","widthPx":1920,"heightPx":1080,"rotationDegrees":270,"mirrored":true,"fps":30,"bitrateBps":8000000,"lens":"FRONT","startedAt":"2026-10-16T18:00:00Z"}
```

y cuatro registros:

| # | Desde | `kind` | `flags` | `ptsMicros` | `length` | `crc32` | Payload |
|---:|---:|---:|---:|---:|---:|---|---|
| — | 0 | | | | | | cabecera: `4C 46 5A 31 00 00 00 CF` y el JSON (215 bytes en total) |
| 1 | 215 | 1 | 0 | 0 | 16 | `2E8D83B1` | `00 00 00 01 67 42 C0 1F 00 00 00 01 68 CE 3C 80` |
| 2 | 249 | 2 | 1 | 0 | 37 | `F1018B77` | `00 00 00 01 65` y 32 bytes `11` |
| 3 | 304 | 2 | 0 | 33333 | 21 | `A7232386` | `00 00 00 01 41` y 16 bytes `22` |
| 4 | 343 | 2 | 0 | 66667 | 21 | `23515F8B` | `00 00 00 01 41` y 16 bytes `33` |

SHA-256: `1bed46b7322bab3964b60b6c64337f3bbc7f9b56bf556c29e8f21607bacb8261`.

### 5.2 `truncated.lfz` (375 bytes)

`sample.lfz` sin sus 7 últimos bytes: el registro 4 queda cortado. Se leen la cabecera y **3 registros**, y
`tailBytesIgnored` es **32** (los 39 bytes del registro 4 menos los 7 que faltan). SHA-256:
`59621bf35667d1c607c8785ee1a04f5f4743b6033e38d379463f95af5b2c7e4b`.

### 5.3 Los mensajes

Todos con los números de `sample.lfz`: es lo que se cruzarían la tableta y el PC al mandarlo por el directo.

| Fichero | Qué es |
|---|---|
| `hello.json` | `GET /v1/hello` con el token bueno |
| `hello-unauthorized.json` | `GET /v1/hello` sin token o con otro |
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

El campo `version` de `hello.json` es el del servicio cuando se generaron: los tests del PC lo comparan con
`fuerza.__version__`, no con el fichero.

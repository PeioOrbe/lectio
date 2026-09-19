# Lo que queda de tu parte en la fase 1

Guía corta para lo que solo puedes hacer tú. Lo demás ya está hecho o decidido (abajo, «Lo que
decidí por ti»). Se borra al cerrar la fase.

## 1. Verificar el timing en tu móvil

Es el criterio de aceptación de la fase (`docs/08` §8): sin esto, la fase no se cierra. El
procedimiento completo está en `docs/timing-verification.md`; esto es la versión práctica.

**Qué necesitas**

- El móvil en el que vas a entrenar, con Lectio.
- Otro móvil que grabe en cámara lenta a **240 fps**. Mira en los ajustes de su cámara lenta que
  ponga 240:
  - iPhone, desde el 6: Ajustes → Cámara → Grabar a cámara lenta → «1080p a 240 fps».
  - Pixel: Cámara → Vídeo → Cámara lenta → 1/8x.
  - Samsung Galaxy: Cámara → Más → Cámara lenta. No la «Súper cámara lenta», que inventa
    fotogramas.
  - Xiaomi y otros: Cámara → Más → Cámara lenta, si ofrece 240.
  - Con 120 fps solo sirve si la pantalla del móvil de pruebas va a 60 Hz.
- Un apoyo para el móvil que graba y el cable USB del móvil de pruebas.

**Una vez: preparar el móvil de pruebas**

1. Activa las opciones de desarrollador: Ajustes → Información del teléfono → pulsa siete veces
   «Número de compilación».
2. En Opciones de desarrollador, activa «Depuración USB». Conecta el móvil al PC y acepta la
   huella del ordenador.
3. Desactiva el ahorro de batería. Deja las animaciones a 1x. Sube el brillo y pon «No molestar».
4. Si en ese móvil ya había una versión de desarrollo de Lectio, desinstálala antes: el esquema de
   la base de datos cambió antes de publicarse y la versión nueva no abriría la vieja.

```bash
adb uninstall app.lectio.trainer
```

5. Instala la app desde el PC:

```bash
./gradlew :app:installDebug
```

6. Haz un bloque de prueba sin grabar: Ajustes → Diagnóstico → Verificación de timing. Si Android
   enseña el aviso de pantalla completa, pulsa «Entendido». Ya no vuelve a salir.

**Cada grabación**

1. Coloca el móvil que graba a 20 o 30 cm, quieto, encuadrando la esquina superior izquierda de la
   pantalla, que es donde va el cuadrado que parpadea, y sin reflejos.
2. Empieza a grabar en cámara lenta.
3. En Claude Code, escribe `/timing`: limpia el registro, lanza el bloque y recoge el informe. Si
   prefieres hacerlo a mano, están los comandos en `docs/timing-verification.md`.
4. **No toques el móvil de pruebas** hasta que salga el resumen, unos 35 s. Un toque pausa el
   bloque y esa grabación ya no sirve para comparar.
5. Para la grabación y copia el vídeo **original** al PC, sin recortar ni editar.
   - iPhone: por cable, con la app Fotos de Windows (Importar). Si lo compartes desde el iPhone,
     primero edita la cámara lenta para que cubra el clip entero: el principio y el final van a
     velocidad normal y ahí se pierden fotogramas.
   - Android: por cable, copiando el archivo de la carpeta DCIM.
6. Dime la ruta del vídeo y del registro, y hago yo el análisis y relleno la hoja de resultados.
   Si prefieres hacerlo tú, los comandos están en `docs/timing-verification.md`.

Repite con la pantalla a 60, 90 y 120 Hz si tu móvil lo permite, y una vez con el ahorro de
batería activado, que es de esperar que no pase.

## 2. Las tres descargas: hechas

Hechas el 19-09-2026 con tu permiso. Los tamaños coincidieron byte a byte con los anunciados. La
atribución y las licencias están en `THIRD_PARTY.md`.

| Qué | Ficheros y tamaño | De dónde | Licencia | Para qué |
|---|---|---|---|---|
| Fuente del lector | `AtkinsonHyperlegibleNext[wght].ttf` (114.552 B) y `AtkinsonHyperlegibleMono[wght].ttf` (53.960 B), con su `OFL.txt` (4.431 y 4.436 B) | github.com/google/fonts, carpetas `ofl/atkinsonhyperlegiblenext` y `ofl/atkinsonhyperlegiblemono` | SIL OFL 1.1, © 2020-2024 The Atkinson Hyperlegible Next Project Authors. Permite empaquetarla con una app GPL si va el aviso y la licencia | La fuente decidida en §109a, y la Mono como condición experimental de §110b |
| Lista de frecuencias (P7) | `es_50k.txt` (658.626 B), de la que me quedo solo con las 5.000 palabras más frecuentes (unos 50 KB) | github.com/hermitdave/FrequencyWords, `content/2018/es` | CC BY-SA 4.0 para los datos, compatible con GPLv3; se incluye la atribución | Marcar las palabras raras: +25 ms en modo natural y el término que falta en la dificultad |
| Análisis del vídeo | OpenCV 5.0.0.93 (38,9 MB) y NumPy 2.5.3 (12,6 MB) | PyPI | Apache 2.0 y BSD | Que `scripts/timing/timing_check.py` lea tu grabación. Se instalan en `scripts/timing/.venv`, sin tocar tu Python |

La lista viene de subtítulos (OpenSubtitles 2018), como SUBTLEX-ESP: las frecuencias de
subtítulos predicen el tiempo de reconocimiento de una palabra mejor que las de textos escritos.
SUBTLEX-ESP no sirve aquí porque solo se distribuye para investigación.

**Qué cambió en la app**

- Toda la app y el lector usan Atkinson Hyperlegible Next. En Ajustes → Apariencia puedes elegir
  la Mono o la del sistema. Las sesiones anteriores guardan «la del sistema»: no se mezclan.
- Las palabras raras duran 25 ms más en modo natural, y la dificultad de los textos nuevos incluye
  su término. Cada sesión y cada texto guardan con qué lista se midieron.
- El análisis del vídeo funciona: lo probé con un vídeo sintético a 240 fps hecho a partir del
  registro del emulador, y encontró la marca solo y dio los mismos números que el registro.

## 3. Lo que decidí por ti

Todo se puede deshacer; si no estás de acuerdo con algo, dímelo.

- **Las muestras de timing van a su propia base de datos, `timing.db`**, fuera del respaldo en la
  nube. Así lo promete `docs/03` §5.1, y Auto Backup falla entero si pasa de 25 MB. El histórico
  de sesiones sigue en `lectio.db`, respaldado. Al pasar a un móvil nuevo por cable, las muestras
  también viajan desde Android 12; hasta Android 11 el formato de respaldo no permite distinguirlo.
- **Bloques con distinta configuración o distinto texto dentro de una sesión: en la fase 5.** Hoy
  cada sesión tiene una sola configuración, porque cambiar un ajuste abre sesión nueva (G12). Así
  que cuando haga falta, la configuración de cada bloque se rellena copiando la de su sesión, sin
  perder nada.
- **P7, la lista de frecuencias: FrequencyWords**, ya empaquetada.

## 4. Lo que encontré al probarlo en el emulador

Hice dos pasadas del bloque de calibración en el emulador. Sirven para probar el procedimiento, no
como verificación, porque el emulador no dibuja en una pantalla de verdad. Salieron cuatro fallos,
ya corregidos:

- El informe sumaba el instante real al nominal: las líneas por ítem salían con el doble de tiempo.
- Lanzado por el enlace, la app se cerraba y se volvía a abrir, y eso saltaba una palabra.
- La primera palabra se veía durante la cuenta atrás.
- Ajustes ofrecía una fuente monoespaciada que la sesión guardaba como Atkinson Mono sin serlo.

La segunda pasada, ya corregida: 201 de 201 ítems vistos, error medio 0,30 fotogramas y p95 0,49.
También leí un texto pegado de principio a fin: la sesión, el bloque y las muestras se guardan donde
toca, y 36 palabras a 250 WPM dan 250,2 WPM reales.

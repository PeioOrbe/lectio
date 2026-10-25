# Verificación del timing en dispositivo real

Procedimiento de `docs/08` §7. No se puede automatizar en CI y hay que repetirlo en **cada
dispositivo** que se use para experimentos: sin él, cualquier afirmación sobre «leí a 600 WPM» es
un acto de fe. La app lo apoya con el bloque de calibración (Ajustes → Diagnóstico → Verificación
de timing, o el deep link de abajo) y con el informe que ese bloque deja en logcat. La orden
`/timing` de Claude Code recorre estos pasos.

## Qué se comprueba y con qué criterio

El lector presenta cada ítem en el fotograma más cercano a su instante nominal sobre una línea
temporal **absoluta** desde el inicio del segmento (`docs/02` §2.3): se cuantizan instantes, no
duraciones, para que el error no se acumule. La verificación mide, sobre esos instantes:

| Medida | Criterio | Sobre qué |
|---|---|---|
| Error medio de aparición | **< 1 fotograma** de pantalla | `|instante real − instante nominal|`, media |
| Jitter p95 | **< 1,5 fotogramas** de pantalla | percentil 95 de lo mismo, por rango más cercano |

Un fotograma de pantalla es `1 / tasa de refresco` (16,67 ms a 60 Hz, 8,33 ms a 120 Hz). Las dos
medidas se toman dos veces: **internas**, con el registro de `TimingRecorder` (lo que el reloj de
fotogramas vio), y **externas**, con la grabación a 240 fps (lo que la pantalla enseñó). Si las
internas pasan y las externas no, el registro interno miente y hay que buscar dónde (latencia de
composición, modo de pantalla, ahorro de batería).

## Preparación

1. En el dispositivo a verificar: Opciones de desarrollador → **Perfilar renderizado GPU** («En
   pantalla como barras»), para ver los fotogramas que se pasan de plazo mientras dura el bloque.
2. **Ahorro de batería desactivado, y Lectio sin restricciones.** Limita la tasa de refresco y arruina la
   medición, y son dos cosas: el ahorro general del móvil, y Lectio en Ajustes del móvil → Aplicaciones →
   Lectio → Batería → **Sin restricciones**, que el 09-10-2026 no lo está. La app avisa
   antes de empezar si está activo. Escala de animaciones a 1× (con 0× la app también avisa).
3. Brillo alto y la pantalla limpia; ninguna otra app en primer plano ni superposiciones.
4. Un segundo móvil que grabe a **240 fps** (cámara lenta), en trípode, encuadrando la esquina
   superior izquierda de la pantalla (donde va la marca) y la palabra. Con menos de 240 fps no se
   pueden contar fotogramas de una pantalla de 120 Hz.

## Qué compilación se verifica

En el móvil, **la de publicación**: la que instala `scripts/movil/instalar.sh` (`docs/02` §7), que es
la que mide. La de depuración es otra app, `app.lectio.trainer.debug`, que en el lanzador se llama
**«Lectio dev»** (`docs/09` G563), con sus datos aparte, depurable y más lenta en Compose, así que sus
cifras no dicen nada de la de publicación (`docs/09` G550). En un móvil con las dos, se verifica la que
se llama «Lectio». En el móvil no se instala nada para verificar: si la de publicación no está, se instala antes con `instalar.sh`, que
lo ejecuta el usuario, y `/timing` se para y lo dice. **Desde el 09-10-2026 está**: la 0.2 (`versionCode` 2, desde
`3bfc60bc`) es la única Lectio del móvil del usuario, así que la verificación pendiente ya tiene con qué hacerse, y
el `device=` de su fila lo escribirá la propia app al medir, con `DeviceModel.of`, y
todavía no se ha leído; el móvil es un Pixel 7 con Android 17 (API 37). **Nada se ha medido todavía**: la app no
se ha abierto allí, y el ahorro de batería sigue sin tocarse —Lectio no está hoy en la lista blanca del sistema—.

La verificación interna del 19-09-2026 en el móvil del usuario se hizo con una compilación de
depuración, que era la única que se podía instalar entonces: la de publicación no se firmaba. La próxima
en ese móvil, con la de publicación, es la que vale para ella.

## Lanzar el bloque

- Desde la app: **Ajustes → Diagnóstico → Verificación de timing**.
- Por `adb`, que es lo que hace `/timing`. Para la de publicación, la del móvil:

```bash
adb shell am start -a android.intent.action.VIEW -d lectio://calibration --activity-clear-task -n app.lectio.trainer/.MainActivity
```

En el emulador, con la de depuración («Lectio dev»), cambia el paquete y no la clase, así que la forma corta
`.MainActivity` no sirve y el componente va entero:

```bash
adb shell am start -a android.intent.action.VIEW -d lectio://calibration --activity-clear-task -n app.lectio.trainer.debug/app.lectio.trainer.MainActivity
```

Estas órdenes piden `adb` en el `PATH` (`docs/11` §12): `instalar.sh` lo encuentra solo, ellas no.
Comprobado el 07-10-2026 en el emulador con la de publicación, con el APK de antes de la revisión
adversarial (`docs/09` G559–G570): el enlace lanza el bloque y el registro sale en logcat (0,251 y 0,478
fotogramas, que no dicen nada de un móvil). Con el APK de después no se ha repetido.

`--activity-clear-task` no es opcional: sin él, Navigation recibe el enlace con `NEW_TASK` y sin
`CLEAR_TASK`, cierra la actividad y la vuelve a abrir, y ese rearranque deja un tirón de varios
cientos de milisegundos al principio del bloque (comprobado en el emulador el 19-09-2026).

**La primera vez** que la app entra en pantalla completa, Android enseña encima un aviso («Viendo
en pantalla completa… Entendido») que tapa la esquina de la marca y provoca otro tirón. Haz un
bloque de prueba antes de grabar, pulsa «Entendido» y no vuelve a salir.

Qué pasa: cuenta atrás 3 · 2 · 1 en el punto donde saldrá la palabra y después **200 palabras a
400 WPM** en modo constante (150 ms por palabra, unos 30 s), sin ORP y con el tema oscuro. Arriba
a la izquierda hay un cuadrado de 48 dp que alterna **blanco** en los ítems pares y **negro** en
los impares, dibujado en el mismo lienzo y en el mismo fotograma que la palabra: cada cambio de
palabra es un cambio de la marca. Durante la cuenta atrás no hay marca ni palabra, así que el
primer cambio visible (fondo → blanco) es la aparición del ítem 0. Son 201 ítems: las 200
palabras y la pausa de párrafo del final.
Al terminar, el resumen enseña el error medio y el jitter p95 internos, en fotogramas.

No toques la pantalla durante el bloque. Un toque pausa y reanuda con un punto de fijación de 1 s;
cambiar la velocidad abre un segmento y los instantes del registro pasan a contarse desde el
inicio de ese segmento. El bloque de calibración **no deja sesión**: no cuenta como entrenamiento
ni entra en ningún análisis.

## Recoger el informe interno

```bash
adb logcat -c
```

Lanza el bloque, déjalo terminar y vuelca el registro:

```bash
adb logcat -d -s LectioTiming > timing.log
```

Desde PowerShell 5.1, `>` escribe el fichero en UTF-16; el script lo lee igual.

Tres tipos de línea:

```
calibration device=<modelo> refreshHz=<Hz> frameNanos=<ns por fotograma> wpm=400 items=<n> interactions=<n> pauses=<n> measuredFrameNanos=<ns medidos> intervals=<n> framePeriodValid=<true|false>
summary eventCount=<apariciones medidas> meanAbsErrorNanos=<ns> meanSignedErrorNanos=<ns> p95AbsErrorNanos=<ns> maxAbsErrorNanos=<ns> meanAbsFrames=<fot.> p95Frames=<fot.> valid=<true|false>
item=<i> segment=<s> word=<palabra> nominalOnsetNanos=<ns> actualOnsetNanos=<ns> onsetErrorNanos=<ns> nominalDurationNanos=<ns> actualDurationNanos=<ns>
```

- `interactions` y `pauses` tienen que ser 0. `pauses` cuenta las veces que se paró el reloj,
  también las que no son interacciones: abrir el panel (pulsación larga), el diálogo de salir
  (gesto atrás) o el de atajos. Con el reloj parado, la grabación cuenta un tiempo que el registro
  no cuenta, y ya no se pueden comparar.
- `nominalOnsetNanos` y `actualOnsetNanos` son **desde el inicio del segmento** (con la velocidad
  sin tocar, hay un solo segmento, el 0). `onsetErrorNanos` es su diferencia, con signo. En la
  base de datos, el instante real se guarda en la columna `onsetOffsetNanos` (`docs/03` §2.4).
- Un ítem que no aparece en el registro no llegó a verse: un tirón más largo que su duración lo
  saltó. `actualDurationNanos = -1` es una aparición que cortó un salto.
- `eventCount` no incluye el primer ítem de cada tramo: se muestra en el primer fotograma
  disponible y no tiene instante nominal que comparar.
- `meanSignedErrorNanos` distinto de cero de forma sistemática es deriva, no jitter: el reloj de
  fotogramas y la pantalla no están alineados como se espera.
- `valid` aplica el criterio de p95 (≤ 1,5 fotogramas) al registro interno.
- **`measuredFrameNanos`, `intervals` y `framePeriodValid`** (fase 6) son el periodo de fotograma
  **medido** durante el bloque —la mediana de los intervalos entre fotogramas, sin los que cruzan una
  pausa—, cuántos intervalos se midieron y si se separa menos de un 2 % del declarado con al menos 20
  intervalos (`FramePeriodCheck`, en `:engine:scheduling`). `measuredFrameNanos = -1` es «no se midió».
  **Es una comprobación distinta de `valid`**: `valid` compara instantes contra una línea temporal
  cuantizada con `frameNanos`, así que un display que va al doble del ritmo declarado sale impecable y
  sus milisegundos son otros; esto lo detecta. `framePeriodValid = false` no invalida el bloque —no entra
  en `timingValid` (`docs/03` §2.4)—, pero sí el informe: con el refresco equivocado, `frameNanos` miente
  y todos los fotogramas de las cuentas están mal en la misma proporción. En los ejercicios la misma
  comprobación **sí** decide (`drill_result.timingValid`, `docs/04` §8.1).
- `timing_check.py logcat` **lee los tres campos y los enseña**: imprime el periodo medido frente al
  declarado con su desviación y cuántos intervalos lo midieron, «no se midió» cuando
  `measuredFrameNanos = -1`, y un AVISO con `framePeriodValid = false` que explica que entonces los
  milisegundos y los fotogramas del informe están en otra escala. **No cambia el veredicto**, que sigue
  saliendo del p95 interno. Un registro anterior a la fase 6 no trae los campos y el script no dice nada
  de ellos: el resto del formato no ha cambiado. `compare` no los imprime; el periodo de fotograma se
  mira en la pasada de `logcat`.

## Comparar con la grabación

`scripts/timing/timing_check.py` hace estas cuentas. Usa el entorno con OpenCV de
`scripts/timing/.venv` (cómo crearlo, en CLAUDE.md):

```bash
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py logcat timing.log
```

```bash
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py video grabacion.mov --capture-fps 240 --out cambios.csv --preview marca.png
```

```bash
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py compare timing.log cambios.csv
```

`video` busca sola la marca (la región que más alterna entre claro y oscuro) y deja en
`marca.png` un fotograma con la región elegida en rojo: compruébalo, y si no cae dentro del
cuadrado, pásale `--roi x,y,ancho,alto`. A mano, las mismas cuentas:

1. En el vídeo, anota el fotograma de cámara en que la marca cambia por k-ésima vez, `f_k`
   (k = 0 es el primer cambio: la primera palabra tras la cuenta atrás). A 240 fps,
   `t_k = (f_k − f_0) / 240` segundos. Muchos móviles guardan la cámara lenta reproducida a
   30 fps: cuenta **fotogramas**, no el tiempo del reproductor, y usa la tasa de captura (240).
   Si un ítem se saltó, su cambio no existe (dos ítems seguidos del mismo color no cambian la
   marca): usa el registro para saber qué ítems se vieron.
2. En el registro, toma `actualOnsetNanos` y `nominalOnsetNanos` del ítem de cada cambio
   (`item=k`, `segment=0`). La latencia entre el reloj y la pantalla es constante y no es un
   error: estímala como la **mediana** de `t_k − actualOnset_k` sobre todos los cambios menos el
   primero (la aparición del primer ítem no tiene instante nominal) y réstala de cada `t_k`. No
   alinees en un solo cambio: su desfase se sumaría a todos los demás.
3. Error **del registro** en el ítem k: `t_k − latencia − actualOnset_k`. Si es pequeño y sin
   deriva, el reloj de fotogramas cuenta lo que la pantalla enseña.
4. Error **de la presentación** en el ítem k: `t_k − latencia − nominalOnset_k`. De aquí salen las
   dos medidas externas, en fotogramas de pantalla: media de `|e_k| / frame` y percentil 95 por
   rango más cercano (el mismo estimador que usa `TimingRecorder`).
5. Resolución: un fotograma de cámara a 240 fps son 4,17 ms; a 120 Hz cada fotograma de pantalla
   abarca dos de cámara y a 60 Hz, cuatro. Da para contar fotogramas de pantalla; no para
   fracciones. Un error «de medio fotograma» en el vídeo es ruido de cámara, no de la app.

Repite el bloque a **60, 90 y 120 Hz** si el dispositivo lo permite (Opciones de desarrollador →
tasa de refresco, o los ajustes de pantalla del fabricante) y una vez más **con el ahorro de
batería activado**, para documentar cuánto se degrada: la app avisará, y es de esperar que el
resultado no pase.

## Decisión del 19-09-2026

El usuario decidió no hacer la grabación a cámara lenta: la verificación de la fase 1 es la
interna, en su móvil. El procedimiento con cámara sigue aquí para quien quiera hacerlo después;
sin él, no se mide la latencia variable entre el reloj de fotogramas y la pantalla.

## Hoja de resultados

| Fecha | Dispositivo (`device=`) | Hz | Ahorro | Error medio interno (fot.) | p95 interno | Error medio vídeo | p95 vídeo | Veredicto |
|---|---|---|---|---|---|---|---|---|
| 19-09-2026 | Google sdk_gphone64_x86_64 (emulador) | 60 | no | 0,25 | 0,48 | — | — | Solo prueba del procedimiento: el emulador no dibuja en una pantalla real y **no vale para experimentos**. 201 de 201 ítems vistos, sin interacciones ni pausas. |
| 19-09-2026 | móvil del usuario | — | — | — | — | — | — | Verificación interna hecha por el usuario en su móvil; los valores no se registraron aquí. Sin cámara, por decisión del usuario. |
| 25-10-2026 | samsung SM-X620, Lectio 0.7 de publicación | 90 declarados, **30 reales** | no | 1,10 | 2,46 | — | — | **No pasa.** El reloj de fotogramas midió 33,3 ms frente a 11,1 declarados (`framePeriodValid=false`, 941 intervalos): el panel, de refresco variable (90, 60, 48 y 30 Hz, «fluidez» adaptable), bajó a 30 Hz porque la app no pedía ningún modo cuando el de más refresco ya era el actual (G933). Es lo mismo que dejaba fuera del análisis todas las lecturas de la tableta (p95 de 25–31 ms). Sin cámara. |
| 25-10-2026 | samsung SM-X620, Lectio dev 0.6-dev con G933 | 90 | no | 0,34 · 0,34 · 0,35 | 0,78 · 0,76 · 0,79 | — | — | **Pasa**, en tres bloques: el panel se queda a 90 Hz mientras el bloque corre (11,111 ms medidos sobre ~2.680 intervalos) y baja a 30 al salir. Es la de depuración; la de publicación, en la fila siguiente. Sin cámara. |
| 25-10-2026 | samsung SM-X620, Lectio 0.8 de publicación (`movil-v8`, con G933) | 90 | no | 0,34 · 0,34 | 0,77 · 0,78 | — | — | **Pasa**, en dos bloques: 11,111 ms medidos sobre ~2.700 intervalos (`framePeriodValid=true`) y el panel a 90 Hz a mitad de cada bloque. Sin cámara, así que no mide la latencia entre el reloj de fotogramas y la pantalla. Queda sin hacer lo de doc. 08 §7 para otro refresco (60 Hz, «Estándar») y con el ahorro de batería. |

## Qué hacer con el veredicto

- **Pasa:** el dispositivo sirve para experimentos. El `device=` de la cabecera es el
  `deviceModel` que se guarda en cada sesión; las sesiones de otros dispositivos no son comparables
  con estas (`docs/03` §5.1, hueco H5 de `docs/09`).
- **No pasa:** no se hacen experimentos en él hasta encontrar la causa. Lo primero que mirar: ahorro
  de batería, escala de animaciones, «forzar tasa de refresco máxima», apps con superposiciones, y
  que el modo de pantalla que la app pide (`docs/02` §2.3, hueco G8) sea el que la pantalla usa
  durante el bloque (las barras de renderizado GPU lo delatan).
- En los dos casos, la fila de la hoja de resultados se rellena y se commitea: es la única prueba de
  que el instrumento mide.

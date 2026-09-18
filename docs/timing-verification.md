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
2. **Ahorro de batería desactivado.** Limita la tasa de refresco y arruina la medición; la app avisa
   antes de empezar si está activo. Escala de animaciones a 1× (con 0× la app también avisa).
3. Brillo alto y la pantalla limpia; ninguna otra app en primer plano ni superposiciones.
4. Un segundo móvil que grabe a **240 fps** (cámara lenta), en trípode, encuadrando la esquina
   superior izquierda de la pantalla (donde va la marca) y la palabra. Con menos de 240 fps no se
   pueden contar fotogramas de una pantalla de 120 Hz.

## Lanzar el bloque

- Desde la app: **Ajustes → Diagnóstico → Verificación de timing**.
- Por `adb`, que es lo que hace `/timing`:

```bash
adb shell am start -a android.intent.action.VIEW -d lectio://calibration -n app.lectio.trainer/.MainActivity
```

Qué pasa: cuenta atrás 3 · 2 · 1 y después **200 palabras a 400 WPM** en modo constante (150 ms
por palabra, unos 30 s), sin ORP y con el tema oscuro. Arriba a la izquierda hay un cuadrado de
48 dp que alterna **blanco** en los ítems pares y **negro** en los impares, dibujado en el mismo
lienzo y en el mismo fotograma que la palabra: cada cambio de palabra es un cambio de la marca.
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
adb logcat -d -s LectioTiming
```

Tres tipos de línea:

```
calibration device=<modelo> refreshHz=<Hz> frameNanos=<ns por fotograma> wpm=400 items=<n>
summary eventCount=<apariciones medidas> meanAbsErrorNanos=<ns> meanSignedErrorNanos=<ns> p95AbsErrorNanos=<ns> maxAbsErrorNanos=<ns> meanAbsFrames=<fot.> p95Frames=<fot.> valid=<true|false>
item=<i> segment=<s> word=<palabra> nominalOnsetNanos=<ns> actualOnsetNanos=<ns> onsetOffsetNanos=<ns> nominalDurationNanos=<ns> actualDurationNanos=<ns>
```

- `nominalOnsetNanos` y `actualOnsetNanos` son **desde el inicio del segmento** (con la velocidad
  sin tocar, hay un solo segmento, el 0). `onsetOffsetNanos` es su diferencia, con signo.
- `eventCount` no incluye el primer ítem de cada tramo: se muestra en el primer fotograma
  disponible y no tiene instante nominal que comparar.
- `meanSignedErrorNanos` distinto de cero de forma sistemática es deriva, no jitter: el reloj de
  fotogramas y la pantalla no están alineados como se espera.
- `valid` aplica el criterio de p95 (≤ 1,5 fotogramas) al registro interno.

## Comparar con la grabación

1. En el vídeo, anota el fotograma de cámara en que la marca cambia por k-ésima vez, `f_k`
   (k = 0 es el primer cambio: la primera palabra tras la cuenta atrás). A 240 fps,
   `t_k = (f_k − f_0) / 240` segundos.
2. En el registro, toma `actualOnsetNanos` y `nominalOnsetNanos` del ítem k (`item=k`,
   `segment=0`), restándoles los del ítem 0 para alinear los dos relojes en el primer cambio.
3. Error **del registro** en el ítem k: `t_k − actualOnset_k`. Si es pequeño y sin deriva, el reloj
   de fotogramas cuenta lo que la pantalla enseña (la latencia de composición es constante y se
   absorbe en la alineación).
4. Error **de la presentación** en el ítem k: `t_k − nominalOnset_k`. De aquí salen las dos medidas
   externas, en fotogramas de pantalla: media de `|e_k| / frame` y percentil 95 por rango más
   cercano (el mismo estimador que usa `TimingRecorder`).
5. Resolución: un fotograma de cámara a 240 fps son 4,17 ms; a 120 Hz cada fotograma de pantalla
   abarca dos de cámara y a 60 Hz, cuatro. Da para contar fotogramas de pantalla; no para
   fracciones. Un error «de medio fotograma» en el vídeo es ruido de cámara, no de la app.

Repite el bloque a **60, 90 y 120 Hz** si el dispositivo lo permite (Opciones de desarrollador →
tasa de refresco, o los ajustes de pantalla del fabricante) y una vez más **con el ahorro de
batería activado**, para documentar cuánto se degrada: la app avisará, y es de esperar que el
resultado no pase.

## Hoja de resultados

| Fecha | Dispositivo (`device=`) | Hz | Ahorro | Error medio interno (fot.) | p95 interno | Error medio vídeo | p95 vídeo | Veredicto |
|---|---|---|---|---|---|---|---|---|
| — | pendiente | — | — | — | — | — | — | Ningún dispositivo verificado (18-09-2026). Falta decidir con qué móvil se graba a 240 fps. |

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

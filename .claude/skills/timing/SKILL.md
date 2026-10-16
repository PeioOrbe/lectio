---
description: Ejecuta y analiza la verificación de timing en dispositivo real de docs/08 §7. Obligatoria antes de dar por buena la fase 1 y en cada dispositivo nuevo.
allowed-tools: Bash(adb *) Bash(./gradlew *)
---

## Dispositivo

!`adb devices -l`
!`adb shell dumpsys display | grep -i "fps\|refresh" | head -5`
!`adb shell settings get global low_power`

Si `adb` no está en el PATH, los tres comandos de arriba fallan: en Windows está
en `%LOCALAPPDATA%\Android\Sdk\platform-tools` (`docs/11` §12).

## Instrucciones

Sigue `docs/timing-verification.md`, que es `docs/08` §7 con los mandos de la app:
1. Avisa si el ahorro de batería está activo (limita la tasa de refresco) y no sigas hasta que
   se desactive. La grabación a 240 fps con un segundo móvil **es opcional y el usuario la descartó el 19-09-2026** (`docs/08` §7): sin ella la verificación es la **interna**, no se mide la latencia variable entre el reloj de fotogramas y la pantalla, y eso se escribe en la fila de la hoja de resultados. No pares por no tener cámara. Pide también Lectio **sin restricciones** de batería, que es distinto del ahorro general (`docs/timing-verification.md`, «Preparación»).
2. Se verifica la compilación que mide, la de publicación (`docs/02` §7). En el móvil del usuario
   **no instales nada**: la pone `scripts/movil/instalar.sh`, que lo hace el usuario, y un
   `installDebug` no sirve —es otra app, `app.lectio.trainer.debug`, depurable y más lenta—. Si no
   está instalada, para y díselo. En el emulador, la de depuración se lanza con
   `-n app.lectio.trainer.debug/app.lectio.trainer.MainActivity`. Limpia el registro
   (`adb logcat -c`) y lanza el bloque de calibración, 200 palabras a 400 WPM:
   `adb shell am start -a android.intent.action.VIEW -d lectio://calibration --activity-clear-task -n app.lectio.trainer/.MainActivity`
   (sin `--activity-clear-task`, Navigation rearranca la actividad y el bloque empieza con un tirón;
   la primera vez, descarta el aviso de pantalla completa del sistema con un bloque de prueba)
3. Cuando termine (unos 35 s con la cuenta atrás), recoge el informe de `TimingRecorder`:
   `adb logcat -d -s LectioTiming > timing.log` y `python scripts/timing/timing_check.py logcat timing.log`.
   La línea `summary` trae `meanAbsFrames`, `p95Frames` y `valid`; las líneas `item=` traen los
   instantes nominal y real de cada ítem desde el inicio del segmento; el script los recalcula,
   lista los ítems saltados y da el veredicto.
4. Compara error medio y jitter p95 con el criterio (< 1 y < 1,5 fotogramas), medidos
   **sobre instantes absolutos** desde el inicio del bloque, no sobre duraciones sueltas
   (`docs/02` §2.3). Si hay grabación, calcula además las medidas externas como dice el
   documento y compáralas con las internas.
5. Repite a 60, 90 y 120 Hz si el dispositivo lo permite, y una vez con el ahorro activado.
6. Rellena la hoja de resultados de `docs/timing-verification.md` con una fila por
   combinación y commitéala.

Veredicto: ¿este dispositivo sirve para experimentos, sí o no? Sin rodeos.

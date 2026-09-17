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

Sigue `docs/08` §7:
1. Avisa si el ahorro de batería está activo (limita la tasa de refresco).
2. Lanza el bloque de calibración: 200 palabras a 400 WPM.
3. Recoge el informe de `TimingRecorder` vía logcat.
4. Compara error medio y jitter p95 con el umbral de 1,5 fotogramas, medidos
   **sobre instantes absolutos** desde el inicio del bloque, no sobre duraciones
   sueltas (`docs/02` §2.3).
5. Repite a 60, 90 y 120 Hz si el dispositivo lo permite.

Veredicto: ¿este dispositivo sirve para experimentos, sí o no? Sin rodeos.

# 00 — Índice, principios y decisiones del proyecto

> **Nombre de trabajo:** Lectio Trainer
> **Plataforma:** Android nativo · Kotlin + Jetpack Compose
> **Estado:** especificación de diseño (sin código todavía)
> **Última revisión:** 17 de septiembre de 2026

---

## 1. Qué es esto

Un **entrenador** de lectura, no un lector rápido. La diferencia es medible y define todo el proyecto:

| Un lector rápido | Un entrenador (esto) |
|---|---|
| Muestra palabras deprisa | Mide si entiendes lo que muestra |
| Maximiza WPM | Busca tu punto de equilibrio velocidad/comprensión/fatiga |
| El número sube y ya está | El número solo cuenta si la comprensión aguanta |
| No sabe si sirve | Está construido para averiguar si sirve **para ti** |

La aplicación es, a la vez, una herramienta de entrenamiento y **un instrumento de medida sobre un único sujeto (N=1)**. Esa segunda función es la que obliga a decisiones técnicas que un lector RSVP normal no necesita: registrar los tiempos de presentación reales, guardar qué algoritmo se usó en cada sesión, contrapesar condiciones, y poder exportar los datos crudos.

---

## 2. Decisiones ya tomadas

| Decisión | Elección | Motivo |
|---|---|---|
| Plataforma | Android nativo | Es el objetivo declarado |
| Lenguaje | Kotlin 2.x | Estándar en Android; los motores son Kotlin puro y se pueden testear en JVM sin emulador |
| UI | Jetpack Compose + Material 3 | `withFrameNanos` da control de fotograma a fotograma, imprescindible para que el timing RSVP sea honesto; `TextMeasurer` permite anclar el ORP con precisión de píxel |
| Datos | Room + DataStore, 100 % en el dispositivo | Sin cuentas, sin servidor, sin telemetría |
| PDF | Procesado en local | Requisito del proyecto |
| Preguntas de comprensión | Cuatro generadores enchufables (corpus curado, heurístico local, LLM remoto opcional, LLM on-device) | Ver documento 06 |
| Idioma | Documentación en español · interfaz ES/EN desde el día uno | Identificadores de código en inglés |
| Licencia | **Sin licencia mientras el repositorio sea privado; GPL-3.0 al publicar** (doc. 10 §3d) | Mientras nadie más reciba el código no hace falta licencia. Al publicar, la GPL-3.0 mantiene el requisito de código abierto del encargo |
| Distribución | **APK en GitHub Releases durante el desarrollo; Google Play al publicar** (doc. 10 §4d y §163). En el móvil del usuario, la compilación de publicación **firmada con la clave propia de Lectio**, instalada por USB con `scripts/movil/instalar.sh` (doc. 02 §7) | Play pide cuenta de desarrollador, ficha, formulario de datos y política de privacidad; esta última es trivial porque la app no recoge nada. Como único titular puedes publicar tu propio binario aunque el código sea GPL. F-Droid queda como añadido posible. La clave es lo que decide si la app del móvil se puede actualizar sin borrar sus datos: `instalar.sh` nunca desinstala ni baja de versión, y al publicar hay que subir esa misma clave a Play App Signing, no una que genere Google (07-10-2026) |
| minSdk | **26** (Android 8.0) (doc. 10 §7a) | `java.time`, fuentes descargables, `PdfRenderer` estable |
| Módulos y DI | **Los ~25 módulos del doc. 02 §3 con Hilt** (doc. 10 §15a y §16a) | Límites duros desde el principio; la fase 0 es más larga a cambio |

---

## 3. Los cinco principios no negociables

**P1 — La velocidad sin comprensión no cuenta.**
Ningún **resultado** muestra un WPM aislado: ni resúmenes, ni estadísticas, ni gráficos, ni informes, ni notificaciones. Siempre va acompañado de la comprensión de esa sesión o del aviso "sin medir". Una sesión en la que sube el WPM y baja la comprensión se marca en rojo, no en verde.

El WPM objetivo o en curso que aparece en el lector, en los controles y en los ajustes no es un resultado, sino una consigna, y puede mostrarse solo (doc. 10 §179, decidido: a).

**P2 — Cada afirmación lleva su etiqueta.**
Todo texto explicativo dentro de la app se clasifica en una de tres categorías, con un indicador visual distinto:

- 🟩 **EVIDENCIA** — hallazgo replicado en la literatura revisada por pares. Lleva referencia consultable.
- 🟨 **PROPUESTA DE CAMPAYO** — afirmación del método, presentada como tal. No se presenta como validada.
- 🟦 **HIPÓTESIS DE ESTA APP** — algo que creemos y que el propio usuario va a comprobar con sus datos.

El documento 01 aplica esta clasificación a cada característica del proyecto.

**P3 — El instrumento se mide a sí mismo.**
Si la app afirma haber presentado a 600 WPM, debe poder demostrarlo. Los tiempos de presentación reales (no los pedidos) se registran y se comparan con los nominales. Una sesión cuyo *jitter* supera el umbral se marca como no válida para análisis.

**P4 — Los datos son del usuario y son exportables.**
CSV y JSON completos, incluido el esquema. Si el usuario quiere analizar sus sesiones en R o Python, puede. Sin esto, el punto 35 del encargo ("investigación personal") es una promesa vacía.

**P5 — Mejorar dentro de la app no es mejorar.**
El éxito se define fuera: en texto convencional, en textos nuevos, al día siguiente. El sistema de transferencia (documento 08) no es un extra, es el criterio de éxito.

---

## 4. Lo que esta aplicación NO va a afirmar

Lista literal de frases prohibidas en la interfaz, la documentación y los textos de ayuda:

- ❌ "Vas a leer 1.000 palabras por minuto con plena comprensión."
- ❌ "El entrenamiento amplía tu campo visual." *(se dice: mejora tu capacidad de **aprovechar** información fuera del centro de fijación)*
- ❌ "La lectura fotográfica captura la página como una imagen."
- ❌ "El ORP es la posición óptima de la palabra." *(se dice: es **una estimación** de esa posición)*
- ❌ "Eliminar los movimientos oculares mejora la lectura."
- ❌ "El método de Campayo está demostrado científicamente."
- ❌ "Ramón Campayo lee a X palabras por minuto." *(si se cita, se etiqueta como autoinforme no verificado de manera independiente)*
- ❌ "RSVP es más rápido que leer normal." *(la evidencia disponible no lo sostiene — ver doc. 01)*

Estas frases se controlan con un test automático (`ForbiddenClaimsTest`) que recorre los recursos de cadenas buscando patrones prohibidos. Sí: un test unitario sobre la honestidad del copy.

---

## 5. Mapa de documentos

| Doc | Contenido | Responde a (partes del encargo) |
|---|---|---|
| **00** | Este: índice, principios, glosario | 23, 31, 38 |
| **01** | Revisión crítica: Campayo vs. ciencia vs. hipótesis | 1, 22, 32, 33, 34, 38 |
| **02** | Arquitectura, stack, módulos, estructura de carpetas | 25, 37.1–37.3 |
| **03** | Modelo de datos y almacenamiento local | 15, 18, 29, 37.18 |
| **04** | Algoritmos del motor (RSVP, ORP, grupos, adaptativo, métricas) | 5–12, 15, 16, 24, 37.5–37.10 |
| **05** | Ingesta de texto: PDF, EPUB, TXT, Markdown | 17, 18, 37.13, 37.14 |
| **06** | Comprensión y retención: los cuatro generadores | 13, 14, 37.9, 37.10 |
| **07** | Interfaz, 10 modos, 9 niveles, ejercicios, dashboard, atajos | 3, 4, 11, 12, 19, 21, 25, 26, 28, 30, 37.4, 37.16, 37.17 |
| **08** | Experimentos, transferencia, eye tracking, tests, plan por fases | 20, 27, 35, 36, 37.19, 37.20 |
| **09** | Informes de revisión: primera (13 errores corregidos, huecos H1–H7) y segunda (§7: errores de medida, modelo de datos y configuración; huecos H8–H13) | — |
| **10** | Cuestionario de decisiones: 180 preguntas a/b/c/d | — |
| **11** | Guía de construcción con Claude Code | — |

---

## 6. Glosario (ES / EN / identificador de código)

| Español | English | Código | Definición operativa en esta app |
|---|---|---|---|
| Fijación | Fixation | `Fixation` | Parada visual breve sobre una región del texto durante la cual el lector intenta captar la información disponible en esa zona |
| Sacada | Saccade | `Saccade` | Movimiento balístico del ojo entre dos fijaciones |
| Regresión | Regression | `Regression` | Sacada hacia atrás, a material ya recorrido |
| Grupo / bloque | Chunk | `Chunk` | Conjunto de palabras contiguas presentado como una sola unidad |
| Visión foveal | Foveal vision | — | ~2° centrales, máxima agudeza |
| Visión parafoveal | Parafoveal vision | — | ~2°–5° desde el centro de fijación |
| Visión periférica | Peripheral vision | — | Más allá de ~5° |
| Amplitud perceptiva | Perceptual span | `perceptualSpan` | Región desde la que se extrae información útil en una fijación |
| Posición óptima de visión | Optimal Viewing Position | `OvpStrategy` | Posición dentro de la palabra que optimiza el reconocimiento (fenómeno estudiado) |
| Punto óptimo de reconocimiento | Optimal Recognition Point | `orpIndex` | **Término de interfaz**. La estimación concreta que hace nuestro algoritmo del OVP |
| Presentación serial visual rápida | RSVP | `RsvpEngine` | Presentación secuencial en posición aproximadamente fija |
| Velocidad efectiva | Effective speed | `effectiveWpm` | **Métrica interna** de esta app. Ver doc. 04 §7 |
| Velocidad sostenible | Sustainable speed | `sustainableWpm` | WPM máximo con comprensión predicha ≥ objetivo. Ver doc. 04 §6 |
| Transferencia | Transfer | `TransferTest` | Mejora que se conserva fuera del formato de entrenamiento |

**Nota terminológica.** OVP y ORP no son sinónimos y el proyecto no los trata como tales. *OVP* es el fenómeno descrito en la literatura. *ORP* es cómo llamamos, en la interfaz, a **nuestra estimación** de ese punto. Cuando la app dice "ORP" está diciendo "aquí es donde mi algoritmo cree que conviene anclar la palabra", no "aquí está el óptimo".

---

## 7. Estado de las decisiones (17 de septiembre de 2026)

Ya decidido, en el doc. 10: **nombre** Lectio (§1a) · **paquete** `app.lectio.trainer` (§2a) · **licencia** GPL-3.0 al publicar (§3d) · **minSdk** 26 (§7a) · **solo vertical** (§8a) · **25 módulos con Hilt** (§15a, §16a) · **60 ms** de duración mínima y **900 WPM** de tope (§33b, §34b) · **corpus inicial** de 12 textos × 2 variantes × 6 preguntas (§73b) · **línea base obligatoria** antes de entrenar (§83b, §84d) · **umbrales en escala bruta** (§175a) · **dos experimentos**, B y D (§176d) · **alcance de la v1**: el camino corto 0 → 1 → 2 → 3 → 5 del doc. 08 §8.1 (§166d). El resto se implementa con la recomendación del doc. 10, salvo las 🔴 y 🟠, que se preguntan (§180c).

Lo que sigue abierto:

1. ~~**`SpanishSyllables.isPlausible`** (hueco H6)~~: cerrado el 19-09-2026 con la definición de doc. 04 §1.1, aprobada al abrir la fase 2.
2. **Prioridades personales** (doc. 10 §169 y §170): qué sacrificarías primero si hay que recortar, y qué harías si los experimentos concluyen que nada de esto te sirve. Estos documentos asumen "que la medición sea rigurosa" y "un resultado negativo es válido"; si no fuera así, cambiaría el orden de las fases y el sentido del doc. 08.

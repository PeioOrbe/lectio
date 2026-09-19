# Registro de cambios

Generado a partir de los commits con `scripts/changelog.sh` (docs/10 §165b): no se edita a mano.
Se regenera al cerrar cada fase y al etiquetar una versión.

## Sin publicar

### Funcionalidad

- **core/designsystem:** Atkinson Hyperlegible Next y Mono empaquetadas (6b38b81)
- **engine/tokenizer:** lista de frecuencias del español (P7) (9804ea3)
- **core/database, data/sessions:** las muestras de timing en timing.db, fuera del respaldo en la nube (ab82173)
- **core, domain, data:** campos de la v1 que después no se podrían reconstruir (auditor-datos) (55fb069)
- **feature/settings, app:** ajustes según docs/07 §9 y tema fuera del lector (1e088d9)
- **feature/reader:** bloque de calibración de docs/08 §7 con informe por logcat (c1e574d)
- **app:** navegación al lector y a los ajustes, y orientación fija con targetSdk 36 (3852c44)
- **feature/settings:** ajustes de velocidad, temporización, ORP y apariencia (863cb5d)
- **feature/reader:** lector RSVP con ORP anclado en píxeles, panel, resumen y retomar (41f2386)
- **core, domain, data:** block_segment, orpStrategyId por muestra y lexiconId en el texto (863dfc6)
- **engine:** segmentos de bloque, pausa de párrafo en constante y dificultad sin léxico (e4a416d)
- **feature/home, feature/import:** inicio con la biblioteca y pantalla de pegar texto (cdf8380)
- **data:** biblioteca en ficheros y sesiones en Room, con el cableado de Hilt (8f5e22e)
- **domain:** registros, puertos y casos de uso de la lectura (4837e2f)
- **engine/rsvp:** índice de palabra por ítem (cdacca9)
- **core/database:** esquema v1 con textos, sesiones, bloques, muestras y eventos (0222610)
- **core/datastore:** ajustes en Proto con campos opcionales (f71126f)
- **domain:** del snapshot a los motores y puerto de ajustes (9a141a1)
- **core/model:** SessionConfigSnapshot, UserPreferences y la paleta del lector (fe38ad9)
- **engine/difficulty:** INFLESZ, Fernández Huerta y dificultad compuesta (d429000)
- **engine/scheduling:** línea temporal por instantes, reloj de bloque y registro del timing (e52c0e8)
- **engine/orp:** las cinco estrategias, A/B por frases y anclaje en píxeles (aa1a82c)
- **engine/rsvp:** duraciones constante y natural, pausas como ítems y renormalización (d3ecc24)
- **engine/tokenizer:** tokenizador español, sílabas y perfil de lengua (bc1bd51)
- **core/designsystem:** un ancla ORP por tema y SessionConfigSnapshot la congela (4867187)
- **app:** Application, MainActivity y navegación vacía con rutas tipadas (5778bb0)
- **core/i18n:** cadenas ES/EN, ForbiddenClaimsTest y test de traducciones (5e8bdd3)
- **core/designsystem:** tema base con las paletas de docs/07 §1.1 (594667b)
- **build:** convention plugins, 19 módulos y guardas de docs/02 §6 (aab1c5f)

### Correcciones

- lo que encontró la revisión de la especificación al cerrar la fase 1 (cb5f1d4)
- **core/i18n:** revisión de honestidad del cierre de la fase 1 (970261a)
- **feature/reader, engine/scheduling:** cada ítem se dibuja en el fotograma que lo registra (354bad5)
- **feature/settings:** no ofrecer una fuente que no está empaquetada (6b9686b)
- **feature/reader:** calibración sin rearranque, cuenta atrás en el ancla y herramienta de análisis (9e620cd)
- **feature/reader:** tope, paso y vibración se leen del snapshot congelado (b7e38b7)
- **feature/reader:** diálogos que paran el bucle, punto de guardado en segundo plano, retomar con el snapshot congelado (3606ea3)
- **core, domain:** WPM nominal ponderado por segmento, retomar sin contar dos veces, ajustes coherentes (8e3893a)
- **engine:** pausa real del reloj, tramo pendiente, A/B con generador propio y proporciones sin cifras (f3a6082)
- **core/i18n:** ForbiddenClaimsTest cubre las ocho frases de docs/00 §4, en ES y EN (198118f)
- **ci:** ejecutar checkPresentationTiming, que no cuelga de nada que el CI lance (b51313d)

### Tests

- **feature/home, feature/import:** capturas de Roborazzi de inicio y de pegar texto (34fba77)

### Documentación

- las decisiones de la fase 1 pasan a la especificación (bcf2029)
- sin grabación a cámara lenta, por decisión del usuario (c37b8a4)
- descargas hechas, P7 cerrado y cómo analizar la grabación (30522eb)
- guía de lo pendiente de tu parte y estado tras timing.db y la prueba en el emulador (4a6d873)
- estado de la fase 1 tras el lector, los ajustes y las correcciones del plan (6a18c52)
- estado de la fase 1 en CLAUDE.md (195e8f5)
- **10:** las cinco ✅ que estaban bajo el título de la sección siguiente vuelven a su pregunta (2ac7778)
- decisión del ancla y requisitos de compilación en CLAUDE.md (2956e19)
- CHANGELOG al cierre de la fase 0 (0aff2c1)
- cierre de la fase 0; siguiente, la fase 1 (lector) (9ddf14c)
- la app arranca en el emulador; Android Studio Quail 4 para AGP 9.4 (1d5c7f9)
- remoto configurado y CI en verde en GitHub (295ed94)
- estado de la fase 0 tras la tarea 10 (842260a)
- CHANGELOG generado hasta la tarea 10 de la fase 0 (2a249c5)
- README y generador del CHANGELOG (docs/10 §164b y §165b) (94bebb0)
- estado de la fase 0 tras las tareas 1-9 y comandos reales (cf42f4c)
- estado de la fase 0 y decisiones §154b y §156b (88e25c4)
- especificación completa de Lectio Trainer y contexto de Claude Code (04f3aab)

### Build

- semilla fija de kotest en los motores y motor vintage de JUnit 4 (53e236a)
- el daemon de Gradle corre sobre Java 21 (gradle-daemon-jvm.properties) (4a9dfb3)

### Integración continua

- workflow de GitHub Actions en JVM y Dependabot (d14a40d)

### Mantenimiento

- **claude:** memoria del revisor-motor (d483a70)
- **build:** quitar del catálogo las entradas de JUnit 5 que no usaba nadie (3aca5be)
- **build:** catálogo de versiones (docs/10 §20d) (614cc10)
- **build:** wrapper de Gradle 9.7.1 y base del proyecto (355343e)
- **claude:** skills, subagentes, hooks y permisos del doc. 11 (90fc5ed)

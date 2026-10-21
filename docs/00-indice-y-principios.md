# 00 — Índice, principios y decisiones del proyecto

> **Nombre:** Lectio (doc. 10 §1a; el nombre de trabajo era «Lectio Trainer»)
> **Qué es:** el cuaderno personal de entrenamiento de un solo usuario, con dos instrumentos de medida dentro: la lectura y, desde la fase 12, la fuerza (§1)
> **Plataforma:** Android nativo · Kotlin + Jetpack Compose; el análisis de la fuerza lo hace un servicio en Python en el PC del usuario (`pc/fuerza/`, desde la capa B de la fase 12)
> **Estado:** en desarrollo, con código desde la fase 0. En `main` están las fases 0–9, la auditoría posterior a la 9 y la instalación en el móvil; la 11 y la 12 van en paralelo, cada una en su rama, y la 10 sigue sin empezar. El estado de cada fase, en doc. 08 §8
> **Última revisión:** 16 de octubre de 2026

---

## 1. Qué es esto

Lectio es **el cuaderno personal de entrenamiento de un solo usuario** y, a la vez, **un instrumento de medida sobre ese único sujeto (N=1)**. Dentro hay, por ahora, dos instrumentos —**la lectura** y **la fuerza**— y un solo método:

- **Medir, no prometer.** La app cuenta lo que pasó; no anuncia lo que va a pasar ni da por hecho ningún beneficio (§4, P5).
- **Congelar la configuración de cada sesión.** Lo que decide un resultado se guarda con la sesión al empezar, y un ajuste que cambia después no cambia lo ya medido (P3; regla 6 de `CLAUDE.md`).
- **No mostrar nada que no se haya medido.** Lo que falta se dice —«sin medir»— y no se rellena (P1).

Lo que une a los dos instrumentos es el método, no el tema, y por eso no comparten datos: lo que registra uno no toca nada del otro (§1.2). El nombre se queda (encargo de la fase 12, §1 y §2, 16-10-2026).

### 1.1 La lectura: un entrenador, no un lector rápido

Un **entrenador** de lectura, no un lector rápido. La diferencia es medible y define todo el instrumento:

| Un lector rápido | Un entrenador (esto) |
|---|---|
| Muestra palabras deprisa | Mide si entiendes lo que muestra |
| Maximiza WPM | Busca tu punto de equilibrio velocidad/comprensión/fatiga |
| El número sube y ya está | El número solo cuenta si la comprensión aguanta |
| No sabe si sirve | Está construido para averiguar si sirve **para ti** |

Como instrumento de medida, obliga a decisiones técnicas que un lector RSVP normal no necesita: registrar los tiempos de presentación reales, guardar qué algoritmo se usó en cada sesión, contrapesar condiciones, y poder exportar los datos crudos.

### 1.2 La fuerza: un registro, no un entrenador

La fase 12, abierta el 16-10-2026, añade **el registro por cámara de una sesión de fuerza**: press de banca, sentadilla y dominadas en el rack de casa del usuario, que entrena siempre solo. La tableta, fija en un trípode y de frente, graba con la cámara frontal; el PC del usuario, por la red local y en directo, detecta el ejercicio, las series, las repeticiones, la carga por el grosor de los discos (desde la capa C2a; el encargo la leía por su color) y los descansos; la tableta pita en cada repetición, enseña en grande el resultado de cada serie con el descanso corriendo, pregunta en el descanso lo dudoso y guarda el registro. Al terminar, el PC conserva un clip por serie y el vídeo entero se borra. Sin PC o sin Wi-Fi, la tableta solo graba, y la sesión se analiza al reconectar. Se construye por capas (encargo §4), y su ficha, como la de cada fase, va a doc. 08 §8.

| Un entrenador | Este registro (esto) |
|---|---|
| Propone un programa, cargas y descansos | No propone nada: el programa es libre, no se apunta nada antes de grabar y el detector descubre lo que se hizo |
| Corrige la técnica | No la juzga: mide lo que un plano frontal fijo deja medir y dice «sin medir» en lo demás |
| Promete resultados | No promete nada (§4) |

Cuenta, cronometra y mide. **Toda subida y bajada es una rep**, y el rango completo es un atributo de cada una, no una condición para contarla: una serie dice «5 reps, 4 completas» solo si se midió el rango de las cinco. Lo dudoso se pregunta en el descanso, con un toque, y lo que nadie confirma queda «sin confirmar» y no entra en ningún total. Empezar y parar son siempre a mano: un toque para grabar y otro para parar.

Como instrumento de medida, obliga a decisiones que un contador de repeticiones no necesita: guardar cada evento con el instante del vídeo y no con la hora a la que llegó por la red, separar lo que detectó la máquina de lo que confirmó o corrigió el usuario, congelar los umbrales con que se decidió cada cosa, y decir «sin medir» donde un plano frontal no ve. La profundidad de la sentadilla y la barra al pecho en la banca nacen así, «sin medir», y solo se miden si las sesiones reales demuestran que se leen.

**Sus datos no tocan nada de la lectura**: ni el adaptativo, ni los niveles, ni el calendario de transferencia, ni las sondas. Viven solo en la tableta, en su propia base (`strength.db`, G701); el móvil del usuario no guarda nada del gimnasio, y el PC no guarda ningún registro, solo los clips.

Fuera, a propósito, entre otras cosas (encargo de la fase 12, §7): programas, recomendaciones de carga o de descanso y cualquier corrección de técnica; otros ejercicios, lastre en las dominadas o más de una persona en el plano; voz; un segundo encuadre o el plano lateral; empezar o parar solos; cualquier nube o cuenta; y el 1RM medido.

---

## 2. Decisiones ya tomadas

| Decisión | Elección | Motivo |
|---|---|---|
| Plataforma | Android nativo | Es el objetivo declarado |
| Lenguaje | Kotlin 2.x | Estándar en Android; los motores son Kotlin puro y se pueden testear en JVM sin emulador |
| UI | Jetpack Compose + Material 3 | `withFrameNanos` da control de fotograma a fotograma, imprescindible para que el timing RSVP sea honesto; `TextMeasurer` permite anclar el ORP con precisión de píxel |
| Datos | Room + DataStore, 100 % en el dispositivo | Sin cuentas, sin servidor, sin telemetría. Fuera del dispositivo donde corre la app, el único aparato que interviene es el PC del usuario, en su propia red local, que **procesa** —las preguntas del libro con Ollama (fase 9, doc. 06 §4) y el vídeo de la fuerza (fase 12)— y no guarda ningún registro: del gimnasio, solo los clips |
| PDF | Procesado en local | Requisito del proyecto |
| Preguntas de comprensión | Cuatro generadores enchufables (corpus curado, heurístico local, LLM remoto opcional, LLM on-device) | Ver documento 06. Desde la fase 9, el remoto es el modelo del PC del usuario con Ollama, y el de dentro del dispositivo se descartó (doc. 10 §149c) |
| Idioma | Documentación en español · interfaz ES/EN desde el día uno | Identificadores de código en inglés |
| Licencia | **Sin licencia mientras el repositorio sea privado; GPL-3.0 al publicar** (doc. 10 §3d) | Mientras nadie más reciba el código no hace falta licencia. Al publicar, la GPL-3.0 mantiene el requisito de código abierto del encargo |
| Distribución | **APK en GitHub Releases durante el desarrollo; Google Play al publicar** (doc. 10 §4d y §163). En el móvil del usuario, la compilación de publicación **firmada con la clave propia de Lectio**, instalada por USB con `scripts/movil/instalar.sh` (doc. 02 §7) | Play pide cuenta de desarrollador, ficha, formulario de datos y política de privacidad; esta última es trivial porque la app no recoge nada. Como único titular puedes publicar tu propio binario aunque el código sea GPL. F-Droid queda como añadido posible. La clave es lo que decide si la app del móvil se puede actualizar sin borrar sus datos: `instalar.sh` nunca desinstala ni baja de versión, y al publicar hay que subir esa misma clave a Play App Signing, no una que genere Google (07-10-2026) |
| minSdk | **26** (Android 8.0) (doc. 10 §7a) | `java.time`, fuentes descargables, `PdfRenderer` estable |
| Módulos y DI | **Los ~25 módulos del doc. 02 §3 con Hilt** (doc. 10 §15a y §16a) | Límites duros desde el principio; la fase 0 es más larga a cambio. El árbol de doc. 02 §3 tiene más de los ~25 de la pregunta: cuántos son y en qué fase nace cada uno lo lleva ese apartado |
| **Instrumentos** | **Dos en la misma app: la lectura y la fuerza** (fase 12, 16-10-2026). El nombre se queda | Decisión del usuario: Lectio pasa a ser su app de entrenamiento —lectura, fuerza y lo que venga— (encargo de la fase 12, §2). Lo que comparten los instrumentos es el método (§1), no los datos ni los ajustes |
| **Fase 12** | **En paralelo con la 11** (G700): sale de `origin/main` en su rama, y lo único que las une —la entrada «Fuerza» del inicio y su ruta— va en su última capa, la G (G707). Hasta entonces, a la sección se llega solo en Lectio dev, por un enlace profundo y un acceso directo (G704), y la tableta recibe solo Lectio dev, con `adb install -r` (G705) | Nada de lo que trae la 11 lo usa la fuerza, ni al revés. Si las dos ramas instalaran la de publicación en el mismo aparato, cada una bloquearía a la otra, porque `instalar.sh` exige un commit que contenga la última `movil-vN` (G559) |
| **Datos de la fuerza** | **`strength.db`, una base propia, solo en la tableta**: nace en su v1 con su `1.json` en git, y cada cambio posterior lleva su `Migration` y su test (G701; regla 3). Sus ajustes van en `StrengthSettings`, con su propio fichero de DataStore, y lo que cada sesión congela, en `StrengthConfigSnapshot`: una excepción declarada a la convención de `CLAUDE.md`, con el mismo par de ajuste y congelado que ella pide (G702) | Ninguna tabla de la fuerza nombra una de la lectura, así que nada cruza las dos bases, y separadas no chocan con la v12 de `lectio.db` ni con los campos de `UserSettings` que estrena la 11. Al revés que `timing.db`, entra entera en Auto Backup: es pequeña y no hay otra copia de ella |
| **Análisis de la fuerza** | **Un servicio en el PC del usuario**, en Python 3.13 y en este repositorio (`pc/fuerza/`): recibe el vídeo en directo por un puerto de la red local, como Ollama, y lo analiza con **un solo detector**, el mismo para el directo y para el fichero que se sube después. Sin PC o sin Wi-Fi, la tableta **solo graba**, y se analiza al reconectar (encargo §2 y §3) | Decisión del usuario: el PC, que tiene GPU NVIDIA dedicada y que enciende antes de entrenar. Un solo detector hace que «sin PC, solo graba» no sea un segundo camino de análisis. «Seguro» quiere decir red local y nada más, un token al emparejar y nada escuchando en la tableta, que es la que conecta |
| **Red** | `INTERNET` y `usesCleartextTraffic` solo pueden venir de `:qgen:remote` (fase 9) y de `:data:strength-remote` (fase 12), y ningún otro `src/main` abre conexiones. `http`, solo hacia la red local: lo comprueba `RemoteEndpoint`, en `:core:model`, antes de cada conexión (G708) | La regla 7 cambia de letra, no de espíritu: el permiso sigue teniendo origen vigilado (`NetworkPermissionOriginTest`), ahora con dos nombres, que `CLAUDE.md` escribe en la capa G (G706) |
| **Cámara** | La **frontal** de la tableta del usuario (una Galaxy Tab S10 FE+), fija en un trípode, de frente, con **un solo encuadre** y a batería, en sesiones de 30 a 45 min. CameraX, en `:data:strength`, que es el único módulo del que puede venir `CAMERA`, con su guarda en `:app` como la de `INTERNET` (encargo §2 y §3) | La frontal deja la pantalla mirando al usuario, que es donde salen el recuento, el descanso y las preguntas. El módulo de captura no se ata a la fuerza más de lo necesario: la fase 10, la de la mirada, lo reutilizará |
| **El vídeo y los clips** | **El vídeo entero se borra** cuando el registro es definitivo —en la tableta, cuando además su subida, si hizo falta, está confirmada—, y **un clip por serie se queda en el PC**, en una carpeta del usuario: la tableta guarda su nombre y su hash, y se lo pide al PC cuando lo enseña (encargo §2 y §3) | Decisión del usuario. Nunca se borra una grabación cuyo registro no sea definitivo, y el vídeo del usuario no entra nunca en el repositorio, ni como fixture ni como captura (encargo §8) |

---

## 3. Los cinco principios no negociables

Hablan de **medir sobre un solo usuario**, no de leer: valen igual para los dos instrumentos. Cada uno se dice primero en general y después lo que exige en la lectura y en la fuerza.

**P1 — Un número sin lo que lo valida no cuenta.**
Ningún **resultado** —resúmenes, estadísticas, gráficos, informes, notificaciones— enseña un número sin lo que permite leerlo: la condición que lo valida, de dónde sale, o el aviso de que esa parte no se midió. «Sin medir» es una respuesta y se escribe: no es un cero, ni un hueco, ni un valor adivinado, y en los datos exportados es una celda vacía (doc. 03 §5). Una consigna, un control o un ajuste no son un resultado, y pueden verse solos.

**En la lectura, la velocidad sin comprensión no cuenta.** Ningún **resultado** muestra un WPM aislado: ni resúmenes, ni estadísticas, ni gráficos, ni informes, ni notificaciones. Siempre va acompañado de la comprensión de esa sesión o del aviso "sin medir". Una sesión en la que sube el WPM y baja la comprensión se marca en rojo, no en verde.

El WPM objetivo o en curso que aparece en el lector, en los controles y en los ajustes no es un resultado, sino una consigna, y puede mostrarse solo (doc. 10 §179, decidido: a). Desde la fase 8, durante los bloques de un experimento el WPM del lector se oculta (§179c): ver la velocidad mientras se mide es una fuente de expectativa.

**En la fuerza, una carga o unas reps sin su origen no cuentan.** Ninguna carga, ningún número de reps y ningún tonelaje se muestra como resultado sin su origen: detectado por el detector con una confianza que pasó el umbral, confirmado o corregido por el usuario, o «sin medir». Lo dudoso que nadie confirmó queda «sin confirmar» y **no entra en ningún total ni gráfico**, y una serie dudosa no se pinta igual que una confirmada. Un tonelaje con una carga «sin medir» dentro —o con unas dominadas sin peso corporal vigente, cuya carga dice «sin introducir»— dice **«incompleto»**, no un número menor. «4 completas» solo se dice si se midió el rango de todas las reps de la serie y esas reps son las que la serie cuenta: una serie corregida de 5 a 6 no dice cuántas de las seis fueron completas. Y una estimación dice siempre que lo es: el **1RM** va con «estimado» y su fórmula guardada, y nunca se presenta como una medida.

Lo que la pantalla grande lleva contado mientras dura una serie es el recuento en curso, como el WPM en curso del lector: no es un resultado (G726). El de la serie sale al cerrarla, con su origen, y lo dudoso se pregunta en ese mismo descanso.

**P2 — Cada afirmación lleva su etiqueta.**
Todo texto explicativo dentro de la app se clasifica en una de tres categorías, con un indicador visual distinto:

- 🟩 **EVIDENCIA** — hallazgo replicado en la literatura revisada por pares. Lleva referencia consultable.
- 🟨 **PROPUESTA DE CAMPAYO** — afirmación del método, presentada como tal. No se presenta como validada.
- 🟦 **HIPÓTESIS DE ESTA APP** — algo que creemos y que el propio usuario va a comprobar con sus datos.

Una cifra puesta a mano sin un estudio detrás es 🟦 aunque suene técnica, y se dice. El documento 01 aplica esta clasificación a cada característica del proyecto.

**En la lectura**, la 🟨 es la del método de Campayo, y doc. 01 §2 contrasta, característica por característica, lo que propone con lo que dice la literatura.

**En la fuerza** no hay método de autor que etiquetar con 🟨: el registro no sigue el de nadie. Lo que no es evidencia es 🟦: la fórmula de Epley con que se estima el 1RM, la pausa de 15 s que cierra una serie, los tres umbrales de confianza —uno por detector: ejercicio, reps y carga— por debajo de los cuales un valor es dudoso (G720), el tope de tres preguntas en los descansos, los siete días que vale un peso corporal apuntado, y las demás cifras que el encargo pone a mano para arrancar, en doc. 01 §2.20 (G703). Toda cifra de técnica es 🟦 sin excepción, porque no hay más verdad de referencia que el ojo del usuario sobre el clip. Y hasta que existan las primeras sesiones reales, toda cifra del detector es una suposición (encargo §9).

**P3 — El instrumento se mide a sí mismo.**
Si la app afirma haber medido algo, tiene que poder demostrar cómo: qué se pidió y qué pasó de verdad, con qué configuración —congelada al empezar la sesión, porque un ajuste que cambia a mitad no puede cambiar lo que ya se midió (regla 6)— y con qué error propio. Lo que el instrumento no hizo bien se marca y se guarda con su motivo: no se esconde ni se borra.

**En la lectura.** Si la app afirma haber presentado a 600 WPM, debe poder demostrarlo. Los tiempos de presentación reales (no los pedidos) se registran y se comparan con los nominales. Una sesión cuyo *jitter* supera el umbral se marca como no válida para análisis. La configuración de cada sesión se congela en `SessionConfigSnapshot`, y el timing se verifica en cada dispositivo nuevo (doc. 08 §7).

**En la fuerza.** Cada evento del detector lleva el **instante del vídeo** —el `presentationTimeUs` del fotograma en que ocurrió menos el del primero de la grabación, el mismo origen en el directo, en el fichero y en la base (G719), que la tableta ancla a `System.nanoTime` al empezar a grabar— y su **confianza**; nunca la hora de llegada por la red, que depende de la Wi-Fi y no de lo que se hizo. La hora de pared solo fecha la sesión y las respuestas (`startedAt`, `endedAt`, `answeredAt`), nunca un instante del entrenamiento. La sesión **congela** en `StrengthConfigSnapshot` lo que decide su resultado —la pausa que cierra una serie, la definición de rep, los umbrales de duda, el inventario de discos con sus medidas, el peso de la barra y lo que de verdad dio la cámara (G721)— y guarda qué análisis dio sus series: el servicio y sus modelos, y el hash de sus umbrales (G722). **El PC solo detecta**: la tableta cierra las series, decide qué es dudoso y calcula la carga, así que cada regla tiene un dueño y los números congelados son los que decidieron (G723). Lo detectado se guarda aparte de lo confirmado o corregido, y cada pregunta, con su respuesta, en `strength_doubt` —también cuando el usuario confirma o corrige sin que se le pregunte: toda intervención suya deja su fila (G714)—: el criterio de la fase —en diez sesiones seguidas, como mucho una rep mal por sesión antes de la corrección y ninguna carga mal leída entre las que el detector dio por seguras— **se mide desde esa tabla y desde el origen de cada carga, no de memoria**. Una sesión con más dudas que el tope queda marcada «poco fiable». El registro definitivo sale de una sola pasada: si el directo tuvo huecos, la pasada del fichero lo sustituye entero. Y lo que el método impone se dice en vez de disimularse: el pitido de fin de serie suena cuando la pausa ha pasado, no en la última rep.

**P4 — Los datos son del usuario y son exportables.**
CSV y JSON completos, incluido el esquema. Si el usuario quiere analizar sus sesiones en R o Python, puede. Sin esto, el punto 35 del encargo ("investigación personal") es una promesa vacía. Lo que no viaja se dice, para que nadie lo dé por incluido.

**En la lectura.** El volcado completo lleva `lectio.db` y `timing.db`, cada una con su versión de esquema, y el paquete de investigación, sus CSV con el diccionario de variables y el `schema.json` (doc. 03 §5). No viajan los cuerpos de los textos propios, que se reponen reimportando el documento.

**En la fuerza.** `strength.db` entra en el volcado completo —con su versión de esquema junto a las de las otras dos bases—, en la restauración y en el paquete de investigación, con su diccionario, y viaja entera en Auto Backup (G701). Un volcado de antes de la fase 12, sin nada de la fuerza, se sigue restaurando. No viajan el vídeo, que se borra cuando el registro es definitivo, ni los clips, que se quedan en el PC del usuario, en una carpeta suya: la tableta guarda su nombre y su hash y se los pide al PC, y sin él dice «el PC no responde», no «no hay clip».

**P5 — Mejorar dentro de la app no es mejorar.**
Que un número suba dentro del formato en que se mide no dice nada de lo que pasa fuera de él. Cada instrumento dice cuál es su criterio de éxito, y la app no da por bueno ni anuncia un progreso que no mide.

**En la lectura.** El éxito se define fuera: en texto convencional, en textos nuevos, al día siguiente. El sistema de transferencia (documento 08) no es un extra, es el criterio de éxito.

**En la fuerza.** La app **no juzga el progreso ni la técnica**: no dice si vas mejor o peor ni si te mueves bien. Enseña lo que midió y lo que no; lo que eso diga del entrenamiento lo lee el usuario en sus datos, y la técnica la juzga él sobre el clip, que es la única referencia que hay. Su criterio de éxito no es que el usuario gane fuerza —eso ni lo causa ni lo mide—, sino que **el registro sea fiel**: el criterio de la fase (encargo §5, que va a doc. 08 §8), dicho en P3.

---

## 4. Lo que esta aplicación NO va a afirmar

Lista literal de frases prohibidas en la interfaz, la documentación y los textos de ayuda.

**De la lectura:**

- ❌ "Vas a leer 1.000 palabras por minuto con plena comprensión."
- ❌ "El entrenamiento amplía tu campo visual." *(se dice: mejora tu capacidad de **aprovechar** información fuera del centro de fijación)*
- ❌ "La lectura fotográfica captura la página como una imagen."
- ❌ "El ORP es la posición óptima de la palabra." *(se dice: es **una estimación** de esa posición)*
- ❌ "Eliminar los movimientos oculares mejora la lectura."
- ❌ "El método de Campayo está demostrado científicamente."
- ❌ "Ramón Campayo lee a X palabras por minuto." *(si se cita, se etiqueta como autoinforme no verificado de manera independiente)*
- ❌ "RSVP es más rápido que leer normal." *(la evidencia disponible no lo sostiene — ver doc. 01)*

**De la fuerza** (fase 12):

- ❌ "Ganarás fuerza.", ni ninguna otra promesa de resultado: "Serás más fuerte.", "Te harás más fuerte." *(se dice lo que se registró; lo que eso diga de tu fuerza lo lees tú en tus datos)*
- ❌ "Quema X calorías." / "Sirve para quemar grasa." *(la cámara no mide el gasto de energía, y la app no lo estima)*
- ❌ "La carga óptima es de X kg." / "El descanso óptimo es de dos minutos." / "Este es tu programa óptimo." *(la app no propone cargas, descansos ni programas: enseña los que se usaron)*
- ❌ "Tu técnica mejora." *(se dice lo que se midió de cada rep —el tempo, la velocidad de la barra, si llegó arriba— y «sin medir» donde el plano frontal no deja verlo; la técnica la juzga el usuario sobre el clip)*
- ❌ "Deberías subir a 100 kg." / "Añade 5 kg.", ni ningún otro consejo de carga, tampoco en negativo *(la carga la elige el usuario; la app la lee)*
- ❌ "El 1RM es tu máximo.", ni un 1RM presentado como una medida *(se dice: «1RM estimado», con su fórmula —Epley, 🟦—; el 1RM medido está fuera de la fase 12)*

Estas frases se controlan con un test automático (`ForbiddenClaimsTest`) que recorre los recursos de cadenas buscando patrones prohibidos. Sí: un test unitario sobre la honestidad del copy. Recorre también los textos del corpus curado, que viajan en el APK, y vigila además la garantía de mejora que prohíbe doc. 08 §6.2. Cada frase tiene su patrón en español y en inglés, y los avisos que **niegan** una afirmación prohibida —«No amplían tu campo visual», «No promete que ganes fuerza», «Lectio no te dice qué carga usar»— no lo disparan, porque son obligatorios. El hook `check-claims.sh` hace una primera pasada solo en español al escribir las cadenas; el juez es el test.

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
| **08** | Experimentos, transferencia, eye tracking, tests, plan por fases, y en su §8 la ficha de cada fase con su criterio de aceptación | 20, 27, 35, 36, 37.19, 37.20 |
| **09** | Informes de revisión: primera (13 errores corregidos, huecos H1–H7) y segunda (§7: errores de medida, modelo de datos y configuración; huecos H8–H14); y, desde su §8, las decisiones que tomó el código de cada fase: §8 la 1 … §16 la 9, §17 la auditoría, §18 la instalación en el móvil, §19 la 11 —en su rama hasta la capa G de la 12— y §20 la 12 | — |
| **10** | Cuestionario de decisiones: 180 preguntas a/b/c/d; las de la fase 12, desde la §200 (G703) | — |
| **11** | Guía de construcción con Claude Code | — |

**Dónde vive la fuerza.** No tiene documento propio: va en secciones nuevas de los de siempre, cada una escrita con la capa que la implementa (encargo §4). Su numeración es **provisional hasta la capa G**, que trae la fase 11 a la rama y la deja definitiva (G703).

| Dónde | Qué | Encargo de la fase 12 |
|---|---|---|
| `docs/encargos/fase-12-fuerza.md` | El encargo: lo que decidió el usuario, las capas, el criterio y lo que no se cerró | — |
| doc. 07 §11 | La interfaz: empezar, la sesión en curso, lo dudoso en el descanso, el registro, el peso corporal, los discos y sus medidas, «Las cargas de hoy» y el panel | §2, §3 «Pantallas» |
| doc. 03 §7 | Los datos: `strength.db`, sus tablas, su congelado, el volcado, el paquete de investigación y el respaldo | §3 «Datos» |
| doc. 04 §9 | Qué es una rep, una serie, un descanso, una carga y una duda, y las reglas de `:engine:strength` | §2, §3 «El detector» |
| doc. 02 §8 | El servicio del PC y el enlace: el puerto, el token, el protocolo y la pasada única | §3 «El servicio del PC y el enlace» |
| doc. 01 §2.20 | Las cifras 🟦 puestas a mano para arrancar | §9 |
| doc. 08 §8 | La ficha de la fase, con su criterio de aceptación | §4, §5 |
| doc. 09 §20 | Las decisiones, de G700 en adelante | §3 |
| doc. 10, desde la §200 | Las decisiones del usuario con su ✅: en su pregunta si la tiene y, si no, como pregunta nueva | §2 |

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

**De la fuerza** (fase 12; la definición que manda es la de doc. 04 §9, y los registros están en `core/model/…/StrengthRecords.kt`):

| Español | English | Código | Definición operativa en esta app |
|---|---|---|---|
| Sesión de fuerza | Strength session | `StrengthSessionRecord` (`strength_session`) | De un toque en «Grabar» a otro en «Parar», siempre a mano. Tiene un vídeo, y sus instantes son los del vídeo —el `presentationTimeUs` de cada fotograma desde el primero de la grabación (G719)—, nunca la hora de llegada por la red; la hora de pared solo fecha su comienzo y su final (`startedAt`, `endedAt`) y las respuestas del usuario. Congela lo que decide su resultado en `StrengthConfigSnapshot` |
| Serie | Set | `StrengthSetRecord` (`strength_set`) | Reps consecutivas separadas por menos de la pausa que cierra una serie (15 s 🟦, congelada en la sesión); una pausa igual o mayor la cierra, y por eso una serie se sabe cerrada cuando la pausa ha pasado, no en su última rep. Una serie con la barra sola es una serie de 20 kg |
| Rep (repetición) | Rep (repetition) | `StrengthRepRecord` (`strength_rep`) | Un ciclo de bajada y subida de la barra (banca y sentadilla) o del cuerpo (dominadas) sobre la trayectoria vertical, con tres instantes: inicio, giro y fin. **Toda rep cuenta**: llegar abajo y llegar arriba (`bottomReached`, `topReached`) son atributos, nulos cuando no se pueden medir. «Completa» es que los dos se midieron y se cumplieron, y no se guarda: se deriva. La definición es `rep_v1` (`StrengthDefinitions.REP_V1`) |
| Descanso | Rest | — (se deriva) | Del fin de la última rep de una serie al inicio de la primera de la siguiente; cambiar discos y salir del plano están dentro. **No se guarda**: sale de dos series consecutivas, y guardarlo sería guardar dos veces lo mismo (G309) |
| Carga | Load | `loadKg`, `LoadOrigin` | La barra más dos veces lo que lleva un lado, con los dos lados iguales (siempre simétrica); la barra sola es la barra, 20 kg. Se lee con la barra quieta en los soportes antes de la primera rep, **por el grosor de los discos**: el ancho del canto de cada pila, con el diámetro común de los discos como regla, frente a los grosores que el usuario midió una vez (desde la capa C2a; hasta entonces el diseño la leía por el color, con una tarjeta de referencia, doc. 09 G796). Lleva su origen: detectada, confirmada, corregida, sin medir (`LoadOrigin.UNMEASURED`) o **arrastrada** (`LoadOrigin.CARRIED`), la de la serie de barra anterior cuando el PC dice que los discos no cambiaron; en las dominadas, el peso corporal vigente (`LoadOrigin.BODY_WEIGHT`), que no se guarda en la serie |
| Tonelaje | Tonnage | — (se deriva) | La suma, serie a serie, de la carga por las reps, solo de las series que cuentan. Con una carga sin medir dentro es «incompleto», no un número menor (P1) |
| 1RM estimado | Estimated 1RM | `oneRmFormulaId` (`StrengthDefinitions.EPLEY_V1`) | La carga que se podría levantar una sola vez, **estimada** con una fórmula a partir de una serie de varias reps (Epley 🟦), con la fórmula guardada. Nunca una medida: el 1RM no se mide |
| Dudoso / duda | Doubtful / doubt | `StrengthDoubtRecord` (`strength_doubt`), `DoubtKind` | Un valor del detector —reps, carga o ejercicio— cuya confianza queda por debajo de su umbral congelado 🟦 (uno por detector, G720), o uno que el usuario abre para corregirlo o confirmarlo sin que se le pregunte. Se pregunta en el descanso siguiente; las que pasan del tope de la sesión 🟦, al terminar, y la sesión queda «poco fiable». Cada pregunta se guarda con su respuesta, y de ahí se mide el criterio de la fase |
| Sin confirmar | Unconfirmed | `FieldOrigin.UNCONFIRMED` | Lo dudoso que nadie contestó. No entra en ningún total ni gráfico (P1) |
| Sin medir | Not measured | `null`, nunca `0`; `LoadOrigin.UNMEASURED` | Lo que no se midió, dicho con esas palabras. En la lectura, la comprensión de una sesión sin preguntas que puntúen (P1); en la fuerza, una carga que no se pudo leer ni se confirmó —la serie cuenta sus reps igual— y un atributo que el plano frontal no deja ver. Nunca un cero ni un valor adivinado |

**Nota terminológica.** OVP y ORP no son sinónimos y el proyecto no los trata como tales. *OVP* es el fenómeno descrito en la literatura. *ORP* es cómo llamamos, en la interfaz, a **nuestra estimación** de ese punto. Cuando la app dice "ORP" está diciendo "aquí es donde mi algoritmo cree que conviene anclar la palabra", no "aquí está el óptimo".

**«Sesión», a secas, es la de lectura.** En el código y en estos documentos, `session` es una sesión de lectura, con sus pasos y sus fragmentos (doc. 03 §2.3); la de fuerza se dice siempre entera, «sesión de fuerza», y vive en otra base. «Rep» y «repetición» son lo mismo; el encargo de la fase 12 usa la forma corta, que es la del gimnasio.

---

## 7. Estado de las decisiones

**Al 17 de septiembre de 2026.** Ya decidido, en el doc. 10: **nombre** Lectio (§1a) · **paquete** `app.lectio.trainer` (§2a) · **licencia** GPL-3.0 al publicar (§3d) · **minSdk** 26 (§7a) · **solo vertical** (§8a) · **25 módulos con Hilt** (§15a, §16a) · **60 ms** de duración mínima y **900 WPM** de tope (§33b, §34b) · **corpus inicial** de 12 textos × 2 variantes × 6 preguntas (§73b) · **línea base obligatoria** antes de entrenar (§83b, §84d) · **umbrales en escala bruta** (§175a) · **dos experimentos**, B y D (§176d) · **alcance de la v1**: el camino corto 0 → 1 → 2 → 3 → 5 del doc. 08 §8.1 (§166d). El resto se implementa con la recomendación del doc. 10, salvo las 🔴 y 🟠, que se preguntan (§180c).

**Al 16 de octubre de 2026: la fase 12, en paralelo con la 11** (G700). Lectio pasa a tener dos instrumentos, la lectura y la fuerza (§1). Lo que el usuario decidió al encargar la fase —dónde vive, qué se registra, la escena, la cámara, los discos, quién analiza, qué se ve y se oye en vivo, lo dudoso, dónde van los datos, qué es una rep, una serie y un descanso, el vídeo, el panel y el criterio— está en el encargo (§2) y va a doc. 10 con su ✅: a su pregunta si la tiene y, si no, como pregunta nueva desde la §200. Lo que se sigue de ahí, de G700 en adelante en doc. 09 §20. La numeración de la fase —módulos del 46 en adelante, secciones nuevas, decisiones y preguntas— es provisional hasta su capa G (G703).

Lo que sigue abierto:

1. ~~**`SpanishSyllables.isPlausible`** (hueco H6)~~: cerrado el 19-09-2026 con la definición de doc. 04 §1.1, aprobada al abrir la fase 2.
2. **Prioridades personales** (doc. 10 §169 y §170): qué sacrificarías primero si hay que recortar, y qué harías si los experimentos concluyen que nada de esto te sirve. Estos documentos asumen "que la medición sea rigurosa" y "un resultado negativo es válido"; si no fuera así, cambiaría el orden de las fases y el sentido del doc. 08.
3. **Si entrenar mientras se desarrolla cuenta** (doc. 10 §168): sin responder. Lo fijado es que las sesiones de la fase 1 se guardan con `plannedBy = FREE` y no cuentan para niveles ni series.
4. **H14** (doc. 09 §7.5): quien revisa un ítem del corpus es quien se mide con él. Sin decidir; hasta decidirlo, A5 no empieza por los cuatro textos reservados para la línea base.
5. **Lo que el encargo de la fase 12 no cerró** (su §9): la profundidad de la sentadilla y la barra al pecho vistas de frente, que nacen «sin medir»; si la batería de la tableta da para 45 minutos de cámara y transmisión; cómo se lee la carga, que el encargo dejaba en el color de los discos con una tarjeta de referencia y la capa C2a cerró **por el grosor y sin colores** (doc. 09 G796), aunque si el final del canto y las juntas entre discos se ven con la luz natural que cambia lo dirán las primeras sesiones; y las cifras 🟦 puestas a mano para arrancar, que se revisan con las diez sesiones del criterio.

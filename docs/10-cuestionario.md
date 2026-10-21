# 10 — Cuestionario de decisiones

> **Cómo responder.** No hace falta contestarlo entero ni de una vez. Responde en bloque con el formato `1a, 2c, 3b…`, o por secciones: `§5: 31b, 32a, 33d`. Lo que no respondas (§180, decidido: **c**): si la pregunta no está marcada y su recomendación `→` es una sola opción, se implementa esa recomendación y Claude lo dice. Si está marcada 🔴 o 🟠, o su recomendación es compuesta ("a/d", "b + d", "a y luego d") o no existe, Claude pregunta antes de implementar.
>
> **Prioridad.** Las preguntas marcadas 🔴 **bloquean la fase 1** y conviene decidirlas ya. Las 🟠 bloquean fases posteriores. El resto puede esperar.
>
> 180 preguntas en 26 secciones · 19 bloquean la fase 1 (🔴) y 15 las fases siguientes (🟠). Las 175–180 (§26) salen de la segunda revisión (doc. 09 §7).
>
> **Decisiones tomadas (17-09-2026):** respondidas de la 1 a la 42, más §179a y §180c. Cada una lleva su línea ✅ debajo. §33 y §34 llegaron como `b + d`, que combina opciones que se excluyen, y quedaron en **b** (60 ms y 900 WPM). El resto se implementa con su recomendación, y las que cambian algún documento llevan también su línea ✅.
>
> **Decisiones de la fase 1 (18-09-2026):** con la propuesta de la fase se aprobaron §44b, §46d, §99d, §102a, §109a, §110b y §111b; al revisar el plan, §38 (c al reanudar tras un toque); tras cerrar la fase 0, §43 (un color de ancla por tema), y con el propio cierre de la fase 0, §154b y §156b. Cada una lleva su línea ✅. §168 sigue sin responder, con la parte de `plannedBy = FREE` fijada. `targetSdk` no tiene pregunta aquí: se queda en 36 por la orientación de §9a (doc. 02 §1.1).
>
> **Decisiones de la fase 2 (19-09-2026):** con la propuesta de la fase se aprobaron §59 a §72, cada una con su línea ✅: §59d, §62b, §63b, §64b, §65b, §66d, §67b, §68d, §69b, §70d, §71b y §72a. §60 queda en detectar el PDF escaneado sin OCR, y §61 espera al OCR. Se aprobaron también la definición de `SpanishSyllables.isPlausible`, que cierra el hueco H6 (doc. 09 §4), y el léxico para unir palabras cortadas (doc. 05 §3.4).
>
> **Decisiones de la fase 3 (20-09-2026):** con la propuesta de la fase se aprobaron las dos 🟠 que bloqueaban la fase —**§76b** y **§122d**— y **§123**, cuya recomendación era compuesta; y se aplicaron con su recomendación §74b, §75b, §77d, §78b, §79b, §80b, §81d, §82d, §85b, §86b, §126b y §128d. Cada una lleva su línea ✅. §85 se aplica sin bloquear el entrenamiento una semana, y §78 se resuelve con un campo en vez de con un séptimo tipo de pregunta. La **línea base entra parcial** en esta fase (nota en §84), así que §54 sigue abierta y pasa a la fase 4.
>
> **Decisiones de la fase 5 (21-09-2026):** con la propuesta de la fase se aprobaron las dos compuestas que la bloqueaban, **§89** (sondeos, leídos como doc. 04 §6.5) y **§137** (c escalando a d), y dos que este documento no tiene —qué es una sesión del programa en esta fase, y que el nivel 7 mantiene su prueba de transferencia aunque llegue en la fase 8—; y se aplicaron con su recomendación §87b, §88b, §90b, §91b, §92b (con las familias escritas), §118b, §125b, §135d, §136b y §159a. Cada una lleva su línea ✅. §159a se cumple en la forma —el simulador bloquea— y no en el fondo: al cerrar la fase (23-09-2026) se decidió que el algoritmo entre igualmente, con lo que no se cumple escrito (ver su línea), y que la sesión de varios bloques de doc. 07 §7.1 pase a la fase 6.
>
> **Decisiones de la fase 6 (23-09-2026):** con la propuesta de la fase, aprobada con «empieza», se aprobaron las que la bloqueaban —**§115** (solo la distancia a mano en esta fase), **§119c**, **§120 b + d** y **§103** (la ventana de retomar cuenta desde el último bloque guardado)— y cuatro que este documento no tiene: qué es «Entrenar» (la sesión completa y la corta, con la de por defecto en Ajustes y la corta primero con la racha de fatiga ≥ 3), que **cada bloque de lectura lee un trozo entero** con los minutos de doc. 07 §7.1 como orientativos, que los bloques 4 y 5 leen dos trozos seguidos del mismo texto, **propio si lo hay**, sin gastar el corpus del MVP en el par, y que **el bloque 9 entra ya**: 4 y 5 generan 6 preguntas, enseñan 3 y guardan 3 para los 10 minutos. Se aplicaron con su recomendación §116b, §117b y §121d. Cada una lleva su línea ✅. §171b («a partir de la fase 6») no entra en esta fase: doc. 08 no la pone aquí y el modo exploración no tiene todavía criterio ni preguntas.
>
> **Cierre de la fase 6 (24-09-2026):** con la fase hecha quedan **§84d y §85b** (la línea base entera, como sesión con plan de seis pasos; sus estados, en sus preguntas) y **§115b**, **§116b**, **§117b**, **§119c**, **§120 b+d** y **§121d**, cada una con su línea de lo que el código hizo de verdad. **§103** se reescribe: la ventana de 30 minutos cuenta desde la **última actividad guardada** —el comienzo, el cierre de un fragmento o el final de un paso—, que es más de lo que decía «desde el último bloque guardado». **§137** gana su efecto concreto: con la racha ≥ 3, «Entrenar» ofrece primero la sesión corta. **§118b** se extiende a la práctica libre de un ejercicio, que cuenta para el nivel del ejercicio y no para los nueve de lectura. **§171** queda anotada como no hecha, con su motivo. Y una decisión de quien integró que no tiene pregunta: en los ejercicios, el acierto que se guarda y se enseña es el de **todos** los ensayos que cuentan, y la regla de parada de niveles lee **la tasa de los que mueven la escalera** (doc. 09 G217). Lo que la fase deja abierto, en doc. 09 §13; el criterio de aceptación con su veredicto, en doc. 08 §8.

> **Decisiones de la fase 8 (26-09-2026):** con la propuesta de la fase se aprobaron las que la bloqueaban —**§129a** (el preregistro bloqueado al empezar, y sin borrador: la fila nace en «Empezar»), **§131b** (sin valor p: la diferencia se compara con la dispersión propia) y **§179c** a partir de esta fase (el WPM del lector se oculta durante los bloques de un experimento)— y cinco que este documento no tiene: que **D compara el modo 4 contra el modo 2** y no contra el 1, resolviendo la contradicción que doc. 09 §11 dejó abierta; que el **WPM de los brazos con marcapasos se congela en el preregistro**; que **superar la prueba del nivel 7** es una prueba de transferencia número 2 medida con comprensión bruta ≥ 0,80; que si ningún texto cumple las **tolerancias de equiparación** de doc. 08 §4.2 se usa el más cercano y la fila lo dice; y que **C se retira de la v1**. Se aplicaron con su recomendación §132b y §134c. Cada una lleva su línea ✅. El criterio de aceptación de la fase, que no lo traía, y sus cuatro capas, en doc. 08 §8; las decisiones que tomó el código, en doc. 09 §15.

> **Decisiones de la fase 9 (30-09-2026):** la fase se reduce, por decisión tuya al abrirla, a una sola función: **leer un libro de corrido y, al terminarlo, responder preguntas que genera un modelo local que corre en tu PC con Ollama**. Salen del plan el EPUB (§66), el LLM en el dispositivo (§149c), la promoción de conjuntos a calidad A (doc. 06 §4) y cualquier API de pago. §145 queda en un generador que apunta a tu propio PC, apagado por defecto y aislado en `:qgen:remote`; §146 en la API propia de Ollama con dirección y modelo en Ajustes; §147b; y §148b, que envía el trozo y el resumen de lo anterior. Tres que este documento no tiene: el modelo trabaja **por niveles** —trozo, capítulo y libro— porque su contexto es pequeño; **nunca mientras el lector presenta palabras** (regla 4); y las preguntas del libro **no mueven el adaptativo ni son una medida**. Cada una lleva su línea ✅. El criterio de aceptación, en doc. 08 §8.
>
> **Al cerrar la fase 9 (30-09-2026)**, con el código integrado: las doce decisiones que se tomaron al integrar, en doc. 08 §8, y las que tomó el código, **G439–G502** en doc. 09 §16. Aquí, las líneas ✅ de lo que eso precisa o cambia: §28, §70, §79 —el cuestionario del libro **no pide la seguridad**, a propósito—, §103 —las continuaciones—, §133, §137 y §145–§148.
>
> **Auditoría posterior a la fase 9 (02-10-2026).** No añade ninguna función: arregla defectos sobre lo que ya había, en seis oleadas, y por eso **no decide nada nuevo** salvo lo que hacía falta para arreglar. Aquí, las líneas ✅ de las preguntas a las que llega: **§25** (hecha una parte de la d: la marca del cambio de móvil tras Auto Backup; lo que falta, dicho), **§30** (hecha la b: el registro local de fallos), **§103** (la ventana de 30 minutos también al retomar y tras matar el proceso), **§104** (la pausa es por perder el foco, no solo por el segundo plano), **§119** (el texto en dos columnas fuera de la serie de transferencia) y **§147** (el consentimiento por esquema y `host:puerto`, y las filas retenidas). Cinco decisiones de producto que la auditoría tomó **en su forma mínima** —la relectura de un paso del modo 1 fuera de la medida, el tope del editor de la revisión, el PDF mixto, el menú de la barra del inicio con la letra grande y la frase del tamaño del trozo— y lo que dejó abierto, en doc. 08 §8; las cifras nuevas, en doc. 01 §2.17.
>
> **Instalación en el móvil (07-10-2026; instalada en tu móvil el 09-10-2026).** No sale de ninguna pregunta ni es una fase: pediste poder usar la app en tu móvil y actualizarla, y aprobaste con «hazlo» la propuesta. Cinco decisiones que este documento no tenía: la compilación de publicación se firma con **una clave propia**, que se crea una sola vez con `scripts/movil/crear-clave.sh` y vive fuera del repositorio, con su huella en git; el **`versionCode` sube con cada versión que va al móvil**, desde el 2 —el 1 lo llevan todas las compilaciones hasta ese día—, y cada número sale de un solo commit, con su etiqueta `movil-vN`; al móvil se llega con **`scripts/movil/instalar.sh`**, que compila, comprueba la clave y la versión e instala con `adb install -r`; ese script **nunca desinstala ni baja de versión**, y se para antes de tocar el móvil si algo no cuadra; y la compilación de depuración pasa a **otro paquete, `app.lectio.trainer.debug`**, para que conviva con la del móvil sin poder borrarla; en el lanzador se llama «Lectio dev» y deja su copia diaria en `Documents/Lectio-dev`. Aquí, las líneas ✅ de **§2** (la clave de firma es tan irreversible como el paquete), **§14** (tu móvil es el dispositivo de referencia, con su verificación de timing pendiente) y **§163** (decía «d al publicar» y es la c). El procedimiento, en doc. 02 §7; lo que queda por hacer, que es tuyo, en doc. 08 §8; las decisiones que tomó el código, **G543–G570** y, de la primera instalación de verdad el 09-10-2026, **G573–G575**, en doc. 09 §18, las doce últimas de la revisión adversarial que vino después, que no cambia ninguna de las cinco: las aprieta —un commit que no contenga lo último instalado no se instala, ni uno con ficheros sin seguimiento en lo que se compila— y corrige cuatro decisiones del código. Si en tu móvil siguiera la Lectio de depuración de la fase 1, no habría camino escrito que pase sus sesiones a la de publicación: el script copia sus datos al PC y se para, y qué hacer con ella lo decides tú (G564). El 09-10-2026 **no estaba**: no había ninguna Lectio en el móvil, así que la primera instalación fue limpia.
>
> **Decisiones de la fase 11 (16 y 17-10-2026): el lector cómodo, el EPUB, la biblioteca, la ficha y la tableta.** Las tomaste al encargar la fase y al aprobar las maquetas: una lectura en páginas es una sesión propia **fuera de la medida** (**§172 → c**); vuelve el **EPUB** con el analizador propio (**§66**, otra vez la d); la interfaz se adapta a la tableta **solo en la biblioteca y el lector cómodo** (**§10 → c** ahí); **todo en la tableta**, que pasa a ser donde se entrena (**§14**, **§25**); solo vertical también en ella (**§8**, sin cambios); **sepia** de fábrica en el lector cómodo y **Literata** solo en él (**§108**, **§109**); un **solo marcador** para las páginas y el RSVP (**§70**); y el 17-10-2026, la paleta de las maquetas **sin Material You** (**§113 → c**). Siete que este documento no tiene: el lector cómodo es solo para los libros que entrenas; la biblioteca va en lista en el móvil; una página cuenta como leída solo si estuvo a la vista un tiempo mínimo, a 1.000 palabras por minuto como mucho; las sondas releídas en páginas salen de la tarjeta de retención; la tarjeta del inicio hace lo mismo que la ficha; «Medir» propone un trozo sin empezar; y una lectura medida de un trozo ya empezado en páginas queda fuera del análisis, la sexta causa. Las preguntas que tocan llevan su línea ✅, y también §23, §24, §57, §67, §72 y §114, a las que la fase llega; las decisiones que tomó el código, **G576–G756** en doc. 09 §19; las cifras, en doc. 01 §2.18.

> **Decisiones de la fase 12 (16-10-2026): el registro de fuerza con cámara.** Lectio deja de ser solo lectura y pasa a ser tu cuaderno de entrenamiento, con dos instrumentos —la lectura y la fuerza— y un método; el nombre se queda. Lo decidiste en una sesión de preguntas antes de encargar la fase (`docs/encargos/fase-12-fuerza.md`, su §2), y ninguna de estas decisiones tenía pregunta aquí: van como preguntas nuevas, **de la §200 en adelante** (§27, abajo), con su ✅. Ese mismo día cambiaste el orden —de detrás de la 11 a **en paralelo con ella**, con el botón del inicio en el último paso (§201)— y elegiste las maquetas (§216). Lo que se sigue de ahí, **G757** en adelante en doc. 09 §20; el criterio de aceptación, en doc. 08 §8. Las líneas ✅ de las preguntas viejas a las que llega la fase: **§15** (los módulos de la fuerza), **§25** (la fuerza no marca cortes en la lectura), **§28** (el vídeo, como el PDF original, no se guarda) y **§115** (la cámara frontal llega con la fuerza, antes que con la mirada). La numeración de la fase —la sección §27 y sus preguntas— es provisional hasta su capa G, que trae la fase 11 (G760).

---

## §1 · Identidad y alcance

**1. 🔴 Nombre de la aplicación**
- a) **Lectio** — el provisional. Latín, corto, internacional, no dice qué hace
- b) **Fijación** — describe el concepto central, muy buscable en español, feo como marca
- c) **Sácada** — técnico, memorable, casi nadie sabe qué significa
- d) Otro que tú decidas

→ *Recomiendo **a**. El nombre importa menos de lo que parece y se puede cambiar hasta la primera publicación; el identificador de paquete no.*

✅ **Decidido: a** (17-09-2026).

**2. 🔴 Identificador de paquete** (esto sí es irreversible una vez publicado)
- a) `app.lectio.trainer`
- b) `eus.ehu.<tuusuario>.lectio` — te ata a la universidad
- c) `com.<tudominio>.lectio` — si tienes dominio propio
- d) `io.github.<tuusuario>.lectio` — gratis y estable si publicas en GitHub

→ *Recomiendo **d** si no tienes dominio: es el convenio para proyectos abiertos y no depende de que renueves nada.*

✅ **Decidido: a** (17-09-2026).

✅ **Lo que arrastra al instalar en el móvil** (07-10-2026): la **clave de firma** es tan irreversible como el paquete, y lo es antes, desde la primera instalación con datos dentro. Android solo instala una versión encima de otra si las dos llevan la misma clave; si no coincide, la única salida es desinstalar, que borra `lectio.db`, y pasar lo que se pueda con un volcado que no lo trae todo (doc. 09 G555). Por eso hay **una sola**: la crea una vez `scripts/movil/crear-clave.sh`, que se niega a crear otra; vive fuera del repositorio, en `~/lectio-clave/`, y su huella va a `scripts/movil/huella-clave.txt`, contra la que `instalar.sh` comprueba cada APK y la app instalada (G543, G544). Cópiala fuera del PC y guarda la contraseña en tu gestor: sin las dos, la app del móvil no se actualiza sin borrar sus datos. **Al publicar en Google Play (§163), a Play App Signing se sube esta clave**, no una que genere Google: con otra, la versión de Play no actualizaría la que instalaste a mano. El paquete sigue siendo `app.lectio.trainer`; la compilación de depuración va aparte, a `app.lectio.trainer.debug` (G550).

**3. 🔴 Licencia**
- a) **GPL-3.0** — quien lo derive debe abrirlo también
- b) **MIT** — cualquiera puede usarlo, incluso cerrarlo
- c) **Apache-2.0** — como MIT más cláusula de patentes
- d) Sin licencia por ahora, repositorio privado

→ *Recomiendo **a** para un proyecto con vocación de método abierto. Si te importa más que se use que que se comparta, **c**.*

✅ **Decidido: d, con una condición** (17-09-2026): mientras el repositorio siga privado y sin publicar, no hace falta licencia; **al publicar, el código sale con GPL-3.0**. Así se mantiene el requisito de código abierto del encargo sin bloquear nada ahora. Como eres el único titular de los derechos, puedes además distribuir tu propio binario en Google Play (§4d) aunque el código sea GPL: la licencia obliga a quien reciba el código, no a ti.

✅ **Decidido: d** (17-09-2026).

**4. ¿Para quién es la v1?**
- a) Solo para ti — nadie más lo usará y eso simplifica mucho
- b) Para ti y unos pocos que lo prueben
- c) Publicación abierta en F-Droid / GitHub Releases
- d) Google Play

→ *Recomiendo **a** hasta la fase 5. Cada usuario adicional multiplica el trabajo de soporte y el proyecto ya es grande.*

✅ **Decidido: d** (17-09-2026).

**5. ¿Trabajo académico?** ¿Esto puede acabar siendo un TFG, TFM o un artículo?
- a) No, proyecto personal
- b) Quizá, y conviene dejarlo preparado
- c) Sí, y hay que cuidar el registro metodológico desde el principio
- d) Sí, y hará falta comité ético si participan otras personas

→ *Si es **c** o **d**, cambian cosas: hay que añadir consentimiento informado, anonimización y un registro de versiones del protocolo. Dímelo y lo especifico.*

✅ **Decidido: a** (17-09-2026).

**6. Idioma de los identificadores del código**
- a) Inglés (`ReadingSession`, `computeAnchor`) — convención estándar
- b) Español (`SesionLectura`, `calcularAncla`)
- c) Inglés en el código, comentarios en español
- d) Inglés en todo, incluidos los comentarios

→ *Recomiendo **c**. Es lo que ya asume el diseño.*

✅ **Decidido: a** (17-09-2026).

---

## §2 · Plataforma y dispositivos

**7. 🔴 minSdk**
- a) **26** (Android 8.0, 2017) — `java.time`, fuentes descargables, `PdfRenderer` estable
- b) 24 (Android 7.0) — más cobertura, más trabajo de compatibilidad
- c) 29 (Android 10) — acceso a archivos más limpio, menos dispositivos
- d) 31 (Android 12) — tema dinámico, `PdfRenderer` moderno, bastante restrictivo

→ *Recomiendo **a**. Salvo que tu móvil sea reciente y solo lo vayas a usar tú: entonces **c** te quita trabajo.*

✅ **Decidido: a** (17-09-2026).

**8. 🔴 Orientación del lector** *(hueco H2 del doc. 09)*
- a) **Solo vertical** — más simple, más ancho por palabra del que parece, se usa con una mano
- b) Solo horizontal — más ancho para grupos y columnas, incómodo de sostener
- c) Ambas, recalculando la maquetación al girar
- d) Vertical para RSVP, horizontal para grupos, fijaciones y columnas

→ *Recomiendo **a** para la fase 1 y **d** a partir de la fase 4. Girar a mitad de bloque es el caso desagradable: el ancho cambia, los grupos ya no valen y hay que decidir qué pasa con la medición (P9).*

✅ **Decidido: a** (17-09-2026).

✅ **Sin cambios en la fase 11** (16-10-2026, decisión tuya): solo vertical también en la tableta. La biblioteca, la ficha y el lector cómodo se diseñan solo en vertical —el horizontal y las dos páginas quedan fuera de la fase—, y el manifiesto y `targetSdk` (36) no cambian (doc. 09 G618).

**9. Si el usuario gira la pantalla a mitad de bloque**
- a) Se bloquea la orientación mientras dura el bloque
- b) Se pausa, se recalcula y se reanuda con cuenta atrás de 3
- c) Se recalcula en caliente sin pausar
- d) Se invalida el bloque para análisis pero sigue como entrenamiento

→ *Recomiendo **a**: durante un bloque la orientación se fija. Es una línea de código y evita tres problemas.*

✅ **Decidido: a** (17-09-2026).

**10. Tablets**
- a) No se soportan en la v1
- b) Misma interfaz escalada
- c) Maquetación adaptada (dos paneles en el dashboard, más ancho en el lector)
- d) Adaptada y además con soporte de teclado y ratón

→ *Recomiendo **b** para la v1. La tablet es donde mejor funciona la lectura por grupos, pero no antes de la fase 4.*

✅ **Decidido: b** (17-09-2026).

✅ **De b a c, solo en la biblioteca y el lector cómodo** (16-10-2026, decisión tuya, al encargar la fase 11). Desde 700 dp de ancho, la biblioteca va en dos paneles —la rejilla de portadas y la ficha al lado— y el lector cómodo limita el renglón a unos 65 caracteres; el resto de la app sigue escalado, que es la b. Sin dependencia nueva: el ancho sale de `screenWidthDp` (doc. 09 G618, G659). La tableta, medida, da 900 dp de ancho; el umbral de 700 es 🟦 (doc. 01 §2.18).

**11. Plegables** *(hueco H3)*
- a) No se tratan
- b) Se trata el cambio de ancho como un giro de pantalla (P9)
- c) Soporte específico: pantalla exterior para RSVP, interior para texto
- d) Se bloquea el uso plegado

→ *Recomiendo **b**. Es el mismo problema con otro nombre.*

✅ **Decidido: b** (17-09-2026).

**12. Modo escritorio / Chromebook**
- a) No
- b) Funciona porque Compose ya lo hace, sin cuidados especiales
- c) Con atención al teclado y a ventanas redimensionables
- d) Versión de escritorio aparte más adelante (obligaría a Compose Multiplatform, P17)

→ *Recomiendo **b**.*

✅ **Decidido: b** (17-09-2026).

**13. ¿Wear OS?**
- a) No, nunca
- b) No en la v1
- c) Sí, para registrar fatiga o frecuencia cardíaca durante la sesión
- d) Sí, como mando a distancia

→ *Recomiendo **a**. La opción **c** es intelectualmente atractiva —correlacionar fatiga objetiva con velocidad— y un agujero negro de trabajo.*

✅ **Decidido: a** (17-09-2026).

**14. Dispositivo de referencia para experimentos**
- a) Uno solo, y los experimentos solo valen en ese
- b) Varios, con verificación de timing por dispositivo (doc. 08 §7)
- c) Varios sin verificar, asumiendo el error
- d) El que sea, marcando discontinuidad en las series al cambiar

→ *Recomiendo **a** para la fase experimental y **d** como política general. Mezclar dispositivos sin verificar es la forma silenciosa de arruinar seis meses de datos.*

✅ **Decidido: a** (17-09-2026).

✅ **Al instalar en el móvil** (07-10-2026): ese dispositivo es **tu móvil**, con la compilación de publicación que pone `scripts/movil/instalar.sh`. **Su verificación de timing está pendiente** (doc. 08 §7). La del 19-09-2026 se hizo en tu móvil con una compilación de depuración —hasta el 07-10-2026 la de publicación no se firmaba y no se podía instalar— y sus valores no se registraron (`docs/timing-verification.md`); y la de depuración es ahora otra app, depurable y más lenta en Compose, que no mide lo mismo que la que va a medir (doc. 09 G550). Se hace la primera vez, antes de medir nada, con un bloque de prueba antes y el ahorro de batería apagado; el script lo recuerda al terminar la primera instalación (G552). La que se hizo en el emulador el 07-10-2026, con el APK de antes de la revisión adversarial (doc. 09 G552), no dice nada de tu móvil.

✅ **En la fase 11** (16-10-2026, decisión tuya): **todo en la tableta**, la Samsung Galaxy Tab S10 FE (SM-X620, Android 16). Ahí se entrena y se lee, y el móvil se queda como está, sin abrir desde el 09-10-2026. La a no cambia: un solo dispositivo, y ese dispositivo es ahora la tableta. **Su verificación de timing está pendiente y es tuya**, igual que instalar en ella con `scripts/movil/instalar.sh`, que desde esta fase dice «la tableta» cuando es lo que hay conectado (doc. 08 §7 y §8).

---

## §3 · Arquitectura y código

**15. 🔴 Número de módulos Gradle**
- a) **Los ~25 del doc. 02** — límites duros, compilación incremental rápida, mucha ceremonia inicial
- b) 6–8 módulos gruesos (`app`, `core`, `engine`, `data`, `feature`, `test`)
- c) Módulo único
- d) Empezar con **b** y dividir cuando duela

→ *Recomiendo **d**. Con 25 módulos vacíos se pierde una semana antes de escribir la primera línea útil. Lo único innegociable es que `:engine` sea un módulo JVM puro desde el minuto uno.*

✅ **Decidido: a** (17-09-2026).

✅ **La fase 12 suma dos módulos en su capa A** (16-10-2026): `:engine:strength`, Kotlin puro con las reglas de una sesión de fuerza, y `:data:strength`, el único dueño de `strength.db`; en la capa B, `:data:strength-remote` y `:feature:strength`. Se numeran del **46** en adelante, detrás de los dos que estrena la 11, y la numeración es provisional hasta la capa G (doc. 09 G760).

**16. 🔴 Inyección de dependencias**
- a) **Hilt** — estándar, verificación en compilación, algo de ceremonia
- b) Koin — más simple, errores en ejecución
- c) Manual (contenedor a mano) — cero dependencias, se complica al crecer
- d) `metro` u otra alternativa moderna

→ *Recomiendo **a** si vas a los 25 módulos, **c** si empiezas con 6. Con un solo desarrollador y un contenedor manual se llega bastante lejos.*

✅ **Decidido: a** (17-09-2026).

**17. Compose Multiplatform**
- a) No: Android puro, más simple
- b) Sí desde el principio, para poder llevarlo a escritorio
- c) Estructurar para poder migrar, sin migrar
- d) Decidirlo en la fase 5

→ *Recomiendo **c**: los motores ya son Kotlin puro, que es el 80 % del trabajo de migración. El coste añadido hoy es cero.*

✅ **Decidido: c** (17-09-2026).

**18. Base de datos**
- a) **Room** — estándar, migraciones, tests
- b) SQLDelight — SQL explícito, multiplataforma
- c) Realm / ObjectBox
- d) Ficheros JSON

→ *Recomiendo **a**.*

✅ **Decidido: a** (17-09-2026).

**19. Serialización de listas dentro de Room**
- a) `TypeConverter` con kotlinx.serialization a JSON
- b) Tablas relacionadas de verdad
- c) Mixto: relacional para lo consultable, JSON para lo opaco

→ *Recomiendo **c**: las opciones de una pregunta son JSON, las respuestas son filas.*

✅ **Decidido: c** (17-09-2026).

**20. Gestión de versiones de dependencias**
- a) `libs.versions.toml` (catálogo de versiones)
- b) `buildSrc`
- c) Constantes sueltas
- d) Catálogo + Renovate/Dependabot

→ *Recomiendo **a**, y **d** si publicas en GitHub.*

✅ **Decidido: d** (17-09-2026).

**21. Estilo de estado en la UI**
- a) Una `data class UiState` por pantalla en un `StateFlow`
- b) `sealed interface` con estados (Loading, Content, Error)
- c) Varios flujos combinados
- d) Estado dentro del composable (`remember`)

→ *Recomiendo **a**, salvo el lector, donde el estado de presentación vive fuera de la recomposición por rendimiento (doc. 02 §5).*

✅ **Decidido: a** (17-09-2026).

**22. Navegación**
- a) Navigation Compose con rutas tipadas
- b) Navegación propia con un `sealed class`
- c) Voyager o Decompose
- d) Una sola Activity con estado manual

→ *Recomiendo **a**.*

✅ **Decidido: a** (17-09-2026).

---

## §4 · Datos, privacidad y respaldo

**23. 🔴 Copias de seguridad** *(hueco H1 — el riesgo más subestimado del proyecto)*
- a) Solo exportación manual
- b) **Exportación automática a una carpeta del dispositivo cada N sesiones**
- c) Copia automática a la nube del usuario (Drive, Nextcloud) con su cuenta
- d) Android Auto Backup (copia del sistema, transparente, con límite de 25 MB)

→ *Recomiendo **b + d**: **d** cubre el cambio de móvil sin que hagas nada, **b** te da un fichero que puedes copiar a mano. Perder seis meses de sesiones por un móvil roto sería el peor final posible para este proyecto.*

✅ **Decidido: b + d** (17-09-2026).

✅ **Lo que añade la fase 11** (v12). Los marcadores y los subrayados viven en `lectio.db` y viajan con ella, también en el volcado completo. Las portadas, en `files/covers/`, van en Auto Backup y cuentan en sus 25 MB, con 40 KB cada una como mucho. Los estilos de un texto van con su cuerpo, fuera de la nube, y reimportar el libro los repone. Y el permiso de la carpeta vigilada no viaja: tras restaurar, la biblioteca dice que ya no puede leerla y ofrece elegirla otra vez (doc. 09 G591, G593, G615, G679).

**24. Frecuencia de la copia automática**
- a) Cada sesión
- b) Cada 5 sesiones
- c) Diaria si hubo actividad
- d) Semanal

→ *Recomiendo **c**.*

✅ **Decidido: c** (17-09-2026).

✅ **En la fase 11**: un día con solo marcas, o con un cuestionario del libro respondido, también es actividad y deja su copia. Borrar una marca no lo es: la última escritura no ve los borrados (doc. 09 G594, G684).

**25. 🟠 Cambio de dispositivo** *(hueco H5)*
- a) Importar el JSON y seguir como si nada
- b) Importar y **marcar una discontinuidad** en las series temporales
- c) Importar y volver a medir la línea base en el dispositivo nuevo
- d) Importar, marcar discontinuidad y proponer remedir la línea base

→ *Recomiendo **d**. El gráfico debe mostrar una línea vertical donde cambió el hardware; si no, un salto de 40 WPM parecerá progreso.*

✅ **Decidido: d** (17-09-2026).

✅ **Hecha una parte en la auditoría del 02-10-2026, y dicho qué parte falta.** La marca se escribe ahora **también cuando no entra ninguna sesión**, que es justo el caso del cambio de móvil: con Auto Backup las sesiones del volcado ya están en la base, así que la regla anterior —marcar solo si se escribió alguna— no marcaba nunca precisamente cuando sí había corte. No se marca dos veces el mismo cambio: si de la restauración no entra ninguna sesión y la última marca ya apunta a este móvil, no se escribe otra, y restaurar dos veces el mismo fichero deja una sola fila y lo dice (`RestoreNotice.DiscontinuityNotMarked`). Y **restaurar en el mismo móvil ya no marca un corte falso**: el importador comparaba `Build.MODEL` a secas contra el «fabricante espacio modelo» que guardan las sesiones, así que cualquier restauración parecía venir de otro móvil; ahora el formato sale de un solo sitio (`DeviceModel.of`) y lo vigila una guarda en `:app` (`DeviceModelOriginTest`). **Lo que sigue sin hacer de la d**, que es lo que esta decisión promete: nadie marca el cambio **al arrancar** —cambiar de móvil por Auto Backup o por transferencia, sin restaurar un volcado a mano, no deja ninguna marca—, ninguna serie del panel se corta por una marca —`DiscontinuityDao.observeAll` existe y ninguna pantalla la lee, y su KDoc lo dice en condicional— y nada propone remedir la línea base. Anotado como pendiente en doc. 08 §8.

✅ **En la fase 11** (16-10-2026): pasar a la tableta **no pide restaurar nada ni marcar ningún corte**. El móvil no tiene datos de entrenamiento —la app no se llegó a abrir allí—, así que las series empiezan en la tableta, y la línea base se hará allí cuando A5 la desbloquee. Lo que sigue sin hacer de la d es lo de la línea de arriba.
✅ **La fuerza no marca cortes en la lectura** (16-10-2026, fase 12). Una restauración que trae sesiones de fuerza de otro dispositivo no escribe ninguna marca: la marca corta las series de la **lectura** y propone remedir su línea base, y la cámara con que se grabó el gimnasio no dice nada de la pantalla ni del reloj con que se leyó. Cada sesión de fuerza guarda su `deviceModel`, y el panel de la fuerza podrá cortar sus propias series por él (doc. 09 G758).

**26. Cifrado de la base de datos**
- a) Sin cifrar
- b) SQLCipher con clave en Keystore
- c) Solo la clave de API se cifra
- d) Cifrado opcional activable

→ *Recomiendo **c**. Los datos de lectura no son sensibles; la clave de API sí.*

✅ **Decidido: c** (17-09-2026).

**27. Bloqueo biométrico de la app**
- a) No
- b) Opcional
- c) Obligatorio
- d) Solo para la sección de datos y exportación

→ *Recomiendo **a**.*

✅ **Decidido: a** (17-09-2026).

**28. Textos importados: ¿se guarda el archivo original?**
- a) No, solo el texto extraído
- b) Sí, copia en la app
- c) Solo la URI de referencia (se rompe si el usuario mueve el archivo)
- d) Preguntar al importar

→ *Recomiendo **a** más el `contentHash`. Guardar PDFs duplica el almacenamiento y no aporta nada al entrenamiento.*

✅ **Decidido: a** (17-09-2026).

✅ **Lo que arrastra en la fase 12** (16-10-2026): el vídeo de una sesión de fuerza tampoco se guarda en la tableta más de lo necesario. **El entero se borra** cuando el registro es definitivo y su subida al PC, si hizo falta, está confirmada; los **clips de cada serie se quedan en el PC**, en una carpeta tuya, y la tableta guarda su nombre y su huella (§212). Mientras tanto, la grabación vive en `noBackupFilesDir/strength/`, fuera de Auto Backup: son GB, y pasar del límite de 25 MB tumbaría el respaldo entero (doc. 09 G782).

✅ **Lo que arrastra en la fase 9** (30-09-2026): el mapa de páginas de un PDF —en qué página del original cae cada palabra— **solo se puede calcular al importar**, porque después no hay original contra el que alinear. Un PDF importado desde la v11 lo tiene; uno anterior se queda sin páginas para siempre (`pageMap = 'UNKNOWN'`, doc. 03 §2.1, doc. 09 G456), y el lector y la ficha dicen su capítulo y su porcentaje, pero no su página. La decisión no cambia: guardar el original seguiría duplicando el almacenamiento por un dato de orientación.

**29. Retención de datos**
- a) Todo para siempre
- b) Las muestras de timing se podan a los 6 meses, los agregados se quedan
- c) Poda configurable
- d) Todo para siempre y aviso cuando la base pase de X MB

→ *Recomiendo **b**: las muestras de timing son el 90 % del volumen y solo se usan para validar la sesión.*

✅ **Decidido: b** (17-09-2026).

**30. Telemetría**
- a) Ninguna, nunca
- b) Solo `crash reporting` local en fichero
- c) Sentry autohospedado
- d) Firebase Crashlytics

→ *Recomiendo **a + b**: los fallos se escriben en un fichero local que puedes leer y adjuntar si quieres.*

✅ **Decidido: a + b** (17-09-2026).

✅ **Hecha la b en la auditoría del 02-10-2026.** Hasta entonces la **a** estaba cumplida por no hacer nada y la **b** no existía: los fallos iban a logcat, que se borra al reiniciar y no se puede leer desde el móvil. Ahora `FailureLog` escribe en `filesDir/logs/failures.log` y Ajustes → **Diagnóstico** lo abre en su ventana, con «Compartir» solo si hay algo registrado —compartir un registro vacío mandaría un mensaje en blanco— y la frase «El registro está vacío o no se ha podido leer» si no. Lo escriben el manejador global de excepciones de `LectioApplication` —que apunta el fallo y después lo pasa siempre al de Android, para no dejar la app viva y rota—, el mantenimiento del arranque, las dos puertas de las colas y la pasada de la cola que el sistema corta por tiempo. **Solo el tipo y el sitio:** el nombre de la clase de la excepción, el de cada causa y los marcos de pila (`clase.método:línea`); **nunca `message`, `localizedMessage`, `toString()` ni `stackTraceToString()`**, porque el mensaje de un analizador de JSON puede llevar un trozo de la respuesta del modelo, y esa respuesta habla del texto de tus libros —hay un test con un centinela que lo comprueba—. Lo que se avisa en una pantalla no se apunta aquí, y la línea de Ajustes lo dice antes de que compartas nada. Tope de 128 KiB, conservando la mitad más reciente (🟦, doc. 01 §2.17). `logs/` queda **fuera de Auto Backup y de la transferencia entre dispositivos**: el registro de otro móvil no dice nada de este (`BackupRulesTest`). La **a** no cambia: no se envía nada a ninguna parte.

---

## §5 · Motor RSVP y temporización

**31. 🔴 Temporización por defecto**
- a) Constante
- b) **Natural** (longitud + puntuación + posición)
- c) Natural pero suave (la mitad de los factores)
- d) Preguntar al usuario en la primera sesión

→ *Recomiendo **b** como predeterminado y **a** siempre disponible como condición de control.*

✅ **Decidido: a + b** (17-09-2026).

**32. 🔴 ¿Se renormaliza el bloque para que el WPM real cuadre con el nominal?** (doc. 04 §2.3)
- a) **Sí, siempre**
- b) No: las pausas se suman y el WPM real queda por debajo
- c) Sí, pero mostrando al usuario el WPM real resultante
- d) Configurable

→ *Recomiendo **a + c**. Sin renormalizar, "500 WPM" significa cosas distintas en cada texto y los experimentos no comparan nada.*

✅ **Decidido: a + c** (17-09-2026).

**33. Duración mínima de palabra**
- a) 50 ms — permite hasta ~1200 WPM nominales
- b) **60 ms**
- c) 80 ms — tope realista en ~750 WPM
- d) Sin mínimo

→ *Recomiendo **b**. Por debajo de 60 ms un fotograma a 60 Hz ya no alcanza y la cuantización domina.*

✅ **Decidido: b** (17-09-2026). 60 ms es el valor que ya usaban `NaturalParams` y los ajustes.

**34. WPM máximo permitido**
- a) 600 — más allá no hay comprensión y el diseño lo sabe
- b) **900**
- c) 1200
- d) Sin límite, con aviso a partir de cierto punto

→ *Recomiendo **b**: suficientemente alto para explorar el techo, suficientemente bajo para no fingir.*

✅ **Decidido: b** (17-09-2026). Encaja con el mínimo de 60 ms de §33b, que por sí solo ya topa en 1.000 WPM.

**35. Paso al subir/bajar velocidad con un gesto**
- a) 10 WPM
- b) **25 WPM**
- c) 50 WPM
- d) 5 % del actual (proporcional)

→ *Recomiendo **d**: a 200 WPM, 25 es mucho; a 700, es nada.*

✅ **Decidido: b** (17-09-2026).

**36. Pausa extra al final de párrafo**
- a) 200 ms como dice el encargo
- b) 200 ms más un indicador visual (una línea que aparece)
- c) 400 ms — un párrafo es un cambio de idea
- d) Proporcional a la longitud del párrafo anterior

→ *Recomiendo **b**. La señal visual hace más por la comprensión que los milisegundos.*

✅ **Decidido: b** (17-09-2026).

**37. ¿Qué se muestra en la pausa entre frases?**
- a) Nada, pantalla en blanco
- b) La palabra anterior se queda un poco más
- c) Un punto de fijación tenue
- d) Se atenúa la palabra en lugar de borrarla

→ *Recomiendo **c**: un ancla visual estable durante la pausa evita que la mirada se vaya.*

✅ **Decidido: c** (17-09-2026).

**38. Cuenta atrás al empezar un bloque**
- a) No
- b) **3 · 2 · 1**
- c) Un punto de fijación durante 1 s
- d) Configurable

→ *Recomiendo **b** al empezar y **c** al reanudar tras una pausa breve.*

✅ **Decidido: b** (17-09-2026). Al reanudar tras un toque, **c** (18-09-2026): punto de fijación de 1 s en el ancla. El 3 · 2 · 1 queda para empezar, para cerrar el panel o un diálogo que cortó la presentación y para volver de segundo plano (doc. 07 §2.1).

**39. Al retroceder con ← ¿cuánto se retrocede?**
- a) Una palabra
- b) **Una frase**
- c) Cinco palabras
- d) Pulsación corta una frase, larga un párrafo

→ *Recomiendo **d**. Una palabra atrás es inútil: cuando pierdes el hilo, lo pierdes en la frase.*

✅ **Decidido: d** (17-09-2026). *Estado (21-09-2026): el deslizamiento largo lo tenía desde la fase 1; el teclado, desde la fase 4 (doc. 09 §11, G92).*

---

## §6 · ORP / OVP

**40. 🔴 Estrategia ORP por defecto**
- a) Centro geométrico
- b) Tramos clásicos (tipo Spritz)
- c) **Proporcional con p = 0,35**
- d) ORP desactivado por defecto

→ *Recomiendo **c**: continua, sin escalones al cambiar de longitud, y con un parámetro que se puede barrer experimentalmente. Los tramos clásicos son una discretización arbitraria de lo mismo.*

✅ **Decidido: c** (17-09-2026).

**41. ¿ORP activado o desactivado al instalar?**
- a) Activado
- b) **Desactivado**, y se presenta como algo que probar
- c) Activado con aviso de que es experimental
- d) La primera sesión lo alterna y el usuario elige

→ *Recomiendo **b**. Coherente con el doc. 01: no se vende como mejora, se ofrece como experimento. Y **d** es una idea excelente para la fase 8.*

✅ **Decidido: b** (17-09-2026).

**42. Marcador visual del ancla**
- a) La letra en color
- b) **Letra en color más guías verticales arriba y abajo**
- c) Solo guías verticales, sin colorear la letra
- d) Nada visible; solo el anclaje posicional

→ *Recomiendo **b** como predeterminado, con **c** y **d** disponibles: colorear la letra puede distraer y conviene poder medirlo.*

✅ **Decidido: b** (17-09-2026).

**43. Color del ancla**
- a) Rojo/naranja (el clásico)
- b) El color de acento del tema
- c) **Fijo en los tres temas** para que las sesiones sean comparables
- d) Configurable

→ *Recomiendo **c**, con **d** en ajustes avanzados y aviso de comparabilidad.*

✅ **Decidido: un color fijo por tema** (18-09-2026), en lugar de uno solo para todos (**c**): cada tema tiene su ancla, ajustada a su fondo, porque ningún color único pasa de unos 3,8:1 en el peor de los cuatro fondos y así todos superan el 4,5:1. No es configurable. La comparabilidad la da el snapshot, que congela `anchorColorArgb` y `guideColorArgb` en cada sesión (doc. 07 §1.1, doc. 03 §2.3); `ReaderColorsTest` vigila los contrastes.

**44. Palabras que no caben en el ancho de pantalla**
- a) Se reducen de tamaño
- b) **Se parten por sílaba con guion visible**
- c) Se desplaza el ancla y se acepta el salto
- d) Se muestran sin anclar, centradas

→ *Recomiendo **b**. Y la partición silábica del español es fiable, así que sale bien.*

✅ **Decidido: b** (18-09-2026), con la palabra anclada: como **c** queda descartada, se parte también la palabra que cabe en pantalla pero no con su letra ancla sobre el ancla, y cada trozo se ancla por su propia letra. El ancla solo se relaja si ni el trozo más corto cabe (doc. 04 §3.2). Con los valores por defecto (34 sp, margen de 24 dp, ancla al 42 %) en 411 dp, «extraordinariamente» sale como «extraordinariamen-» / «-te».

**45. Signos de apertura (`¿`, `¡`, `«`) al calcular el ancla**
- a) Cuentan como caracteres
- b) **Se ignoran**: el ancla se calcula sobre la palabra desnuda
- c) Se ignoran y se dibujan fuera del bloque anclado
- d) Se eliminan del todo en RSVP

→ *Recomiendo **b**. Un `¿` desplazaría el ancla un carácter en todas las preguntas del texto.*

**46. Números y cifras**
- a) Mismo algoritmo que las palabras
- b) Siempre centrados
- c) Ancla en el primer dígito
- d) Duración extra y centrado

→ *Recomiendo **d**: una cifra de cuatro dígitos cuesta más de leer que una palabra de cuatro letras.*

✅ **Decidido: d** (18-09-2026): las cifras se centran, sin estrategia ORP, y en modo natural suman 50 ms a su duración antes de renormalizar el bloque (`numberExtraMillis`). Los 50 ms son una conjetura, no un dato. El valor va a los ajustes y se congela en la sesión.

---

## §7 · Agrupación y fijaciones

**47. 🟠 Unidad del ancho objetivo de un grupo**
- a) Número de palabras
- b) Número de caracteres
- c) **Ancho medido en píxeles**
- d) Grados de ángulo visual (requiere distancia ojo-pantalla)

→ *Recomiendo **c**. "Tres palabras" son 9 caracteres o 34 según cuáles; lo que limita de verdad es el ancho, que es lo que se corresponde con la amplitud perceptiva.*

✅ **Decidido: c** (20-09-2026, al abrir la fase 4). *Estado (21-09-2026): el objetivo de un grupo son las palabras por fijación por el ancho medio de una palabra de **ese** texto con **esa** letra, en píxeles medidos, y el máximo de palabras es el pedido: un tope, no una cuenta (doc. 09 §11, G70).*

**48. Duración de un grupo**
- a) Suma de las duraciones individuales
- b) **Coste fijo más lineal en caracteres (`a + b·c`)**
- c) Igual que una palabra sola
- d) Configurable con **a** y **b** comparables

→ *Recomiendo **b** con **d**: es lo que hace comparables el modo grupos y el modo palabra a palabra al mismo WPM.*

✅ **Decidido: b + d** (20-09-2026, al abrir la fase 4). *Estado (21-09-2026): `FIXED_PLUS_LINEAR` por defecto y `PROPORTIONAL` disponible, congelada en `chunkTimingId`. Los dos modos apuntan al mismo objetivo, así que duran lo mismo al mismo WPM **cuando cabe**; si no, el bloque sale más lento, nunca más rápido (G63–G66).*

**49. Coste fijo de aparición de un grupo (el `a` de la fórmula)**
- a) 50 ms
- b) **80 ms**
- c) 120 ms
- d) Estimado a partir de los propios datos del usuario

→ *Recomiendo **b** de partida y **d** a partir de la fase 7: es exactamente el tipo de parámetro que los datos pueden estimar.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4; **d** a partir de la fase 7). *Estado (21-09-2026): 80 ms, sin exponer en Ajustes aunque el ajuste exista: se estimará de los datos (G82).*

**50. ¿Se permite partir una frase entre dos grupos?**
- a) Sí, sin penalización
- b) **Sí, con penalización en el coste**
- c) No: los grupos nunca cruzan el final de frase
- d) No cruzan el final de párrafo, sí el de frase

→ *Recomiendo **b + d**.*

✅ **Decidido: b + d** (20-09-2026, al abrir la fase 4). *Estado (21-09-2026): cruzar un final de frase cuesta 4,0 por cada uno, una conjetura 🟦 de la fase; el de párrafo es una frontera dura (G62).*

**51. Palabras funcionales al final de grupo** (`de`, `y`, `la`…)
- a) Se penaliza fuerte: quedan feas colgando
- b) Penalización media
- c) No se penaliza
- d) Se prohíbe

→ *Recomiendo **b**. Prohibirlo fuerza cortes peores en otro sitio.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): `functionWordPenalty` = 3,0, el valor de doc. 04 §4.2.*

**52. Máximo de palabras por fijación**
- a) 4
- b) **6**
- c) 8
- d) Sin límite, solo el ancho

→ *Recomiendo **b**. Pasar de ahí contradice lo que sabemos de la amplitud perceptiva (doc. 01 §1) y el propio encargo pide no asumir capacidades arbitrarias.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): 6, en `FixationLimits`, el mismo tope que aplican `coherent()` y el `Chunker`.*

**53. Progresión de fijaciones por línea en el modo 5**
- a) 3 → 2 → 1
- b) **3 → 2, y 1 solo si la comprensión aguanta**
- c) 4 → 3 → 2
- d) Adaptativo, sin números fijos

→ *Recomiendo **b**. Una fijación por línea en un móvil vertical es prácticamente lectura normal, y está bien que lo sea.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): de 1 a 3 fijaciones por renglón, a mano. La progresión la propondrá el adaptativo de la fase 5, que es el que sabe si la comprensión aguanta.*

---

## §8 · Lectura convencional y guías

**54. 🟠 ¿Marcapasos en el modo convencional?** *(afecta a la condición de control)*
- a) No, nunca: la condición de control debe ser lectura pura
- b) Sí, opcional y desactivado por defecto
- c) Sí, activado por defecto
- d) **Dos modos separados: "convencional" y "convencional con marcapasos"**

→ *Recomiendo **d**. Que sean dos condiciones distintas en el modelo de datos, no un ajuste, evita mezclarlas en el análisis.*

*Estado (20-09-2026): la fase 3 estrena un modo 1 mínimo para la línea base, **sin** marcapasos. La decisión sigue abierta y es de la fase 4, que es la que trae la lectura convencional entera.*

✅ **Decidido: d** (20-09-2026, al abrir la fase 4). *Estado (21-09-2026): `CONVENTIONAL_PACED` es un modo propio en la sesión y en el bloque, con su botón en la ficha y su etiqueta de P2; la línea base no lo admite, y las estadísticas lo promedian aparte (doc. 09 §11, G86 y G90).*

**55. Aspecto del marcapasos**
- a) Línea horizontal que desciende
- b) Resalte que avanza por la línea
- c) Atenuación progresiva de lo ya leído
- d) Barra lateral de progreso de la página

→ *Recomiendo **b**, que es el mismo mecanismo del modo 5 y ahorra código.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): el marcapasos es el resalte del modo 5 con una fijación por renglón, al WPM de partida de los ajustes hasta que el adaptativo de la fase 5 fije un objetivo. No pasa la página (G86).*

**56. Medida de línea en lectura convencional**
- a) Todo el ancho disponible
- b) **60–70 caracteres por línea**
- c) 45–55 caracteres
- d) Configurable

→ *Recomiendo **b**, que es donde converge la tipografía de lectura.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): tope de 620 dp, que es para tablets: en un móvil manda la pantalla y salen unos 45 caracteres (doc. 09 §10, G58).*

**57. Paginación**
- a) Desplazamiento continuo
- b) **Páginas con transición instantánea**
- c) Páginas con animación
- d) Desplazamiento automático a velocidad constante

→ *Recomiendo **b**. El desplazamiento continuo introduce una variable de control motor que no queremos medir.*

✅ **Decidido: b** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): páginas sin animación en los modos 1 y 5, con la misma maquetación; en el 1 se pasan deslizando (G83).*

✅ **El lector cómodo de la fase 11 pagina con animación, y se puede quitar** (16-10-2026): un deslizamiento corto, o la página de golpe si se apaga en «Aa», y la sesión congela cuál (doc. 09 G588). Ese lector no mide nada, así que la animación no estorba a ninguna medida; los modos 1 y 5 siguen en la **b**, sin animación y con su maquetación de siempre (G602).

**58. ¿Se registra dónde está mirando el usuario en el modo convencional?**
- a) No se puede sin eye tracking
- b) Se estima por la página visible
- c) Toques en la pantalla como marcadores manuales de "aquí me perdí"
- d) Nada: solo tiempo total y comprensión

→ *Recomiendo **c**. Un toque para marcar "he releído esto" es la versión barata de una regresión, y es el dato que el doc. 01 §2.4 dice que más importa.*

✅ **Decidido: c** (20-09-2026, al abrir la fase 4, sin preguntar (§180c)). *Estado (21-09-2026): un toque es un `REREAD_MARK` con la primera palabra de la página a la vista, y no suma a los retrocesos (G85).*

---

## §9 · Ingesta de texto

**59. 🟠 Librería de PDF**
- a) **PdfBox-Android** — texto con coordenadas, ~8 MB, mantenimiento lento
- b) pdfium vía ComposePdf — más moderna, verificar extracción posicional
- c) `PdfRenderer` del sistema más OCR siempre — sin dependencias, mucho peor
- d) Probar **a** y cambiar a **b** si pesa o falla

→ *Recomiendo **d**. Sin coordenadas no hay detección de encabezados, y sin eso el PDF es inservible.*

✅ **Decidido: d** (19-09-2026). PdfBox-Android 2.0.27.0 (enero de 2023, sobre PDFBox 2.0.27; unos 3,2 MB) detrás de un puerto propio que devuelve un `DocumentModel`: cambiar a pdfium solo tocaría `:data:ingest-pdf`.

**60. Si el PDF viene escaneado**
- a) Se rechaza con un mensaje
- b) **Se ofrece OCR con ML Kit y se marca la calidad como reducida**
- c) Se hace OCR sin avisar
- d) Se rechaza y se sugiere buscar el EPUB

→ *Recomiendo **b**.*

✅ **Decidido: detectar, sin OCR en la fase 2** (19-09-2026). El PDF escaneado se detecta (menos de 50 caracteres por página en 3 páginas) y la app lo dice. ML Kit no es software libre (lo rigen los términos de Google), y la app se publica con GPL-3.0 y solo con bibliotecas de licencia permisiva (doc. 02 §1.3): el motor de OCR se decide cuando llegue, entre Tesseract4Android (Apache-2.0) y ML Kit.

**61. Sesiones con texto obtenido por OCR**
- a) Cuentan como cualquier otra
- b) **Cuentan como entrenamiento pero se excluyen del análisis experimental**
- c) Se prohíben
- d) Cuentan con un aviso visible

→ *Recomiendo **b + d**.*

⏳ **Espera al OCR** (19-09-2026): sin OCR no hay sesiones con texto obtenido por OCR.

**62. Palabras cortadas por guion: nivel de confianza para unir automáticamente**
- a) Unir siempre
- b) **Unir con confianza ≥ 0,7 y marcar el resto para revisión**
- c) Preguntar siempre
- d) No unir nunca; dejarlo al usuario

→ *Recomiendo **b**.*

✅ **Decidido: b** (19-09-2026, por recomendación).

**63. Notas al pie**
- a) Se eliminan
- b) **Se separan del flujo y quedan accesibles**
- c) Se leen al final del capítulo
- d) Se leen donde aparecen

→ *Recomiendo **b**.*

✅ **Decidido: b** (19-09-2026, por recomendación).

**64. Bibliografía y referencias**
- a) Se eliminan automáticamente
- b) **Se detectan y se ofrece excluirlas**
- c) Se conservan
- d) Se conservan pero no cuentan para el WPM

→ *Recomiendo **b**.*

✅ **Decidido: b** (19-09-2026, por recomendación).

**65. Títulos de sección**
- a) Se eliminan
- b) **Se conservan como segmentos y se excluyen del recuento del cuerpo**
- c) Se leen a menor velocidad
- d) Se leen normal

→ *Recomiendo **b + c**.*

✅ **Decidido: b** (19-09-2026). El título es la etiqueta del segmento: se enseña antes del trozo, no se presenta en el RSVP y no cuenta como palabra del cuerpo. **c**, leerlo más despacio, pediría un campo nuevo en el snapshot y cambios en el motor; queda sin hacer.

**66. EPUB**
- a) Parser propio mínimo (ZIP + Jsoup)
- b) Readium kotlin-toolkit
- c) Sin EPUB
- d) **Parser propio, con Readium como plan B**

→ *Recomiendo **d**. Solo necesitamos texto y capítulos; Readium es un lector completo.*

✅ **Decidido: d** (19-09-2026, por recomendación). Llega con el EPUB, en la fase 9.

✅ **Revisado al abrir la fase 9** (30-09-2026): el EPUB **sale del plan** por decisión tuya. El analizador propio queda descrito en doc. 05 §2.2 y sin hacer; si algún día hace falta, esta decisión sigue valiendo.

✅ **Vuelve la d en la fase 11** (16-10-2026, decisión tuya): EPUB sin DRM con el analizador propio —ZIP, `XmlPullParser` y Jsoup, que solo lee cadenas y nunca abre una conexión (regla 7)—, en `:data:ingest-epub`, el módulo 44. Readium no ha hecho falta. Del EPUB salen los capítulos, la cursiva, la negrita, las citas, los cambios de escena, la serie y la portada; uno con DRM no se lee, y la importación lo dice. Las reglas y sus límites, en doc. 05 §2.2; las decisiones, doc. 09 G598–G601 y G688–G703.

**67. ¿Compartir texto desde otras apps?** (`ACTION_SEND` / `PROCESS_TEXT`)
- a) No
- b) **Sí, desde la fase 1**
- c) A partir de la fase 2
- d) Solo el portapapeles

→ *Recomiendo **b**. Veinte líneas y es la vía de entrada que más se acaba usando.*

✅ **Decidido: b** (19-09-2026, por recomendación), aunque llega en la fase 2: la fase 1 no lo incluyó.

✅ **En la fase 11**: «compartir con Lectio» admite también un EPUB (`application/epub+zip`, doc. 09 G601).

---

## §10 · Biblioteca y textos

**68. Tamaño del trozo de entrenamiento**
- a) 300–400 palabras (~60 s a 400 WPM)
- b) **400–600 palabras (~90 s)**
- c) 800–1000 palabras
- d) Configurable, con **b** por defecto

→ *Recomiendo **d**. La comparabilidad entre bloques es lo que permite comparar sesiones.*

✅ **Decidido: d** (19-09-2026, por recomendación): 400–600 palabras por defecto, configurable en Ajustes. No va al snapshot: no cambia la presentación, y cada segmento guarda sus palabras.

**69. ¿Los trozos respetan siempre el final de párrafo?**
- a) Sí, aunque queden desiguales
- b) Sí, salvo párrafos muy largos, que se parten por frase
- c) No: tamaño fijo exacto
- d) Se parte por frase siempre

→ *Recomiendo **b**.*

✅ **Decidido: b** (19-09-2026, por recomendación).

**70. Progreso dentro de un libro**
- a) Se recuerda dónde te quedaste
- b) Se recuerda y se propone seguir
- c) Cada sesión empieza donde tú digas
- d) **Se recuerda, y se propone seguir o repetir el trozo anterior**

→ *Recomiendo **d**: releer lo de ayer es una prueba de retención gratis.*

✅ **Decidido: d** (19-09-2026, por recomendación).

✅ **Precisado en la fase 9** (30-09-2026), al leer libros de corrido. «Dónde te quedaste» es ahora **una palabra**, no solo un trozo: la siguiente a la última que se vio de ese trozo, sacada de los fragmentos ya guardados y no de una columna nueva (doc. 09 G450). Y **releer a medias un trozo que ya estaba leído no mueve el marcador**: no es dónde te quedaste en el libro, y se sigue por el primer trozo sin leer tras el último leído (G451). «Repetir el trozo anterior» sigue a un toque en la ficha, trozo a trozo y con sus preguntas.

✅ **En la fase 11** (16-10-2026, decisión tuya): **un solo marcador** para las páginas del lector cómodo y el RSVP de corrido. Leer en páginas lo mueve; «Entrenar desde aquí» empieza en la primera palabra de la página; y al parar el RSVP vuelves a la página de la palabra donde llegaste. Reabrir el libro vuelve al marcador del libro y no a la última página releída, como en la fase 9 (doc. 09 G582, G605, G627). «Repetir» sigue en la ficha, en la pestaña «Medir».

**71. Etiquetado de género**
- a) Automático siempre
- b) **Automático con confirmación del usuario al importar**
- c) Manual siempre
- d) Automático, corregible después

→ *Recomiendo **b**. Un género puesto a mano vale más que uno adivinado a la hora de agrupar resultados.*

✅ **Decidido: b** (19-09-2026, por recomendación). La revisión propone un género; si el usuario lo deja como está se guarda `genreAssignedBy = HEURISTIC`, y si elige uno, aunque sea el mismo, `USER`.

**72. Búsqueda en la biblioteca**
- a) Por título y autor
- b) **Texto completo con FTS5**
- c) Sin búsqueda
- d) Texto completo y filtros combinados

→ *Recomiendo **a** en la v1 y **d** cuando haya más de treinta textos.*

✅ **Decidido: a en la fase 2, d con más de treinta textos** (19-09-2026). Cuando llegue la búsqueda en el texto completo será con FTS4: Room solo genera tablas FTS3 y FTS4, y el SQLite del sistema no garantiza FTS5 (corrige doc. 05 §6).

✅ **En la fase 11**: la biblioteca nueva sigue buscando por título y autor, con los filtros de género y dificultad en una hoja (doc. 09 G662). Buscar **dentro de un libro**, en el lector cómodo, es otra cosa: recorre su texto sin mayúsculas ni tildes, sin FTS (G611).

---

## §11 · Comprensión y corpus

**73. 🔴 Tamaño del corpus curado inicial** *(el cuello de botella real)*
- a) 6 textos × 2 variantes × 6 preguntas = 72 ítems
- b) **12 textos × 2 variantes × 6 preguntas = 144 ítems**
- c) 20 textos × 3 variantes = 360 ítems
- d) Empezar con **a** y crecer

→ *Recomiendo **b**. Con **a** no hay variedad de géneros para el test de transferencia; **c** es un mes de trabajo antes de poder entrenar.*

✅ **Decidido: b** (17-09-2026, por recomendación).

**74. ¿Quién escribe los ítems del corpus?**
- a) Tú, a mano, desde cero
- b) **Borrador con LLM, revisión tuya contra los tres filtros del doc. 06 §2.3**
- c) LLM sin revisar
- d) Reutilizar tests de comprensión publicados (verificar licencia)

→ *Recomiendo **b**. Es lo que hace viable el corpus sin renunciar a la calidad A.*

✅ **Decidido: b** (20-09-2026, por recomendación): el borrador se redacta aquí y la revisión contra los tres filtros del doc. 06 §2.3 es tuya, en tandas de dos textos. Un ítem sin revisar no entra como calidad A, lo haya escrito quien lo haya escrito (doc. 06 §2.4).

**75. Número de opciones por pregunta**
- a) 3 — azar al 33 %
- b) **4** — azar al 25 %
- c) 5 — azar al 20 %, más difícil escribir distractores
- d) Verdadero/falso — azar al 50 %, inservible

→ *Recomiendo **b**.*

✅ **Decidido: b** (20-09-2026, por recomendación): cuatro opciones, azar al 25 %, que es el que descuenta `corrected()` del doc. 04 §7.1.

**76. 🟠 ¿Se corrige la comprensión por azar?**
- a) No: se usa la proporción bruta
- b) **Sí internamente, mostrando la bruta al usuario**
- c) Sí y se muestra la corregida
- d) Se muestran ambas

→ *Recomiendo **b**. Un 60 % bruto es un 47 % corregido, y la diferencia importa justo en el rango que nos interesa.*

✅ **Decidido: b** (20-09-2026). La sesión guarda las dos, `comprehension` bruta y `comprehensionCorrected`; el resumen enseña la bruta, que es la escala del objetivo del 85 % (§175a), y la corregida alimenta la velocidad efectiva y, en la fase 5, la curva psicométrica.

**77. Preguntas por bloque de entrenamiento**
- a) 4
- b) **6**
- c) 8
- d) 6 en entrenamiento, 10–12 en línea base y experimentos

→ *Recomiendo **d**.*

✅ **Decidido: d** (20-09-2026, por recomendación): 6 ítems que puntúan por conjunto en entrenamiento y 10–12 en línea base, transferencia y experimentos, que son dos conjuntos del mismo texto (doc. 06 §2.5). La trampa de §78 va además de esos 6 y no puntúa.

**78. Pregunta trampa (cuya respuesta no está en el texto)**
- a) No usarla
- b) **Una por conjunto, fuera del porcentaje, como detector de adivinanza**
- c) Una por conjunto, contando en el porcentaje
- d) Una de cada dos conjuntos

→ *Recomiendo **b**.*

✅ **Decidido: b** (20-09-2026). Y es un **campo**, no un séptimo tipo de pregunta: el JSON del corpus lleva `"trap": true` junto al tipo real del ítem, y se guarda en `QuestionEntity.isTrap` (doc. 03 §2.5). Así la tabla de pesos del doc. 06 §6 y el enum que persiste Room se quedan como están, y un lector que ignore el campo no puede colar la trampa en el porcentaje.

**79. Valoración de confianza (1–4) tras cada respuesta**
- a) No
- b) **Sí, activable y activada por defecto**
- c) Sí, obligatoria
- d) Solo en sesiones experimentales

→ *Recomiendo **b**. Alarga el test unos segundos y permite distinguir saber de acertar.*

✅ **Decidido: b** (20-09-2026, por recomendación): activada por defecto y desactivable. El ajuste es `optional` en el proto, así que «sin valor» se distingue de «desactivada» y cambiar el valor por defecto no pisa una elección ya hecha.

✅ **Excepción deliberada, desde la fase 9** (30-09-2026): **el cuestionario del libro no pide la seguridad**, esté como esté este ajuste. La escala existe para separar el azar dentro de una **medida**, y las preguntas del libro no lo son: no entran en ninguna media, no mueven el adaptativo y viven en sus propias tablas, fuera de `answer` (doc. 08 §8, doc. 09 G489 y G494). Pedirla alargaría cada pregunta para filtrar algo que no se usa. El tiempo de cada respuesta sí se guarda.

**80. Si el generador local no consigue ítems suficientes**
- a) Se muestran los que haya
- b) **Se marca "comprensión no medida" y no se puntúa**
- c) Se rellena con preguntas de detalle
- d) Se usa el LLM si está activado

→ *Recomiendo **b**. Una medida falsa envenena el modelo adaptativo durante semanas.*

✅ **Decidido: b** (20-09-2026, por recomendación).

**81. Peso de los tipos de pregunta**
- a) Todos igual
- b) **Idea principal e inferencia pesan más (1,5)**
- c) Solo cuentan literal y detalle (más objetivas)
- d) Configurable con **b** por defecto

→ *Recomiendo **d**. Con pesos iguales se puede mantener el 90 % reconociendo vocabulario sin entender el argumento.*

✅ **Decidido: d** (20-09-2026, por recomendación): los pesos del doc. 06 §6 por defecto, configurables en Ajustes y congelados sesión a sesión en `SessionConfigSnapshot.questionTypeWeights`, que existe desde la fase 1.

**82. ¿Se puede volver al texto tras ver las preguntas?**
- a) No, nunca
- b) Sí, pero la respuesta se marca como "consultada"
- c) Solo tras responder, para ver la corrección
- d) **No durante el test; sí después, con la respuesta correcta señalada en el texto**

→ *Recomiendo **d**: ver dónde estaba la respuesta es la parte formativa del test.*

✅ **Decidido: d** (20-09-2026, por recomendación).

---

## §12 · Línea base, niveles y adaptativo

**83. 🔴 Primera sesión** *(hueco H4 — el más urgente)*
- a) Se entra directamente a entrenar
- b) **Sesión de línea base obligatoria antes de poder entrenar**
- c) Línea base recomendada, saltable
- d) Línea base repartida en las tres primeras sesiones

→ *Recomiendo **b**. La línea base solo se puede medir una vez, antes de entrenar. Si se improvisa, todo el edificio experimental se queda sin punto de referencia.*

✅ **Decidido: b** (17-09-2026, por recomendación).

**84. 🔴 Contenido de la sesión de línea base**
- a) Un texto en modo convencional con 10 preguntas
- b) **Dos textos convencionales de géneros distintos, 10 preguntas cada uno**
- c) Un texto por cada uno de los cinco modos
- d) **b** más un ejercicio de campo visual y uno de procesamiento

→ *Recomiendo **d**: unos 20 minutos que te dan el punto de partida de todas las series del dashboard.*

✅ **Decidido: d** (17-09-2026, por recomendación).

*Estado (20-09-2026): la línea base entra **parcial** en la fase 3. Los dos textos de **b** se leen con un modo 1 mínimo —texto maquetado y cronometrado— que la fase 3 estrena para esto; los dos ejercicios que añade **d** esperan a la fase 6, que es cuando existen (doc. 08 §8).*

*Estado (24-09-2026, fase 6): **hecha entera**. Es una sesión con plan de seis pasos —los dos textos en el modo 1 con sus diez preguntas, el campo visual y el elemento distinto—, que planifica `PlanBaselineSession` y lleva el mismo anfitrión que la completa y la corta (`docs/07` §6.2). Se abre desde la tarjeta del perfil (doc. 07 §6). Los diez ítems de **b** son **las dos variantes curadas del texto a la vez**, sin reparto (doc. 06 §2.4 y §7). **Lo que falta sigue siendo A5**: mientras el corpus no esté firmado, la regla de oro no admite sus preguntas, la comprensión sale «sin medir», el perfil no escribe la línea base y la pantalla lo dice antes de empezar.*

**85. ¿Se repite la línea base antes de empezar, para estimar el efecto de práctica?** (doc. 08 §4.4)
- a) No
- b) **Sí: dos líneas base separadas por una semana, sin entrenar entre medias**
- c) Sí, separadas por un día
- d) Se recomienda pero no se obliga

→ *Recomiendo **b** si vas a tomarte en serio la parte experimental. Cuesta dos sesiones y te dice cuánto de la "mejora" es simplemente práctica de hacer tests.*

✅ **Decidido: b, sin bloquear** (20-09-2026). Dos líneas base separadas por una semana. La primera es obligatoria y es la que desbloquea el entrenamiento (§83b); la segunda se propone a los siete días y no se impone. Al pie de la letra, «sin entrenar entre medias» obligaría a la app a bloquear el entrenamiento una semana entera, y eso se descartó: si se entrena antes, la segunda línea base queda registrada como contaminada para el efecto de práctica, que es lo que el doc. 08 §4.4 necesita saber.

*Estado (24-09-2026, fase 6): **hecho**. La ronda que toca es la de líneas base **medidas** más una, hasta dos; los textos de cada ronda son los reservados que quedan sin leer —empezar a leer uno ya lo gasta—, de géneros distintos, y la primera los gasta. La segunda se ofrece a los siete días de la primera y la tarjeta del perfil dice la fecha si todavía no toca. **La contaminación no se guarda en ninguna columna**: se deduce de las sesiones de entrenamiento que hay entre las dos rondas (`BaselineRounds.contaminatedBetween`), que es donde ya está el hecho, y la tarjeta lo dice, también con las dos rondas medidas. El perfil conserva la **primera** ronda medida como referencia y la segunda no la sustituye: su resultado vive en sus pasos.*

**86. Objetivo de comprensión por defecto**
- a) 80 %
- b) **85 %**
- c) 90 %
- d) 75 %

→ *Recomiendo **b**.*

✅ **Decidido: b** (20-09-2026, por recomendación): 85 % en escala bruta (§175a). Ya es el valor por defecto de `UserPreferences.comprehensionTarget`.

**87. Observaciones mínimas antes de usar la curva psicométrica**
- a) 5
- b) **8**
- c) 12
- d) 15

→ *Recomiendo **b**, con las reglas simples gobernando hasta entonces.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). Ocho observaciones **en la ventana del bucket**, contadas en bruto también con la vida media del ajuste (doc. 04 §6.2).

**88. Tope de variación entre sesiones consecutivas**
- a) 10 %
- b) **15 %**
- c) 20 %
- d) Sin tope

→ *Recomiendo **b**. Si el modelo propone más, el modelo se ha equivocado.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). El 15 % se mide sobre el objetivo anterior, en las dos direcciones, y se aplica antes del tope de fatiga; solo lo incumplen los límites del lector (`minWpm`, `maxWpm`), que mandan (doc. 04 §6.3).

**89. Sesiones de sondeo por encima del techo**
- a) Nunca
- b) **Una de cada cinco**
- c) Una de cada tres
- d) Solo cuando se detecta meseta

→ *Recomiendo **b + d**.*

✅ **Decidido: b + d, leídos como doc. 04 §6.5** (21-09-2026, al abrir la fase 5, preguntado por ser compuesta): solo con meseta detectada, una de cada cinco sesiones del bucket, al 115 % de la velocidad sostenible, por contador determinista (`sessionsSinceProbe`) y nunca por sorteo. El sondeo es un **papel de la sesión** (`session.role = PROBE`, doc. 03 §2.3); su observación entra en la curva y no toca las rachas de §6.3 ni cuenta para los niveles.

**90. ¿Se puede saltar de nivel?**
- a) No, nunca
- b) **No en el programa estructurado, pero el modo libre siempre está disponible**
- c) Sí, con aviso
- d) Sí, tras superar una prueba de nivel

→ *Recomiendo **b**, que es lo que ya asume el diseño. **d** es una buena adición para la fase 6.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). «Cambiar de nivel» solo entre los desbloqueados (`ChangeCurrentLevel`); el modo libre sigue siempre disponible y sus sesiones no cuentan para desbloquear.

**91. Si la comprensión cae por debajo del 70 % tres sesiones**
- a) Se baja de nivel automáticamente
- b) **Se propone bajar**
- c) No pasa nada
- d) Se baja la velocidad pero no el nivel

→ *Recomiendo **b**.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). Tres sesiones del programa **seguidas** por debajo del 70 % bruto (🟦: el documento no dice «seguidas»); la app propone y no baja sola, y tras bajar no vuelve a subir por sí misma aunque el nivel superior siga superado: se sube a mano (doc. 07 §6).

**92. ¿Cuántos buckets (modo × género)?**
- a) Uno por combinación: 10 modos × 10 géneros = 100, casi todos vacíos
- b) **Agrupados: 4 familias de modo × 4 familias de género = 16**
- c) Solo por modo
- d) Solo uno global

→ *Recomiendo **b**. Con 100 buckets ninguno llegaría nunca a las 8 observaciones que necesita la curva.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). Las familias, que este documento no fijaba (`ModeFamily` y `GenreFamily` en `:core:model`, con un test que rompe al añadir un valor sin mapear): modo → **palabra a palabra** (`RSVP`, `RSVP_ORP`), **grupos** (`CHUNKED`), **página con ritmo** (`GUIDED_FIXATIONS`, `CONVENTIONAL_PACED`) y **página sin ritmo** (`CONVENTIONAL`, `SPEED_TEST`); `PERIPHERAL_DRILL`, `COMPREHENSION_TEST`, `ADAPTIVE` y `SKIMMING` no tienen bucket. Género → **narrativa** (`NARRATIVA_SENCILLA`, `LITERATURA`), **informativo** (`DIVULGACION`, `NOTICIAS`), **argumentativo** (`ENSAYO`, `FILOSOFIA`) y **especializado** (`ACADEMICO`, `TECNICO`, `CIENTIFICO`, `JURIDICO`). Los buckets son solo del controlador: las estadísticas y los experimentos siguen separando por modo.

---

## §13 · Retención

**93. Ventanas de retención**
- a) Solo inmediata
- b) Inmediata + 24 h
- c) **Inmediata + 10 min + 24 h + 7 días**
- d) Inmediata + 10 min + 24 h

→ *Recomiendo **c**, con la de 7 días opcional. Es la medida más valiosa del sistema y la que menos apps tienen.*

✅ **Decidido: c** (17-09-2026, por recomendación).

**94. Notificación de la prueba de 24 h**
- a) Notificación a la misma hora del día siguiente
- b) **Notificación a una hora que elija el usuario**
- c) Sin notificación: aparece al abrir la app
- d) Notificación y, si no responde, recordatorio único

→ *Recomiendo **b**.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): la notificación de la prueba de 24 h sale a una hora que elige el usuario, guardada en `UserSettings`. Por defecto no hay ninguna: solo se programa si las pruebas diferidas están activadas (§141b).

**95. Ventana de gracia de una prueba diferida**
- a) Estricta: fuera de plazo, se descarta
- b) **Se acepta y se registra el retraso real, agrupando aparte**
- c) ±6 h
- d) Se acepta hasta el doble del retraso nominal

→ *Recomiendo **b**.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): una sonda respondida fuera de plazo se acepta y se guarda su **retraso real** —`completedAt` menos `scheduledFor`—, no el nominal, y se agrupa aparte en la tarjeta de retención. El umbral a partir del cual una sonda de 24 h deja de contar como tal no lo da ningún documento: lo fija la fase 7 y queda escrito en `docs/09` §13.

**96. Si el usuario ignora las pruebas de retención**
- a) Se le insiste
- b) **Nada: no cuentan como fallo y la app no vuelve a pedirlo**
- c) Se penaliza el nivel
- d) Se desactivan tras tres omisiones

→ *Recomiendo **b + d**. Convertir la retención en una racha garantiza respuestas sin leer.*

✅ **Decidido: b + d** (24-09-2026, preguntada por compuesta, fase 7): una sonda sin responder queda con `completedAt = null`, **no cuenta como fallo** y la app no vuelve a pedir *esa*; tras tres omisiones seguidas las pruebas diferidas se desactivan solas. Las dos mitades no se contradicen porque la **b** es por sonda y la **d** es global. La desactivación deja constancia en Ajustes, para que no desaparezca en silencio.

**97. Variantes de preguntas para las pruebas diferidas**
- a) Las mismas preguntas
- b) **Variante paralela nunca usada**
- c) Preguntas generadas en el momento
- d) Un subconjunto de las originales

→ *Recomiendo **b**. Repetir las mismas mide memoria de la prueba, no del texto.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): cada ventana usa una variante paralela nunca usada. Repetir las mismas preguntas mediría memoria de la prueba y no del texto.

---

## §14 · Interfaz, controles y casos límite

**98. 🔴 Gesto principal de pausa**
- a) **Toque en cualquier sitio**
- b) Toque en el centro
- c) Botón visible
- d) Toque en cualquier sitio salvo en los bordes

→ *Recomiendo **d**, con una zona muerta de 48 dp abajo para no chocar con el gesto del sistema.*

✅ **Decidido: d** (17-09-2026, por recomendación).

**99. Deslizar arriba/abajo**
- a) Cambia el WPM
- b) Cambia el tamaño de fuente
- c) Sale del lector
- d) Cambia el WPM; para salir, el botón atrás

→ *Recomiendo **a/d**, que es lo mismo.*

✅ **Decidido: d** (18-09-2026): arriba sube y abajo baja el WPM, un paso cada vez; para salir, el botón atrás.

**100. Botones de volumen**
- a) Sin usar
- b) **± WPM, activable en ajustes**
- c) Avanzar/retroceder
- d) Pausa

→ *Recomiendo **b**, desactivado por defecto. Con el móvil en un soporte cambia mucho la experiencia.*

**101. Vibración al confirmar acciones**
- a) No
- b) **Sí, breve, desactivable**
- c) Sí, siempre
- d) Solo en errores

→ *Recomiendo **b**.*

**102. Sonido**
- a) Nunca
- b) Clic opcional de metrónomo
- c) Sonido al terminar el bloque
- d) Sonido opcional al terminar

→ *Recomiendo **a**, con **d** opcional. El metrónomo sonoro es interesante pero introduce una variable sin controlar.*

✅ **Decidido: a** (18-09-2026). Sin el sonido opcional al terminar.

**103. 🟠 Sesión interrumpida** *(hueco H7)*
- a) Se descarta
- b) **Se guarda hasta donde llegó, marcada como incompleta, y no cuenta para estadísticas**
- c) Se guarda y cuenta
- d) Se ofrece retomarla donde se quedó

→ *Recomiendo **b + d**: retomable durante 30 minutos, después se cierra como incompleta.*

✅ **Decidido: b + d** (17-09-2026, por recomendación).

✅ **Precisado el 23-09-2026, al abrir la fase 6:** los 30 minutos cuentan desde el último bloque guardado, no desde `startedAt`, en todas las sesiones. Con la sesión completa de 27 minutos (doc. 07 §7.1), contar desde el comienzo dejaba cinco minutos para retomar una sesión interrumpida en el minuto 25.

✅ **Hecho el 24-09-2026, y es algo más:** cuentan desde la **última actividad guardada**, que es el mayor de tres instantes —el comienzo de la sesión, el cierre de un fragmento y el final de un paso—, con una subconsulta en `latestOpenSince` y `openBefore` y sin columna nueva (doc. 03 §2.3). Hacía falta: una sesión con plan cuyo último paso terminado es un ejercicio o el calentamiento no deja ningún fragmento, así que «desde el último bloque guardado» la habría dejado sin retomar. `canResume` admite las sesiones con plan, que se retoman por su **primer paso pendiente** desde su anfitrión (doc. 07 §7); una del modo 1 sigue sin retomarse nunca.

✅ **Precisado en la fase 9** (30-09-2026), para leer un libro de corrido: **la ventana no cambia, y lo que pasa fuera de ella tiene nombre**. Dentro de los 30 minutos, «Seguir leyendo» retoma **la misma** sesión abierta de ese trozo, que todavía puede completarse. Fuera, la sesión vieja se cierra incompleta, como siempre, y se abre otra que **empieza en la palabra exacta** donde te quedaste: una **continuación**. Una continuación hereda como vistas las palabras de antes sin contarlas, así que puede terminar el trozo, pero **nunca es completa** —`completed` sigue siendo «vio el trozo entero en esta sesión»—: si llega al final se cierra con `continuedToEnd` (v11), que deja el trozo leído para el libro y fuera de toda medida, porque sus preguntas serían sobre palabras leídas otro día (doc. 03 §2.3, doc. 09 G447). Ampliar la ventana se descartó: una sesión que dura días no describe ni un dispositivo ni una sentada. Una continuación abierta que no llegó a guardar ningún fragmento se retoma en la palabra del marcador, no en la primera (G449).

✅ **Arreglado el 02-10-2026, en la auditoría posterior a la fase 9: la ventana se mira también donde no se miraba.** Lo decidido era esto desde el primer día y el código lo cumplía solo al entrar por el inicio. Lo que faltaba, y ya está: (1) hay **una sola función** que cierra lo caducado, `SessionLifecycle.closeExpired()` —las abiertas sin actividad desde hace más de 30 minutos, cerradas con `completed = false`—, y la llaman ahora el anfitrión de una sesión con plan, los ejercicios, el cuestionario de un paso, el lector en los modos 2–5 y el modo 1, y no solo `resumable()`; (2) **una pantalla restaurada tras matar el proceso ya no retoma sin mirar el reloj**: antes, volver a la app seis horas después seguía la sesión como si no hubiera pasado nada y la guardaba completa; (3) una sesión **cerrada por caducidad** se trata como un paso que ya no está —el lector sale con `StepDone`, el cuestionario con `Gone`— y no como un error; y (4) **al retomar se relee el mismo trozo con su modo y su nivel**: «Retomar» desde el inicio no lleva ni la guía ni el nivel, así que una sesión del programa caducada se releía como libre en RSVP. Y el lector restaurado recuerda **qué sesión abrió** (`"reader.openedSessionId"` en el `SavedStateHandle`): sin esa clave, morir en el resumen de un trozo abría otra lectura en la palabra 0 y dejaba la anterior abierta.

✅ **Precisado el 07-10-2026, al instalar en el móvil: tampoco se retoma una sesión abierta con otra versión de la app**, aunque esté dentro de los 30 minutos. Se cierra como incompleta, igual que una caducada, en la misma `closeExpired`, porque lo leído en ella con el código nuevo quedaría bajo el `appVersionCode` de la sesión, que es el de cuando se abrió (doc. 02 §7.2, doc. 09 G571). Y el calentamiento, que no la miraba, la mira ahora antes de anotarse (G572).

**104. Si llega una llamada o la app pasa a segundo plano**
- a) Pausa automática
- b) **Pausa automática y, al volver, cuenta atrás de 3**
- c) Sigue corriendo
- d) Termina el bloque

→ *Recomiendo **b**, con el tiempo en segundo plano descontado del tiempo activo.*

✅ **Aplicada su recomendación desde la fase 1** (b): pausa automática, 3 · 2 · 1 al volver y el tiempo en segundo plano fuera del tiempo activo (doc. 07 §2.7, G17 y G87).

✅ **Precisado el 02-10-2026, en la auditoría posterior a la fase 9: lo que pausa es perder el foco, no solo pasar a segundo plano.** Con la cortina de notificaciones bajada, un diálogo del sistema encima o la pantalla partida, la app **no** pasa a segundo plano: el lector seguía presentando palabras detrás de la cortina y contándolas como leídas, y en el modo 1 ese rato contaba como tiempo de lectura de la condición de control. Ahora los dos leen el foco de la ventana (`LocalWindowInfo.isWindowFocused`) y lo tratan como el segundo plano: en el lector, la misma pausa automática —con 3 · 2 · 1 al volver, y sin punto de guardado, que ese sigue siendo del segundo plano—, y un diálogo propio o el panel no cuentan, porque ya pararon el reloj al abrirse. En el modo 1, las causas de ausencia son tres —segundo plano, **el diálogo de salir** y la ventana sin foco—, van en un conjunto y el cronómetro y el marcapasos corren solo cuando no hay ninguna; antes, el rato con el diálogo de salir abierto se cronometraba como lectura. Lo que queda, dicho: una ausencia que empieza entre `start()` y el primer fotograma —una ventana de un fotograma— se sigue descontando de más.

**105. La pantalla durante la lectura**
- a) Se mantiene encendida
- b) **Encendida y en modo inmersivo (sin barras)**
- c) Encendida, barras visibles
- d) Encendida, inmersivo y brillo fijado

→ *Recomiendo **b**. **d** es tentador pero cambiar el brillo del usuario es intrusivo.*

**106. Si el ahorro de batería está activo**
- a) Nada
- b) **Aviso antes de una sesión experimental de que limita la tasa de refresco**
- c) Se impide entrenar
- d) Aviso y la sesión se marca como no válida para análisis

→ *Recomiendo **d**.*

**107. Panel de control**
- a) Pulsación larga
- b) Deslizar desde el borde
- c) Botón que aparece al pausar
- d) **Pulsación larga, y también al pausar**

→ *Recomiendo **d**.*

*Estado (19-09-2026): la fase 1 solo tiene **a**; abrir el panel también al pausar queda pendiente (doc. 07 §2.7).*

✅ **Decidido: d** (20-09-2026, al abrir la fase 4, sin preguntar). *Estado (21-09-2026): la pausa enseña un botón «Abrir el panel», además de la pulsación larga. No se abre solo en cada pausa: el panel se cierra con 3 · 2 · 1 y cada pausa costaría tres segundos (doc. 09 §11, G91).*

---

## §15 · Diseño visual

**108. 🔴 Tema por defecto**
- a) Oscuro
- b) Claro
- c) **El del sistema**
- d) Preguntar en la primera sesión

→ *Recomiendo **c**, con oscuro como predeterminado dentro del lector aunque el sistema esté en claro (menos fatiga en sesiones largas). Se puede desacoplar.*

✅ **Decidido: c** (17-09-2026, por recomendación).

✅ **En la fase 11** (16-10-2026, decisión tuya): el lector cómodo abre en **sepia** (`#EDE4D3` / `#3A3226`), y en «Aa» se elige cualquiera de los cuatro temas del lector; la sesión congela el suyo. El lector de entrenamiento sigue en oscuro, y fuera de los lectores sigue el tema del sistema, ahora con la paleta de las maquetas (§113).

**109. Fuente por defecto**
- a) **Atkinson Hyperlegible**
- b) Inter
- c) Literata
- d) La del sistema

→ *Recomiendo **a**: diseñada para legibilidad, licencia libre, buenos diacríticos.*

✅ **Decidido: a** (18-09-2026), en su versión **Atkinson Hyperlegible Next**, para toda la app y para el lector. Va empaquetada en el APK desde el 19-09-2026 (OFL 1.1). La del sistema queda como opción y es la de las sesiones anteriores (doc. 07 §1.2).

✅ **En la fase 11** (16-10-2026, decisión tuya): **Literata** —OFL 1.1, redonda y cursiva, recortada al latín— va empaquetada **solo para el lector cómodo**, y es su letra de fábrica. No entra en la lista del lector de entrenamiento: sería otra condición. En el lector cómodo se puede elegir también Atkinson Hyperlegible Next, cuya cursiva sale sintética porque no tiene una propia, y lo dice, o la del sistema (doc. 09 G590).

**110. ¿Se incluye una monoespaciada?**
- a) No
- b) **Sí, como condición experimental** (anclaje ORP perfecto)
- c) Sí, como opción normal
- d) Sí y por defecto en RSVP

→ *Recomiendo **b**. Permite preguntar: ¿el ORP mejora si la métrica es exacta?*

✅ **Decidido: b** (18-09-2026), con **Atkinson Hyperlegible Mono**, empaquetada junto a la Next.

**111. Tamaño de fuente en RSVP**
- a) 28 sp
- b) **34 sp**
- c) 42 sp
- d) Calculado para que la palabra más larga del texto quepa

→ *Recomiendo **b**, con **d** como comprobación: si con 34 sp no cabe la palabra más larga, se baja automáticamente y se avisa.*

✅ **Decidido: b** (18-09-2026), leído como «34 sp **sin reducción automática**»: la comprobación de **d** no se hace, y una palabra que no cabe se parte por sílaba (§44b). El tamaño se puede cambiar en Ajustes y en el panel, y se congela en la sesión (doc. 07 §1.2).

**112. Colores**
- a) Negro puro / blanco puro
- b) **Casi negro / casi blanco** (#101014 / #E8E6E1)
- c) Material You dinámico
- d) **b** más opción sepia y alto contraste

→ *Recomiendo **d**. El contraste máximo produce halación y acelera la fatiga, que es justo lo que queremos controlar.*

**113. Material You (color dinámico del fondo de pantalla)**
- a) Sí, en toda la app
- b) **Sí fuera del lector, nunca dentro**
- c) No
- d) Opcional

→ *Recomiendo **b**. Dentro del lector el color es una variable experimental, no una preferencia estética.*

✅ **Aplicada la b** hasta la fase 11, por recomendación (§180c): color dinámico fuera del lector, nunca dentro.

✅ **De b a c** (17-10-2026, decisión tuya, antes de la capa E de la fase 11): **sin color dinámico** en ninguna parte. Fuera de los lectores manda la paleta de las maquetas —papel `#F4F2ED`, tinta `#1A1A1E`, teja `#C0432A`—, con su variante oscura y un esquema propio para el alto contraste, blanco sobre negro con la teja `#E06C4A`. Con Material You, la tableta habría enseñado los colores del fondo de pantalla y nunca los aprobados; y sin el tercer esquema, «Alto contraste» habría salido igual que «Oscuro». Los lectores no cambian: tienen sus temas (doc. 09 G638).

**114. Animaciones**
- a) Ninguna en toda la app
- b) **Ninguna en el lector, discretas fuera**
- c) Las de Material por defecto
- d) Configurables

→ *Recomiendo **b**.*

✅ **En la fase 11**: el lector cómodo **sí anima** el paso de página, y se apaga en «Aa» (§57). «Ninguna en el lector» sigue valiendo para el lector de entrenamiento, que es el que mide (doc. 09 G613).

---

## §16 · Ejercicios

**115. 🟠 Distancia ojo-pantalla para los ejercicios de campo visual**
- a) Se asume 35 cm
- b) **El usuario la introduce una vez**
- c) Se estima con la cámara frontal (distancia interpupilar)
- d) **b** con **c** opcional, registrando cuál se usó

→ *Recomiendo **d**. Las medidas obtenidas con métodos distintos no se comparan en el mismo gráfico.*

✅ **Decidido: d** (17-09-2026, por recomendación).

✅ **En la fase 6, solo b** (23-09-2026, preguntado por ser 🟠): la distancia se introduce a mano, con un recordatorio antes de cada ejercicio de campo visual, y cada resultado guarda `eyeDistanceMethod = USER_ENTERED`. La **c** —cámara frontal con ML Kit, CameraX y el permiso de cámara, y la menos precisa— espera a la fase 10, con el eye tracking, que usa la misma cámara. La decisión **d** sigue en pie: el campo que distingue los métodos existe desde el primer resultado.

✅ **La cámara frontal llega con la fase 12, antes que con la 10** (16-10-2026): la de la tableta graba las sesiones de fuerza (§204), y el permiso `CAMERA` nace en `:data:strength`, con su guarda de origen en `:app`. El módulo de captura no se ata a la fuerza más de lo necesario, para que la fase 10 lo reutilice. **No cambia esta decisión**: la distancia a la pantalla de los ejercicios sigue siendo la que se introduce a mano.

*Estado (24-09-2026, fase 6): **hecho**. La distancia es un ajuste (Ajustes → Entrenamiento, de 20 a 80 cm, «sin introducir» hasta que se introduce) que **no va a `SessionConfigSnapshot`**: no cambia cómo se presenta un texto, y cada pasada guarda la suya en `drill_result.eyeDistanceCm` con `eyeDistanceMethod = USER_ENTERED` (doc. 03 §2.8 y §3). Si falta, la introducción del campo visual la pide y la guarda allí; si está, la recuerda y dice **cuántos grados caben** a la derecha del punto con esa pantalla y esa distancia, o que el nivel no cabe, y entonces no se puede empezar. Los grados salen de la densidad **física** (`xdpi`), no de los dp (doc. 04 §8.1). Las series de umbrales se separan por método, aunque hoy solo exista uno.*

**116. ¿Máscara tras el estímulo en los ejercicios de flash?**
- a) No
- b) **Sí, 100 ms**
- c) Sí, 50 ms
- d) Configurable

→ *Recomiendo **b**. Sin máscara el ejercicio mide memoria icónica, no percepción.*

✅ **Decidido: b** (23-09-2026, al abrir la fase 6, sin preguntar (§180c)): 100 ms de máscara tras cada estímulo, contados en fotogramas como el estímulo.

*Estado (24-09-2026, fase 6): **hecho**, en los ocho ejercicios. 100 ms redondeados a fotogramas enteros con un mínimo de uno: 6 a 60 Hz, 9 a 90, 12 a 120 y 14 a 144 (97,2 ms). La máscara es un **rayado dibujado** sobre el sitio de cada palabra y no un carácter, que dependería de la fuente. Una máscara **más corta** de lo pedido marca el ensayo (`SHORT_MASK`), en fotogramas o en tiempo; más larga no importa, porque lo que la máscara tiene que garantizar es que la imagen retiniana no se siga procesando. La pantalla de respuesta la sustituye un fotograma después de su final medido, así que el tiempo de respuesta se cuenta desde ahí (doc. 04 §8 y §8.1).*

**117. Asimetría del entrenamiento de campo visual**
- a) Simétrico izquierda/derecha
- b) **Asimétrico: más hacia la derecha** (doc. 01 §1)
- c) Solo hacia la derecha
- d) Configurable

→ *Recomiendo **b**. Un ejercicio simétrico gasta la mitad del esfuerzo donde no hay nada que ganar.*

✅ **Decidido: b** (23-09-2026, al abrir la fase 6, sin preguntar (§180c)): en vertical, el punto de fijación va a la izquierda del centro para que quepa más recorrido a la derecha, y la pantalla dice cuántos grados caben.

*Estado (24-09-2026, fase 6): **hecho**, con las proporciones escritas y marcadas como conjeturas 🟦 (doc. 01 §2.13): el punto al **35 % del ancho** y **tres de cada cuatro ensayos a la derecha**, uno por tanda de cuatro en un sitio sorteado con semilla. Los de la izquierda van a la misma excentricidad o a la mayor que cabe y **no mueven la escalera**, que es la de la derecha: son otra condición, y mezclarlas mediría la media de dos umbrales. Eso arrastró una decisión que no está en este cuestionario: el acierto de la pasada incluye los dos lados y la regla de parada de niveles lee solo la tasa de la escalera (doc. 09 G217). En un móvil de 65 mm a 35 cm caben unos 5,5° a la derecha y 2,3° a la izquierda.*

**118. ¿Los ejercicios cuentan para desbloquear niveles?**
- a) Sí
- b) **No: los niveles se desbloquean solo por comprensión lectora**
- c) Sí, parcialmente
- d) Son obligatorios pero no puntúan

→ *Recomiendo **b**.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)): solo las sesiones del programa con comprensión medida cuentan (doc. 07 §6).

✅ **Extendido el 24-09-2026, con los ejercicios hechos:** una pasada de un ejercicio —en práctica libre o dentro de una sesión— **cuenta para el nivel de ese ejercicio** (A–G en el campo visual, 1–4 en los demás, doc. 04 §8.1) y **no para los nueve niveles de lectura**, que siguen desbloqueándose solo por comprensión. Son dos escalas distintas y la pantalla de Ejercicios lo dice; las dos fuentes de pasadas cuentan juntas para el nivel del ejercicio, porque miden lo mismo (doc. 07 §4).

**119. Ejercicio de lectura en columnas: con palabras sueltas o texto continuo**
- a) Solo palabras sueltas (como en el encargo)
- b) Solo texto continuo en dos columnas
- c) **Ambos: sueltas para entrenar el salto, continuo para comprobar transferencia**
- d) Sueltas al principio, continuo después

→ *Recomiendo **c/d**.*

✅ **Decidido: c** (23-09-2026, al abrir la fase 6, preguntado por ser compuesta): las palabras sueltas son el ejercicio con escalera —ritmo y separación—, y el texto continuo en dos columnas estrechas es una variante cronometrada como el modo 1, con sus preguntas al final. Las dos están disponibles desde el principio.

*Estado (24-09-2026, fase 6): **hechas las dos, y no son la misma cosa**. Las palabras sueltas son un ejercicio con escalera sobre el **ritmo** —la separación la fija el nivel, porque una escalera de dos dimensiones no tiene un umbral único (doc. 04 §8.1)—, con la guía saltando de casilla y solo la guiada enseñando su palabra; su umbral se enseña en **ms por salto y nunca en WPM** (regla 2). El texto continuo es el modo 1 con `columnCount = 2`, se abre desde **Ejercicios** y **no es un paso de ningún plan**; va sin marcapasos, **no alimenta la curva** del adaptativo y en las estadísticas va separado de la lectura convencional, porque con renglones de unos 18 caracteres no es la misma condición (doc. 07 §2.4, §4.1 y §8).*

✅ **Precisado el 02-10-2026, en la auditoría posterior a la fase 9:** «separado de la lectura convencional» vale también para la tarjeta **«Transferencia»** del panel, que hasta ahora metía en una sola serie la prueba 1 —RSVP al objetivo— y las lecturas en dos columnas. Ahora filtra por el modo 1 **a una columna** (`transferOf`), que es la condición de control de doc. 08 §4.2, y el KDoc de la tarjeta explica por qué. Y la pausa sin foco de §104 también para el texto continuo: lo cronometra el mismo `ConventionalViewModel` que el modo 1.

**120. Duración del calentamiento visual**
- a) 1 min
- b) **2 min**
- c) 3 min
- d) Saltable

→ *Recomiendo **b + d**.*

✅ **Decidido: b + d** (23-09-2026, al abrir la fase 6, preguntado por ser compuesta): 2 minutos en la sesión completa y 1 en la corta (doc. 07 §7.2), saltable con un toque; el salto queda registrado.

*Estado (24-09-2026, fase 6): **hecho**. Los minutos salen del paso (`session_step.plannedMillis`), que es también de donde el anfitrión saca los que anuncia. «Saltar» deja el paso `SKIPPED` con `skipReason = SKIPPED_BY_READER` y su `completedAt` —así cuenta como actividad para retomar— y **no hace la sesión incompleta** (doc. 07 §7). Pasar a segundo plano **pausa** el guion y sigue al volver, no lo abandona: el calentamiento no mide nada que una pausa estropee. En práctica libre no se guarda nada. La línea base no lleva calentamiento: un calentamiento entrena, y esto mide antes de entrenar (doc. 07 §6.2).*

**121. ¿Qué incluye el calentamiento?**
- a) Seguimiento suave de un punto
- b) Cambios de foco cerca/lejos
- c) Parpadeo consciente
- d) **Los tres**

→ *Recomiendo **d**, sin afirmar que mejora el rendimiento: es higiene visual antes de forzar la vista, y así se presenta.*

✅ **Decidido: d** (23-09-2026, al abrir la fase 6, sin preguntar (§180c)): seguimiento suave, cambios de foco y parpadeo consciente, presentados como higiene visual y sin decir que mejoren nada.

*Estado (24-09-2026, fase 6): **hecho**, con el reparto escrito y marcado 🟦: 50 % seguimiento suave de un punto que dibuja una figura de Lissajous de 8 × 6 s, 30 % cambios de foco alternando cada 6 s y 20 % parpadeo, 1 s con los ojos cerrados de cada 4 (doc. 04 §8.1, doc. 01 §2.13). Es una función pura del tiempo del fotograma, sin asignar memoria en el bucle, y **no mide nada**: la pantalla no lleva etiqueta 🟦 junto a un dato porque no hay dato, y la tarjeta del calentamiento sí la lleva cuando afirma algo (doc. 07 §4).*

---

## §17 · Métricas y dashboard

**122. 🟠 Fórmula de velocidad efectiva por defecto**
- a) `WPM × comprensión` (la del encargo)
- b) **`WPM × comprensión corregida por azar`**
- c) Con umbral: penalización fuerte por debajo del 70 %
- d) **b**, con **c** disponible

→ *Recomiendo **d**. Con **a**, una sesión a 1000 WPM y 30 % da 300, un número presentable para no haber entendido nada.*

✅ **Decidido: d** (20-09-2026). `chance_corrected_v1` por defecto y `thresholded_v1` (suelo 0,70, exponente 2) seleccionable en Ajustes → Entrenamiento. Las tres fórmulas del doc. 04 §7.2 se implementan en `:engine:metrics`, y `session.scoreFormulaId` congela cuál se usó: cambiar de fórmula recalcula el histórico en vez de invalidarlo.

**123. Qué se muestra grande en el resumen de sesión**
- a) El WPM
- b) La comprensión
- c) **La velocidad efectiva**
- d) Los tres del mismo tamaño

→ *Recomiendo **c/d**: los tres juntos, con la efectiva destacada.*

✅ **Decidido: c/d** (20-09-2026): los tres números en la misma fila, con la velocidad efectiva destacada, como dibuja el doc. 07 §7.4. La recomendación era compuesta, así que se preguntó (§180c). Sin comprensión medida, el resumen dice «sin medir» y no enseña velocidad efectiva (P1).

**124. Gráfico principal del dashboard**
- a) WPM en el tiempo
- b) **WPM × comprensión con curva ajustada**
- c) Velocidad sostenible en el tiempo
- d) **b** como principal, **c** como segunda tarjeta

→ *Recomiendo **d**.*

✅ **Decidido: d** (24-09-2026, por recomendación, fase 7): WPM × comprensión con curva ajustada como gráfico principal, y velocidad sostenible en el tiempo como segunda tarjeta.

**125. Bandas de confianza**
- a) No mostrarlas: confunden
- b) **Mostrarlas siempre**
- c) Solo cuando son estrechas
- d) Opcionales

→ *Recomiendo **b**. "435 ±38" es más honesto y más informativo que "435".*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). El «±» es el error típico de la velocidad sostenible por el método delta sobre la covarianza del ajuste, con un suelo de ruido por ítem (doc. 04 §6.2); se guarda en cada estado y en cada ajuste (`sustainableWpmError`, doc. 03 §2.7) y la sostenible no sale nunca sin él.

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): las bandas de confianza se muestran siempre. Obliga a exponer `predictError` en `:engine:adaptive`: la covarianza de `PsychometricFit` es privada y `sustainableWpmError` solo da el ± de una velocidad, no una banda alrededor de la curva.

**126. Mínimo de puntos para dibujar una tendencia**
- a) 3
- b) **5**
- c) 8
- d) Se dibuja siempre

→ *Recomiendo **b**, diciendo explícitamente "aún no hay datos suficientes" por debajo.*

✅ **Decidido: b** (20-09-2026, por recomendación): por debajo de cinco puntos se enseñan los puntos y se dice que aún no hay datos suficientes para una tendencia.

**127. Racha de días**
- a) Sí, bien visible
- b) **Sí, en último lugar y sin penalizar perderla**
- c) No
- d) Solo tiempo total entrenado

→ *Recomiendo **b/d**. La racha empuja a sesiones vacías solo por mantenerla, y una sesión vacía es un dato malo en tu serie.*

✅ **Decidido: d** (24-09-2026, preguntada por compuesta, fase 7): sin racha de días. La tarjeta Volumen enseña sesiones, tiempo y palabras, y nada más. La recomendación era compuesta, así que se preguntó (§180c): una racha empuja a sesiones vacías solo por mantenerla, y una sesión vacía es un dato malo en la serie.

**128. Comparación con otros usuarios**
- a) No, nunca
- b) Percentiles anónimos
- c) Comparación con los valores de la literatura (238 WPM de media)
- d) **a**, pero con la referencia de la literatura mostrada una vez en la línea base

→ *Recomiendo **d**.*

✅ **Decidido: d** (20-09-2026, por recomendación).

---

## §18 · Experimentos y transferencia

**129. 🟠 Preregistro obligatorio antes de un experimento**
- a) Sí, bloqueado tras empezar
- b) Sí, editable
- c) Opcional
- d) No

→ *Recomiendo **a**. Es la única defensa real contra el "ya me lo imaginaba".*

✅ **Decidido: a** (26-09-2026, al abrir la fase 8, preguntada por 🟠). Y más fuerte de lo que dice la
opción: **no hay borrador**. La fila del experimento nace al pulsar «Empezar» y ninguna consulta del DAO
puede reescribir la hipótesis ni la predicción, así que no existe el momento en que fueran editables
(doc. 09 G337). La predicción se guarda **estructurada** y no en prosa, porque el informe tiene que poder
decir si se cumple (G334), y la pantalla la redacta desde ahí.

**130. Sesiones por condición en un experimento**
- a) 6
- b) **12**
- c) 20
- d) Hasta que la diferencia supere la dispersión

→ *Recomiendo **b**, con **d** como criterio de parada anticipada bien definido (y preregistrado).*

✅ **Decidido: b** (17-09-2026, por recomendación).

**131. ¿Se muestra un valor p?**
- a) Sí
- b) **No: se compara la diferencia con la dispersión propia entre sesiones**
- c) Sí, con advertencias
- d) Intervalo de confianza sin p

→ *Recomiendo **b/d**. Con N=1 y 12 sesiones, un contraste formal da una falsa sensación de rigor.*

✅ **Decidido: b** (26-09-2026, al abrir la fase 8, preguntada por compuesta). Solo **b**: ni valor p ni
intervalo de confianza, y por tanto ninguna columna de ninguno en ninguna tabla. Lo que el informe compara
es la diferencia con la **dispersión propia entre sesiones** (doc. 08 §3.2), que es un número que este
lector sí tiene.

**132. ¿La app declara un ganador?**
- a) Sí
- b) **No: presenta los números y el usuario escribe la conclusión**
- c) Sí, cuando la diferencia es grande
- d) Sugiere una interpretación sin afirmarla

→ *Recomiendo **b**.*

✅ **Decidido: b** (26-09-2026, al abrir la fase 8, por recomendación). `experiment_run.conclusion` es
texto libre y nulo mientras no se escriba, y es **lo único de esa fila que se puede reescribir**: una
interpretación se puede cambiar al volver a mirar los números, y no es una medida (doc. 09 G339).

**133. Frecuencia de las pruebas de transferencia**
- a) Cada 5 sesiones
- b) **Cada 10**
- c) Cada 20
- d) Cada 10 la principal, cada 20 las demás

→ *Recomiendo **d**.*

✅ **Decidido: d** (17-09-2026, por recomendación).

✅ **Precisado en la fase 9** (30-09-2026): **una tanda de lectura de corrido cuenta como una sesión**, aunque deje una por trozo. Sin eso, un libro leído en una tarde dispararía la ronda de «cada 10». Las sesiones de una tanda comparten `session.sittingId` (v11) y el recuento las cuenta una vez; es el mismo recuento en el calendario, en el eje del gráfico y en la tarjeta de Experimentos (doc. 08 §4.1 y §4.3, doc. 09 G442).

**134. ¿Se avisa al usuario de que la prueba de transferencia es la importante?**
- a) Sí
- b) **No, para no provocar un esfuerzo extra solo en esa**
- c) Se avisa de que es una prueba, sin decir cuál
- d) Se avisa después

→ *Recomiendo **c**.*

✅ **Decidido: c** (26-09-2026, al abrir la fase 8, por recomendación). Se dice que es una prueba y no
cuál: la 2 es el juez del proyecto (doc. 08 §4.1) y nombrarla provocaría un esfuerzo extra justo en ella.
El número de cada prueba se guarda (`transfer_test.probe`) y el informe lo dice **después**, que es donde
ya no puede cambiar cómo se leyó.

---

## §19 · Fatiga y bienestar

**135. Escalas de fatiga tras cada sesión**
- a) Las cuatro (visual, mental, dificultad, concentración)
- b) Las cuatro en sesión larga, dos en la corta
- c) Solo visual y mental
- d) **b**, más la de subvocalización en sesiones RSVP

→ *Recomiendo **d**.*

✅ **Decidido: d** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). `fatigue_report` nace con la dificultad percibida y la concentración nulables para que la sesión corta de la fase 6 pueda decir «no se preguntó» (doc. 03 §2.6); la subvocalización solo en las familias palabra a palabra y grupos.

**136. Valor inicial de los deslizadores**
- a) En 5
- b) **Vacíos: hay que tocarlos**
- c) En el valor de la sesión anterior
- d) En 0

→ *Recomiendo **b**. Un valor por defecto en 5 hace que la mitad de los registros sean 5 sin que nadie lo piense.*

✅ **Decidido: b** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)).

**137. Si la fatiga visual supera 7 tres sesiones seguidas**
- a) Nada
- b) Se baja la velocidad
- c) **Se propone acortar la sesión antes que bajar la velocidad**
- d) Se propone descansar dos días

→ *Recomiendo **c**, escalando a **d** si continúa.*

✅ **Decidido: c, escalando a d** (21-09-2026, al abrir la fase 5, preguntado por ser compuesta). La racha cuenta sesiones **seguidas** cuya fatiga visual **supera** 7 (> 7, la muestra de cada sesión y no una media; una sesión sin informe la corta) y es de la persona, no del bucket (`user_profile.fatigueStreak`, doc. 03 §2.8): con tres, la app propone acortar la sesión antes que bajar la velocidad, con el dato de Benedetto et al. (2015); con seis (🟦: «si continúa» no daba cifra, y se tomó el doble), dos días de descanso. Propone, no bloquea. El freno de doc. 04 §6.4 es otra cosa y sigue sobre la media de las tres últimas (≥ 7).

✅ **Precisado el 24-09-2026, con la fase 6:** «proponer acortar la sesión» tiene ya un efecto concreto, y no solo un consejo de texto. Con la racha ≥ 3, **«Entrenar» ofrece primero la sesión corta** en lugar de la que diga Ajustes (doc. 07 §6 y §7.2); las dos siguen a un toque y **la elegida a mano manda**, porque la app propone y no impone. La racha se lee después del barrido de sesiones pendientes que «Entrenar» ejecuta, no antes: leída antes, la sesión que acababa de cerrar la racha no contaba todavía y la corta no llegaba a ofrecerse.

✅ **Lo que le hace la lectura de corrido, desde la fase 9** (30-09-2026): de corrido no se pregunta la fatiga, y una sesión sin informe corta la racha, así que **cada trozo encadenado la pone a cero**. Tras una tanda, «Entrenar» deja de ofrecer primero la corta aunque las tres sesiones anteriores superaran 7. Se decidió **no tocar el motor** y dejarlo escrito (doc. 04 §6.7, doc. 09 G446): que una sesión sin informe conservara la racha cambiaría la regla para todas las sesiones sin informe, no solo para estas.

**138. Límite diario de entrenamiento**
- a) Ninguno
- b) **Aviso a los 45 min acumulados**
- c) Bloqueo a los 60 min
- d) Aviso a los 45 y bloqueo a los 90

→ *Recomiendo **b**. Bloquear a un adulto es paternalista; no avisar, descuidado.*

**139. Recordatorio de parpadeo en RSVP**
- a) No
- b) **Sí, en la pausa de final de párrafo, discreto**
- c) Cada 2 minutos
- d) Solo si la sesión pasa de 10 min

→ *Recomiendo **b/d**. Benedetto et al. (2015) midieron la caída de parpadeo de 8,5 a 4,67 por minuto con RSVP; es un dato concreto que justifica la función.*

---

## §20 · Notificaciones y hábito

**140. Recordatorio diario de entrenamiento**
- a) No
- b) **Opcional, desactivado por defecto**
- c) Opcional, activado
- d) A una hora que aprenda del uso

→ *Recomiendo **b**.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): recordatorio diario opcional y **desactivado** al instalar.

**141. Notificación de prueba de retención**
- a) Siempre
- b) **Solo si el usuario activó las pruebas diferidas**
- c) Nunca
- d) Solo la de 24 h

→ *Recomiendo **b**.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): la notificación de retención sale solo si el usuario activó las pruebas diferidas.

**142. Widget en la pantalla de inicio**
- a) No
- b) Velocidad sostenible actual
- c) Botón de sesión rápida
- d) Más adelante

→ *Recomiendo **d**.*

✅ **Decidido: d** (24-09-2026, por recomendación, fase 7): el widget queda para más adelante; no entra en la fase 7.

**143. Quick Settings tile**
- a) No
- b) Sí, para empezar una sesión corta
- c) Más adelante

→ *Recomiendo **a**.*

✅ **Decidido: a** (24-09-2026, por recomendación, fase 7): sin Quick Settings tile.

**144. Resumen semanal**
- a) No
- b) **Notificación con dos o tres datos y enlace al dashboard**
- c) Informe completo en la app
- d) Ambos

→ *Recomiendo **b**, opcional.*

✅ **Decidido: b** (24-09-2026, por recomendación, fase 7): resumen semanal opcional, con dos o tres datos y enlace al dashboard. Cae dentro de la regla P1 por la vía de §179a, que enumera las notificaciones entre los resultados: si la comprensión no se midió, dice «sin medir».

---

## §21 · IA opcional

**145. 🟠 ¿Se implementa el generador LLM remoto?**
- a) Sí, en la fase 9
- b) Sí, antes
- c) **Sí en la fase 9, desactivado por defecto y aislado en su módulo**
- d) No

→ *Recomiendo **c**.*

✅ **Decidido: c, con otro destino** (30-09-2026): el generador de `:qgen:remote` existe, apagado por defecto y aislado en su módulo —el único que declara `INTERNET`—, pero no llama a un proveedor de pago: llama a **tu propio PC**, a un modelo local que sirve Ollama en tu red. Solo trabaja para el cuestionario del libro y **no entra en el `QuestionResolver`**: las preguntas inmediatas de cada trozo siguen siendo las del heurístico local, y así ninguna sonda de retención reenvía un trozo.

✅ **Hecho** (30-09-2026, fase 9). `:qgen:remote` es el módulo 43 y el único que declara `INTERNET`, comprobado por una guarda automática (`NetworkPermissionOriginTest`, CLAUDE.md regla 7). Que no entre en el resolutor no depende solo de no cablearlo —su parámetro sigue sin proveerse—: sus preguntas se guardan con la marca del libro, y la caché del resolutor las deja fuera **antes** de quedarse con el primer conjunto, porque siendo calidad B le ganarían al heurístico local y moverían el adaptativo (doc. 09 G483). Los textos del corpus y los reservados para una medida no se envían nunca.

**146. Proveedor**
- a) Solo uno, fijo
- b) **Interfaz genérica compatible con OpenAI, para que valga cualquiera**
- c) Varios integrados
- d) Que el usuario ponga la URL base y el modelo

→ *Recomiendo **b + d**.*

✅ **Decidido: d, sin b** (30-09-2026): la dirección del servidor y el modelo los pones tú en Ajustes, pero el cliente habla la **API propia de Ollama** y no la compatible con OpenAI, porque es la que deja fijar el contexto en cada llamada, apagar el razonamiento de los modelos que lo tienen y exigir un esquema JSON. Va detrás de una interfaz: otro servidor sería otro adaptador. Modelo de partida, **`qwen3.5:9b`**, elegido con una prueba real sobre tres textos del corpus: unos 10 s por trozo y las seis claves bien marcadas, mientras que `gemma4` marcó mal la respuesta correcta en tres de sus seis preguntas. De esa prueba sale también que cada pregunta pasa por una **segunda llamada que comprueba su clave**.

✅ **Hecho** (30-09-2026, fase 9), con lo que la API propia pide: **Ollama 0.5 o posterior**, que es el que acepta un esquema JSON en `format`; uno anterior no se toma por un fallo de cada trozo sino por un servidor que no entiende la petición, y la pantalla dice que hay que actualizarlo (doc. 09 G465). El cliente va sobre `HttpURLConnection`, sin biblioteca de red nueva, no sigue redirecciones y no pasa por el proxy del sistema con `http` (G473). **La dirección nace vacía** —`10.0.2.2` solo sirve en el emulador— y el modelo, `qwen3.5:9b` salvo que escribas otro. «Probar conexión» pregunta la versión y los modelos que tiene el servidor, sin enviar texto (G487).

**147. Aviso antes de la primera llamada**
- a) Aviso breve
- b) **Diálogo explícito con confirmación: "el texto se enviará a…"**
- c) Solo en ajustes
- d) Sin aviso: ya lo activó él

→ *Recomiendo **b**.*

✅ **Decidido: b** (30-09-2026, por recomendación): el aviso nombra el servidor —la dirección de tu PC— y se confirma al activar la función y cada vez que cambia la dirección.

✅ **Hecho** (30-09-2026, fase 9), y con tres precisiones. **El consentimiento vale para un `host:puerto`**: cambiar la dirección, o solo el puerto, deja la función **encendida y sin enviar nada** hasta que confirmes el aviso para la nueva, que se abre al guardarla (doc. 09 G486). **El aviso dice también que, de un libro que sigas leyendo, se envían los trozos que ya habías leído**, porque sin ellos su primer capítulo no se resumiría nunca; y **encender la función no envía los libros leídos antes y no tocados después**: solo lo que se lee desde que confirmaste (G467, G488). Y «Probar conexión» no pasa por el aviso, porque no envía ningún texto (G487).

✅ **Arreglado el 02-10-2026, en la auditoría posterior a la fase 9: dos cosas que el aviso prometía y el código no cumplía.** (1) **El consentimiento vale para un esquema y un `host:puerto`**, no solo para el `host:puerto`: pasar de `https://` a `http://` con el mismo host y el mismo puerto conservaba el servidor aceptado y el trozo salía en claro **sin** el aviso que nombra el texto sin cifrar. Ahora ese cambio borra el servidor aceptado y vuelve a pedirlo (`downgradedToCleartext`); al revés, de `http` a `https`, no hace falta. (2) **Las filas que ya estaban en la cola no salen por volver a confirmar el aviso.** Apagar la función deja sus filas donde estaban —no se borran— y una restauración puede traer filas PENDING de otro móvil; al confirmar, todas salían, que es justo lo que el aviso promete no hacer. Ahora una fila encolada **antes** del instante confirmado solo se envía si el libro se ha leído desde ese instante (`SummaryConsent.sendable`), y una fila retenida **no se cuenta como algo que espera al PC**: la ficha y el cuestionario dicen que espera a que vuelvas a leer el libro (`BookQuizUnavailable.HELD`), porque contarla como «esperando al PC» sería falso (P1). El límite queda escrito: si se restauran sesiones de otro móvil cuya última lectura es posterior al instante confirmado aquí, sus filas sí salen; y un libro retenido que no se vuelve a leer deja filas PENDING para siempre sin que nada las enseñe (doc. 08 §8).

**148. ¿Qué se envía?**
- a) El documento entero
- b) **Solo el segmento**
- c) Un resumen
- d) El segmento, con opción de revisarlo antes de enviar

→ *Recomiendo **b/d**.*

✅ **Decidido: b** (30-09-2026): al modelo le llega un trozo y el resumen de lo anterior de su capítulo; al nivel del capítulo y del libro, solo resúmenes. **Nunca el libro entero.** La **d** se descarta: revisar un trozo antes de enviarlo es leerlo antes de leerlo.

✅ **Hecho** (30-09-2026, fase 9). «El resumen de lo anterior» son **los de hasta tres trozos anteriores del mismo capítulo** (🟦, doc. 01 §2.16), y si el trozo no cabe en el contexto del modelo se quitan de uno en uno, el más antiguo primero. **El trozo no se recorta nunca**: si ni solo cabe —pasa a partir de unas mil palabras de prosa—, no se envía y la fila se cierra sin preguntas. Si fue lo último que se intentó y de ese libro no hay ninguna pregunta, la ficha dice por qué y remite al tamaño del trozo; en otro caso, el trozo que no cupo no se nombra. Un capítulo o el libro cuyos resúmenes no caben se **condensan por lotes**, con llamadas que juntan resúmenes y siguen sin ver ningún texto (doc. 09 G477). Solo se envía un trozo **leído entero**, de un texto propio, y una sola vez: releerlo no lo reenvía (G460).

**149. LLM en el dispositivo**
- a) Se implementa en la fase 9
- b) **Se evalúa en 20 textos y se decide con los resultados**
- c) No se implementa
- d) Se implementa más adelante, si el generador local se queda corto

→ *Recomiendo **b**. Son cientos de megabytes y calidad irregular en español: conviene medir la mejora real antes de pagarla.*

✅ **Decidido: c** (30-09-2026): no hay LLM en el dispositivo; el modelo local corre en tu PC (§145). La biblioteca que citaba doc. 02 §1.3, MediaPipe `tasks-genai`, está además en modo de solo mantenimiento, y Google remite a LiteRT-LM.

---

## §22 · Eye tracking

**150. ¿Se define la interfaz `GazeSource` en la fase 1?**
- a) **Sí** (media hora, evita reescribir el lector después)
- b) No, cuando haga falta
- c) Solo si se decide implementarlo

→ *Recomiendo **a**.*

**151. Eye tracking con webcam**
- a) Se implementa en la fase 10
- b) **Se implementa solo si la fase 8 deja preguntas que solo él pueda responder**
- c) No se implementa
- d) Se implementa por curiosidad, sin usarlo para nada serio

→ *Recomiendo **b**. Con 1–2° de error no se puede localizar la fijación dentro de una palabra, que es justo lo que haría falta para validar el ORP.*

**152. Si se implementa, ¿sus datos alimentan el adaptativo?**
- a) Sí
- b) **No: base de datos aparte, etiqueta experimental**
- c) Solo las métricas gruesas
- d) Configurable

→ *Recomiendo **b**.*

**153. Fotogramas de la cámara**
- a) Se procesan y se descartan en memoria, nunca se guardan
- b) Se guardan para depurar
- c) Se guardan durante la calibración
- d) **a**, sin excepción

→ *Recomiendo **d**.*

---

## §23 · Tests y CI

**154. 🟠 Cobertura mínima exigida en `:engine`**
- a) 70 %
- b) **85 %**
- c) 95 %
- d) Sin umbral, criterio propio

→ *Recomiendo **b**, con umbral que rompe el build.*

✅ **Decidido: b** (18-09-2026): 85 % de líneas en cada `:engine:*`, con `koverVerify` en el CI.

**155. Framework de test**
- a) JUnit4
- b) JUnit5
- c) **Kotest** (incluye tests de propiedad)
- d) JUnit5 + kotest-property

→ *Recomiendo **d**.*

**156. Tests de captura de pantalla**
- a) Paparazzi
- b) **Roborazzi**
- c) Ninguno
- d) Roborazzi solo para el anclaje ORP

→ *Recomiendo **b/d**. El test de anclaje es la prueba objetiva de que el modo ORP hace lo que dice.*

✅ **Decidido: b** (18-09-2026): Roborazzi en todos los `:feature:*`, con `verifyRoborazziDebug` en el CI. Cada pantalla lleva su captura en `src/test/screenshots/`; la de `:feature:reader` es el test de anclaje (doc. 04 §3.3).

**157. CI**
- a) GitHub Actions
- b) Ninguna: se compila en local
- c) GitHub Actions solo en las etiquetas de versión
- d) **a**, con todo en JVM y sin emulador

→ *Recomiendo **d**.*

**158. `ForbiddenClaimsTest` (el test que vigila el copy)**
- a) Sí, rompiendo el build
- b) Sí, como aviso
- c) No
- d) Sí, rompiendo el build, con lista de excepciones explícita

→ *Recomiendo **d**.*

**159. Simulador del algoritmo adaptativo**
- a) Se implementa en la fase 5, con criterios de aceptación que bloquean
- b) Se implementa como herramienta informativa
- c) No se implementa
- d) Más adelante

→ *Recomiendo **a**. Un adaptativo que oscila es peor que uno fijo, y sin simulador no se detecta hasta llevar veinte sesiones perdidas.*

✅ **Decidido: a** (21-09-2026, al abrir la fase 5, sin preguntar (§180c)). `:tools:simulator` (módulo 38) existe y sus nueve pares lector × criterio son tests del CI con los umbrales de doc. 04 §6.5 tal cual. *Superado por la línea siguiente (23-09-2026); se conserva como estaba. Estado (21-09-2026): con el motor de la oleada 1 solo se cumplían tres de los nueve —(a) y (b) en el lector de transición estrecha y (b) en el ancho—, (c) en ninguno, y el diagnóstico es que el lazo no explora tras un cambio del techo; los seis que no se cumplen están desactivados con su cifra. La oleada 3 hace que el lazo explore y remide; lo que quede sin cumplirse es una decisión tuya: cambiar la lectura de los criterios, más ítems por sesión, o que el algoritmo no entre. Ver doc. 08 §8 y doc. 09 §12.*

✅ **Decidido el 23-09-2026, al cerrar la fase 5: el algoritmo entra aunque solo cumpla tres pares de nueve.** Ni la vida media del ajuste, ni la exploración por racha, ni un detector de cambio mejoran un par sin romper otro, y la causa es de información —seis ítems por sesión leídos a la velocidad sostenible— (doc. 04 §6.5). Los criterios no se reescriben para que pasen: los nueve pares siguen en el CI, los seis que fallan desactivados con su cifra. La sostenible sale siempre con su ± y cada ajuste dice su motivo; la validación pasa a los datos reales. Siguen abiertos, sin decidir, más sondeos por encima de la sostenible o más ítems por sesión.

---

## §24 · Publicación y mantenimiento

**160. Repositorio**
- a) GitHub público desde el principio
- b) **GitHub privado hasta la fase 5**
- c) GitLab
- d) Local, sin remoto

→ *Recomiendo **b**. Y remoto desde el primer día, sea cual sea: es tu única copia de seguridad del código.*

**161. Estrategia de ramas**
- a) Solo `main`
- b) **`main` + ramas de función**
- c) GitFlow
- d) `main` + una rama por fase

→ *Recomiendo **b/d**: una rama por fase encaja bien con el plan y con el flujo de Claude Code.*

**162. Convención de commits**
- a) Libre
- b) **Conventional Commits** (`feat:`, `fix:`, `docs:`)
- c) Con prefijo de fase (`[F3] …`)
- d) **b** con ámbito de módulo: `feat(engine/orp): …`

→ *Recomiendo **d**: facilita generar el changelog y que Claude Code entienda el historial.*

**163. Distribución**
- a) APK en GitHub Releases
- b) F-Droid
- c) Google Play
- d) **a** ahora, **b** si se publica

→ *Recomiendo **d**. F-Droid encaja con "código abierto, local, sin cuentas"; Play exige política de privacidad, ficha y cuota.*

✅ **Decidido: a ahora, c (Google Play) al publicar** (17-09-2026). Durante el desarrollo, APK en GitHub Releases. Al publicar, Google Play (§4d), que obliga a cuenta de desarrollador, ficha, formulario de datos y política de privacidad —trivial de escribir aquí: la app no recoge nada—. Con la GPL-3.0 de §3, F-Droid queda disponible como añadido, no como alternativa.

✅ **Corregido al instalar en el móvil** (07-10-2026): la línea de arriba decía «d al publicar», y la d es «a ahora, b si se publica», con F-Droid; lo que describe es Google Play, la **c** (doc. 09 G557). Y mientras se desarrolla, la compilación de publicación llega a tu móvil con `scripts/movil/instalar.sh`, con el móvil conectado y `adb install -r`: cada versión instalada queda con su etiqueta `movil-vN` en el commit y su APK en `~/lectio-copias/apk/`. El script no sube nada a GitHub Releases. Al publicar en Play, a Play App Signing se sube **la misma clave** (§2).

**164. Documentación del repositorio**
- a) Solo README
- b) **README + los documentos de diseño dentro de `docs/`**
- c) Wiki
- d) Sitio con MkDocs

→ *Recomiendo **b**. Que los documentos 00–11 vivan en el repo es lo que hace que Claude Code pueda leerlos.*

**165. Changelog**
- a) No
- b) **`CHANGELOG.md` generado de los commits**
- c) Manual
- d) Solo en las versiones publicadas

→ *Recomiendo **b**.*

---

## §25 · Preguntas de cierre

**166. 🔴 Alcance de la v1**
- a) Fases 0–3 (lectura + PDF + comprensión)
- b) **Fases 0–5 (además grupos, fijaciones, adaptativo, niveles)**
- c) Fases 0–8 (todo lo experimental)
- d) Camino corto: 0 → 1 → 2 → 3 → 5

→ *Recomiendo **d**: el camino corto del doc. 08 §8.1, unas diez semanas a tiempo parcial, y ya es un entrenador honesto.*

✅ **Decidido: d** (17-09-2026, por recomendación).

**167. Ritmo de trabajo**
- a) Full time durante un mes
- b) **Unas horas por semana, sin plazo**
- c) Sprints de fin de semana
- d) Sin plan

→ *Esto cambia cómo trocear las fases. Si es **b**, conviene que cada sesión de trabajo cierre algo compilable.*

**168. ¿Vas a entrenar mientras desarrollas?**
- a) No, hasta que esté terminado
- b) **Sí, desde la fase 1, aunque los datos iniciales no valgan**
- c) Sí, desde la fase 3, cuando ya se mide
- d) Sí, y esos datos cuentan

→ *Recomiendo **c** para los datos que cuenten, **b** para probar la app. Y marca esas primeras sesiones como `plannedBy = FREE` para no contaminar las series.*

⏳ **Sin responder.** Lo que sí está fijado (18-09-2026): las sesiones de la fase 1 se guardan con `plannedBy = FREE` y `levelId = null`, y no cuentan para niveles ni series.

**169. ¿Qué te importa más si hay que sacrificar algo?**
- a) Que el entrenamiento funcione bien
- b) Que la medición sea rigurosa
- c) Que la app sea agradable de usar
- d) Que esté terminada

→ *No hay recomendación: es tu proyecto. Pero la respuesta cambia el orden de las fases, así que dila.*

⏳ **Sin responder** (17-09-2026). Estos documentos están escritos sobre la opción **b**, que la medición sea rigurosa: los principios P1–P5, el corpus curado, la verificación de timing y las pruebas de transferencia solo se justifican con esa prioridad. No es algo que pueda decidir nadie más que tú; si tu respuesta fuera otra, cambiaría el orden de las fases.

**170. Si los experimentos concluyen que nada de esto te sirve**
- a) Sería una decepción y un fracaso
- b) **Sería un resultado válido y el proyecto habría cumplido**
- c) Lo revisaría buscando el fallo
- d) Cambiaría de enfoque

→ *La respuesta honesta a esta pregunta determina si el diseño experimental del doc. 08 tiene sentido o es decorado.*

⏳ **Sin responder** (17-09-2026). El doc. 08 entero asume la opción **b**, que un resultado negativo es válido, y el doc. 01 §3 llega a predecirlo. Tampoco la puede contestar nadie más que tú.

**171. ¿Incluimos el "modo exploración" (lectura en diagonal)?**
- a) Sí, desde el principio
- b) **Sí, a partir de la fase 6**
- c) No
- d) Sí, y además como habilidad con nivel propio

→ *Recomiendo **b**. Rayner et al. (2016) admiten que estos programas pueden formar buenos lectores en diagonal; es la promesa más defendible del género.*

✅ **Sigue sin responder, y en la fase 6 no entra** (24-09-2026): **b** dice «a partir de la fase 6» y la fase 6 está cerrada sin modo exploración. Doc. 08 §8 no lo pone aquí, y el modo no tiene todavía ni criterio de éxito ni preguntas: su medida es «tiempo hasta localizar información» y no comprensión completa (doc. 07 §3), así que necesita un tipo de ítem que doc. 06 no tiene. Queda pendiente y sin fase.

**172. ¿Modo "solo lectura" sin entrenamiento?** (usar la app para leer, sin medir)
- a) No: todo es entrenamiento
- b) **Sí, sin registrar nada**
- c) Sí, registrando aparte
- d) Sí, preguntando si cuenta

→ *Recomiendo **b/c**. Habrá días en que solo quieras leer, y esas sesiones no deben entrar en tus series.*

✅ **Decidido: c** (16-10-2026, decisión tuya, al encargar la fase 11). Leer en páginas en el lector cómodo es **una sesión propia, fuera de la medida**: modo `COMFORT`, una por trozo, con sus fragmentos y su configuración congelada, para que el marcador del libro avance y el RSVP siga en tu palabra. No entra en el análisis —es la quinta causa de exclusión—, ni en el adaptativo, ni en las estadísticas, ni en el calendario de transferencia, ni en los totales del perfil; sí cuenta para el marcador, para lo leído de «Seguir», para la biblioteca y para la cola del PC, y va entera a la exportación (P4). La ficha dice el tiempo leído en páginas, sin WPM. Es solo para los libros propios que entrenas: un curado no se abre en páginas, y para leer sin entrenar está ReadEra. Toca la medida en dos sitios, los dos decididos por ti: una sonda de retención releída en páginas sale de su tarjeta, y una lectura medida de un trozo ya empezado en páginas queda fuera del análisis (doc. 09 G577–G581, G596, G676).

**173. ¿Exportación a formato de análisis estadístico?**
- a) Solo CSV
- b) **CSV + JSON + paquete con diccionario de variables**
- c) Además un script de R listo para usar
- d) Además un cuaderno de Jupyter

→ *Recomiendo **b**, con **d** si de verdad vas a analizarlo tú.*

✅ **Decidido: b** (24-09-2026, preguntada por compuesta, fase 7): CSV, JSON y paquete de investigación con su diccionario de variables y `schema.json`, como describe `docs/03` §5. La recomendación añadía **d** (un cuaderno de Jupyter) condicionado a un hecho del usuario, así que se preguntó (§180c): no entra.

**174. ¿Algo que falte en estos doce documentos?**
- Respuesta libre.

---

## §26 · Decisiones abiertas por la segunda revisión

> Salen del doc. 09 §7. Cada una corresponde a un hueco (H8–H13) que los documentos afectados ya señalan en su sitio.

**175. 🟠 Escala de los umbrales de comprensión** *(hueco H8; bloquea las fases 3 y 5)*

Los umbrales (objetivo 85 %, subir con ≥ 90 %, bajar con < 80 %, desbloqueo de niveles) no dicen si se refieren a la comprensión bruta o a la corregida por azar. Con 4 opciones no es un matiz: un 85 % bruto es un 80 % corregido. El resumen muestra la bruta junto a «Objetivo 85 %» (doc. 07 §7.4), mientras el ajuste psicométrico trabaja con la corregida (doc. 03 §6, doc. 06 §6).
- a) **Umbrales en escala bruta (la que ve el usuario), convertidos a corregida solo donde el cálculo lo exige**
- b) Todo en escala corregida, y la interfaz muestra la corregida junto a la bruta
- c) Todo en escala bruta, incluido el ajuste psicométrico
- d) Umbrales en corregida mostrando solo la bruta, que es lo que queda si no se decide: el usuario verá «88 %» y «objetivo no alcanzado» (88 % bruto = 84 % corregido)

→ *Recomiendo **a**. El número que se ve se compara con el objetivo que se ve. La escalera usa el objetivo tal cual, porque ya es una tasa bruta por pregunta (doc. 04 §6.1). El ajuste psicométrico lo convierte con `corrected(objetivo, k)` (doc. 04 §7.1). La **c** sesga el ajuste: la curva logística tiende a 0 y la comprensión bruta tiende a 0,25.*

✅ **Decidido: a** (17-09-2026, por recomendación).

**176. 🟠 Presupuesto del corpus** *(hueco H9; bloquea la fase 3, y sin ella la fase 8 no se completa)*

Con las recomendaciones actuales, la línea base y 60 sesiones de pruebas de transferencia consumen 22 textos y 62 conjuntos nunca usados. Cada experimento consume otros 24 textos y 48 conjuntos. El MVP tiene 12 textos y 24 conjuntos; el corpus completo, 60 y 180: alcanza para **un** experimento de los cuatro (doc. 06 §2.5).
- a) Ampliar la oferta: 100 textos o más antes de la fase 8
- b) Reducir la demanda: 6 ítems por medida comparable en lugar de 10–12, y experimentos de 8 sesiones por condición en lugar de 12 (§130)
- c) Reutilizar textos entre experimentos distintos, con variante nueva, al menos 8 semanas de separación y la reutilización marcada en los datos
- d) **Priorizar dos de los cuatro experimentos y crecer más allá de 60 textos con la promoción de conjuntos del LLM remoto revisados a calidad A (doc. 06 §4)**

→ *Recomiendo **d**: línea base, transferencia y dos experimentos piden unos 70 textos, alcanzables sin escribir todo desde cero. La **b** abarata, pero con 6 ítems cada pregunta vale un 16,7 % y la señal ya es escasa (doc. 06 §9). La **c** mete el recuerdo del texto como variable sin controlar. Revisa el presupuesto al cerrar la fase 5, cuando sepas qué experimentos te interesan de verdad.*

✅ **Decidido: d** (17-09-2026, por recomendación). Los dos experimentos son **B** (RSVP frente a convencional) y **D** (grupos frente a palabra a palabra): el primero pone a prueba la afirmación central del método y el segundo es la única condición cuyo resultado el doc. 01 no se atreve a predecir. **C** (ORP) iba a acumular observaciones pareadas gratis en cada sesión de entrenamiento con texto curado (doc. 07 §7.1), analizables sin gastar corpus; **eso no puede pasar y C se retira de la v1** (26-09-2026, al abrir la fase 8): el par de la sesión completa lee dos trozos **seguidos del mismo texto** y cada texto curado es de un solo trozo, así que el par es siempre de un texto propio con preguntas generadas y la regla de oro lo deja fuera (doc. 06 §2.5, doc. 09 §13). La salida que quedaba —dos curados de la misma familia de género— cuesta dos conjuntos por sesión y está fuera de este presupuesto. C queda **descrito y sin poderse empezar**, como **E**.

**177. 🟠 Variantes para las pruebas de retención** *(hueco H10; bloquea la fase 7)*

Cuatro ventanas (inmediata, 10 min, 24 h y 7 días), con una variante paralela cada una, piden cuatro conjuntos por texto. El corpus prevé tres, y dos en el MVP (doc. 06 §2.1 y §7).
- a) Cuatro variantes por texto: un tercio más de ítems que escribir
- b) **Tres variantes: la B se reparte entre 10 min y 24 h (3 ítems cada una) y la C cubre los 7 días**; las pruebas diferidas pasan de 4 a 3 ítems
- c) La prueba de 10 min solo en sesiones de entrenamiento con texto propio, donde valen preguntas generadas
- d) Sin prueba de 7 días en los textos curados; la C se reparte entre 10 min y 24 h

→ *Recomiendo **b** si en §176 las medidas comparables usan 6 ítems. Si mantienen 10–12, la prueba inmediata ya gasta dos variantes, solo queda una para todas las diferidas y la opción realista es **d**.*

✅ **Decidido: d** (17-09-2026, por recomendación).

**178. 🟠 Niveles: una sola palanca por nivel** *(hueco H11; bloquea la fase 5)*

La tabla del doc. 07 §6 mueve dos o tres palancas a la vez en los niveles 2, 5 y 7, contra su propia regla. Además fija el WPM en los niveles 2 y 5, cuando el WPM ya lo gobierna el adaptativo (doc. 04 §6).
- a) **Adoptar la tabla propuesta en doc. 07 §6.1**: una palanca por nivel y el WPM solo en manos del adaptativo
- b) Mantener la tabla y relajar la regla a "una palanca de presentación, más el WPM"
- c) Pasar a 12 niveles para mover una palanca cada vez sin perder ninguno de los pasos originales
- d) Mantener la tabla, con el WPM de cada nivel solo como punto de partida del adaptativo

→ *Recomiendo **a**. La regla es la que permite saber qué produjo una caída de comprensión, y dos sistemas decidiendo el WPM acaban peleándose.*

✅ **Decidido: a** (17-09-2026, por recomendación).

**179. 🔴 Alcance de "ningún WPM sin su comprensión"** *(hueco H12; P1 del doc. 00 y regla 2 de `CLAUDE.md`)*

Leído al pie de la letra, P1 prohíbe cosas que el propio diseño muestra: el WPM en curso dentro del lector (doc. 07 §2.1), el selector de velocidad del panel de control (§2.7) y la velocidad sugerida de la pantalla de revisión (doc. 05 §4).
- a) **La regla vale para resultados**: resúmenes, estadísticas, gráficos, informes y notificaciones. Los WPM objetivo o en curso del lector, los controles y los ajustes están permitidos
- b) Al pie de la letra: tampoco en el lector, así que se quita el WPM de la pantalla de lectura
- c) **a**, y además el WPM del lector se oculta durante los bloques experimentales
- d) **a**, y el resumen semanal (§144) cuenta como resultado

→ *Recomiendo **a** para la fase 1 y **c** a partir de la fase 8: ver la velocidad durante un experimento es una fuente de expectativa (doc. 08 §1).*

✅ **Decidido: a** (17-09-2026). **Y c a partir de la fase 8** (26-09-2026, al abrirla), que es lo que la
recomendación decía: el WPM del lector **se oculta durante los bloques de un experimento**, porque ver la
velocidad mientras se mide es una fuente de expectativa (doc. 08 §1). Fuera de un experimento no cambia
nada. La pantalla es de la capa D de esa fase: hoy no hay ningún bloque de experimento que ocultar.

**180. 🔴 Qué pasa con las preguntas que no respondas** *(hueco H13)*

La cabecera de este documento dice que lo no respondido se implementa con la recomendación. El doc. 11 §3, y con él `CLAUDE.md`, dice que Claude pregunte antes de elegir. Además, varias recomendaciones son compuestas ("a/d", "b + d") y §169 y §170 no tienen ninguna.
- a) Se aplica la recomendación; si es compuesta, la primera opción
- b) Claude pregunta siempre antes de implementar algo que dependa de una decisión sin responder
- c) **Se aplica la recomendación a lo no marcado; se pregunta por las 🔴 y 🟠 y por las recomendaciones compuestas o ausentes**
- d) Se responden todas antes de empezar la fase 1

→ *Recomiendo **c**: las preguntas sin marcar tienen valores por defecto razonables, y las que bloquean fases son justo las que no conviene que decida nadie más que tú.*

✅ **Decidido: c** (17-09-2026).

---

## §27 · Fuerza (fase 12)

> Las decisiones que tomaste al encargar la fase 12, el 16-10-2026, en una sesión de preguntas (`docs/encargos/fase-12-fuerza.md`, §2). Ninguna tenía pregunta en este cuestionario, así que van aquí como preguntas nuevas, ya respondidas, con lo que se preguntó y lo que decidiste; no se vuelven a preguntar. Empiezan en la §200 para no chocar con las que pueda añadir la fase 11, que va en paralelo (doc. 09 G760), y la numeración es provisional hasta la capa G. Lo que se sigue de cada una, en doc. 09 §20 (G757 en adelante). La §217 es posterior: la decidiste el 21-10-2026, con la capa C2a.

**200. Dónde vive el registro de fuerza**
Si el registro del gimnasio es una función de Lectio o una app aparte.

✅ **Decidido: dentro de Lectio** (16-10-2026), que pasa a ser tu app de entrenamiento —lectura, fuerza y lo que venga—. **El nombre se queda.** Lo que une a los dos instrumentos es el método —medir, no prometer; congelar la configuración de cada sesión; no enseñar nada que no se haya medido—, y por eso doc. 00 se reescribe para que los principios hablen de medir y no de leer.

**201. Orden respecto a la fase 11**
Si la fase 12 espera a que la 11 —el lector cómodo y la tableta— esté hecha y fusionada, o va a la vez.

✅ **Decidido: en paralelo con la 11** (16-10-2026). Primero la pusiste detrás —«el lector cómodo en la tableta va primero»— y el mismo día lo cambiaste: «pero esta fase es idependiente a la 11, por lo que ya podrias empezarlo no? solo que en el ultimo paso habria que poner un boton para acceder a la seccion de entreno de gimansio». La fase sale de `main` sin esperar a la 11, y su único punto de contacto con ella, la entrada «Fuerza» del inicio y su ruta, va en su última capa (doc. 09 G757, G764).

**202. Qué se registra**
Hasta dónde llega la primera versión: solo series y repeticiones, o también descansos, técnica y vídeo.

✅ **Decidido: todo, en la V1** (16-10-2026): serie a serie —ejercicio, carga, reps, inicio y fin—, los descansos y la duración, la técnica —profundidad de la sentadilla, tempo y velocidad de la barra, rango completo— y **un clip por serie**. Lo que un plano frontal no deja medir nace «sin medir» y solo se mide si las sesiones reales demuestran que se lee (§211).

**203. La escena**
Dónde y cómo se entrena.

✅ **Decidido** (16-10-2026): **en casa, en tu gimnasio, siempre solo**. Un rack con la barra de dominadas encima, el banco que se mete en el rack, y **luz natural que cambia**.

**204. La cámara**
Con qué se graba y desde dónde.

✅ **Decidido** (16-10-2026): **la Galaxy Tab S10 FE+**, fija en un trípode, con **un solo encuadre**, **de frente** —la barra cruza la imagen— y con la **cámara frontal**, para que la pantalla te mire. **A batería**, en sesiones de **30 a 45 minutos**.

**205. Los discos y la carga**
Qué discos hay y cómo se reconoce la carga en la imagen.

✅ **Decidido** (16-10-2026): **dos de cada** —5, 10, 15 y 20 kg—: como mucho 20 + 2 × 50 = **120 kg**, cuatro discos por lado. La carga es **siempre simétrica**. Diámetros **distintos, de mayor a menor**, y grosores distintos. **Papel de color pegado** en el canto, con colores que eliges tú, para leer la carga. **La misma barra de 20 kg** en banca y sentadilla, y se recarga dentro del encuadre. **Dominadas solo con el peso corporal.**

✅ **Cambiado el 21-10-2026** (§217): tus discos tienen **todos el mismo diámetro**, no distintos, y la carga se lee **por el grosor**, sin papel de color ni tarjeta de referencia.

**206. El programa**
Si se apunta antes de grabar lo que se va a hacer.

✅ **Decidido: libre** (16-10-2026). No se apunta nada antes de grabar: el detector descubre lo que hiciste.

**207. Quién analiza el vídeo**
En la tableta o en el PC, en directo o después.

✅ **Decidido: el PC, con el vídeo en directo** (16-10-2026), por un **puerto de la red local, como Ollama**, con **un solo detector**. Sin PC o sin Wi-Fi, la tableta **solo graba** y se analiza al reconectar; ese día no hay nada en vivo. El PC tiene GPU NVIDIA dedicada y lo enciendes antes de entrenar. **El servicio del PC va en este repositorio** (`pc/fuerza/`).

**208. Lo que se ve y se oye en vivo**
Qué te devuelve la tableta mientras entrenas.

✅ **Decidido** (16-10-2026): **pitidos** —uno por rep y otro al cerrar la serie; nada de voz—, la **pantalla grande entre series** —reps, carga y el descanso corriendo— y **el descanso en vivo**.

**209. Lo dudoso**
Qué pasa con lo que el detector no da por seguro.

✅ **Decidido: se pregunta en el descanso** (16-10-2026), en la pantalla grande, y se corrige con un toque antes de la serie siguiente.

**210. Dónde van los datos**
En qué aparato se guarda el registro.

✅ **Decidido: solo en la tableta** (16-10-2026). El Pixel 7 no sabe nada del gimnasio, y el PC no guarda ningún registro: solo los clips. Al escribir el encargo decía «en `lectio.db`»; con la fase en paralelo va en una base propia, `strength.db` (doc. 09 G758).

**211. Qué es una rep, una serie y un descanso**
Las definiciones con que se cuenta.

✅ **Decidido** (16-10-2026): **toda subida y bajada es una rep**, y el rango completo y la profundidad son **atributos** de cada una: la serie dice «5 reps, 4 completas». Una **serie** son reps separadas por una pausa corta, y una pausa mayor la cierra; la cifra se guarda con la sesión. Un **descanso** va del fin de la última rep al inicio de la primera de la serie siguiente: cambiar discos y salir del plano están dentro. **La barra vacía cuenta**: una serie con la barra sola es una serie de 20 kg. El detalle, en doc. 04 §9.

**212. El vídeo**
Qué se conserva de la grabación.

✅ **Decidido** (16-10-2026): **el entero se borra** cuando el registro es definitivo, y **los clips de cada serie se quedan en el PC**.

**213. Empezar y parar**
Si la sesión empieza y acaba sola.

✅ **Decidido: todo a mano, nada automático** (16-10-2026): un toque para grabar y otro para parar.

**214. El panel**
Qué cifras enseña el panel de la fuerza.

✅ **Decidido** (16-10-2026): **carga y reps por sesión** —la mejor serie y el tonelaje—, **los descansos y la duración**, el **1RM estimado**, etiquetado 🟦 y con su fórmula guardada, y el **peso corporal apuntado a mano**.

**215. El criterio de aceptación**
Cuándo se da por bueno el registro.

✅ **Decidido** (16-10-2026): **en diez sesiones seguidas, como mucho una rep mal por sesión antes de la corrección, y la carga por color sin fallar nunca**. Se mide desde lo que detectó el PC frente a lo que confirmaste o corregiste, no de memoria (doc. 08 §8). Desde el 21-10-2026 la carga se lee por el grosor (§217), y el criterio no cambia: ninguna carga mal leída entre las que el detector dio por seguras, contada con `LoadAudit` sobre lo que revises en «Las cargas de hoy» (doc. 04 §9.9).

**216. Las maquetas**
Cuál de las variantes de cada pantalla se construye (lienzo «Lectio · fuerza», con la tableta en vertical).

✅ **Decidido** (16-10-2026, «Elijo lo que recomiendas»): **en el inicio, la tarjeta «Fuerza»** (A); **durante la serie, el recuento con el ejercicio y la carga** (B); **entre series, el resultado arriba y el descanso abajo** (A); y **el panel por ejercicio** (A). El resto de las pantallas —la sección con el encuadre, el PC y la batería; grabar sin PC; la duda en el descanso; al parar; el registro de una sesión; y los discos, sus colores y el peso corporal—, aprobadas como estaban. La de los discos la rehízo la capa C2a sin colores ni foto (§217, doc. 07 §11.10).

**217. La carga sin colores**
Si la carga se puede leer sin pegar papel de color en los discos.

✅ **Decidido: por el grosor, sin papel ni tarjeta** (21-10-2026). Lo pediste así: «lo de poner colores a los discos me da pereza», «los discos, si los pongo uno encima del otro, son iguales; lo único que cambia es el grosor» y «haz de la mejor forma posible para que detecte el peso de los discos». Así que todos tus discos tienen **el mismo diámetro** —no distintos, como decía la §205— y la carga se lee **por el ancho del canto de cada pila**, con ese diámetro como regla. Lo que te pide: **medir una vez el diámetro y el grosor de cada disco**, en «Discos y peso corporal». Sin calibrar casi nunca estará seguro de una carga nueva, y la preguntará; de que los discos no han cambiado desde la serie anterior se espera, por geometría y sin ninguna sesión real que lo confirme 🟦, que lo esté a menudo, y entonces la arrastra sin preguntar. Lo que se sigue, en doc. 09 G853–G885.

---

## Plantilla de respuesta rápida

Copia esto, rellena lo que tengas claro y borra el resto. Lo que dejes vacío va con la recomendación.

```
§1  1_  2_  3_  4_  5_  6_
§2  7_  8_  9_  10_ 11_ 12_ 13_ 14_
§3  15_ 16_ 17_ 18_ 19_ 20_ 21_ 22_
§4  23_ 24_ 25_ 26_ 27_ 28_ 29_ 30_
§5  31_ 32_ 33_ 34_ 35_ 36_ 37_ 38_ 39_
§6  40_ 41_ 42_ 43_ 44_ 45_ 46_
§7  47_ 48_ 49_ 50_ 51_ 52_ 53_
§8  54_ 55_ 56_ 57_ 58_
§9  59_ 60_ 61_ 62_ 63_ 64_ 65_ 66_ 67_
§10 68_ 69_ 70_ 71_ 72_
§11 73_ 74_ 75_ 76_ 77_ 78_ 79_ 80_ 81_ 82_
§12 83_ 84_ 85_ 86_ 87_ 88_ 89_ 90_ 91_ 92_
§13 93_ 94_ 95_ 96_ 97_
§14 98_ 99_ 100_ 101_ 102_ 103_ 104_ 105_ 106_ 107_
§15 108_ 109_ 110_ 111_ 112_ 113_ 114_
§16 115_ 116_ 117_ 118_ 119_ 120_ 121_
§17 122_ 123_ 124_ 125_ 126_ 127_ 128_
§18 129_ 130_ 131_ 132_ 133_ 134_
§19 135_ 136_ 137_ 138_ 139_
§20 140_ 141_ 142_ 143_ 144_
§21 145_ 146_ 147_ 148_ 149_
§22 150_ 151_ 152_ 153_
§23 154_ 155_ 156_ 157_ 158_ 159_
§24 160_ 161_ 162_ 163_ 164_ 165_
§25 166_ 167_ 168_ 169_ 170_ 171_ 172_ 173_
174: ______________________________
§26 175_ 176_ 177_ 178_ 179_ 180_
```

### Las 19 marcadas 🔴 — si solo respondes unas pocas, que sean estas

**1** nombre · **2** paquete · **3** licencia · **7** minSdk · **8** orientación · **15** módulos · **16** inyección de dependencias · **23** copias de seguridad · **31** temporización · **32** renormalización · **40** estrategia ORP · **73** tamaño del corpus · **83** primera sesión · **84** contenido de la línea base · **98** gesto de pausa · **108** tema · **166** alcance de la v1 · **179** alcance de la regla del WPM · **180** qué pasa con lo que no respondas

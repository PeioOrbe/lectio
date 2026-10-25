# Encargo de redacción: ampliar el corpus curado

> Cómo se escriben textos nuevos para el corpus curado de `docs/06` §2 a partir de fuentes
> públicas, en oleadas. Montado el 26-09-2026, con `div-006` como primer ejemplo. Lo que aquí se
> produce son **borradores de calidad B**: la calidad A la sigue dando una persona (`docs/06` §2.4).

## Qué se decidió al montarlo

- **Temas antes que textos.** La lista está en `temas-candidatos.md`: cien líneas, una por tema.
  Quien va a leer tacha los que ya conoce, porque ese es el filtro 1 de `docs/06` §2.3 aplicado
  pronto y barato. Un tema que conoces da ítems que aciertas sin leer.
- **Oleadas de 10 textos**, cada una revisada por ti antes de lanzar la siguiente, y no cien de
  golpe. El cuello de botella es tu revisión: cada texto son 14 ítems con A y B, o 21 con A, B y C.
- **Orden de los géneros.** Primero `DIVULGACION`, hasta unos 24 textos, que es lo que pide cada
  experimento (`docs/06` §2.5). Después `CIENTIFICO` (6) y `TECNICO` (4), que son los que
  `docs/06` §2.1 prevé para la v1. Hoy hay seis `div` y ningún `cie` ni `tec`.
- **La primera oleada escribe también la variante C**, que no existe en ningún texto (`docs/08`
  §8) y sin la que la retención diferida sobre texto curado dice «sin medir». Es una prueba: pide
  unos 18 hechos separados por una frase entera en 500–700 palabras, y la oleada dirá si caben.
- **Un borrador nuevo no entra en la app hasta que pase la comprobación de hechos y digas que
  sí.** Entrar es copiarlo a `data/corpus/src/main/assets/corpus`; desde ahí viaja como calidad B
  y se entrena con él (`data/corpus/build.gradle.kts`). El validador no comprueba que el texto
  diga la verdad.

## Lista negra de temas

Fuera: biografías y textos centrados en una persona (puede aparecer como parte de un
descubrimiento); política, religión, celebridades, deportes y cultura popular; ficción y opinión;
anécdotas sin contenido conceptual; listas de fechas o nombres; mitos populares; récords y datos
que cambian; medicina con consejos personales; y todo lo que trate de lectura, lectura rápida,
memoria o entrenamiento cognitivo, que contaminaría la medida. Los Nobel y la historia de la
ciencia entran solo si el tema es el descubrimiento o el mecanismo. Y fuera también lo que ya está
en el corpus (`borradores/`).

## El encargo de cada texto

Es lo que recibe el agente que redacta un texto. Cada agente escribe **un** texto.

```
Redacta UN texto nuevo para el corpus curado de Lectio (docs/06 §2), como borrador.
Lee antes docs/06 §2.1–2.3, este documento entero, y usa docs/corpus/borradores/div-006.json
como modelo de formato y docs/corpus/borradores/fuentes/div-006.md como modelo de ficha.

TEMA: el que se te asigna, de docs/corpus/temas-candidatos.md. Identificador: el que se te asigna.

TEXTO
- Género y longitud: DIVULGACION 500–700 palabras, CIENTIFICO 600–900, TECNICO 500–700. Español.
- Prosa continua: sin listas, tablas, títulos, fórmulas ni emojis. Sin subíndices ni
  superíndices («CO2» o «dióxido de carbono») y nada fuera del BMP. NFC, LF, sin espacios al final
  de línea, párrafos separados por UNA línea en blanco, tipografía española («», —).
- Progresión: entrada sencilla con un dato concreto → conceptos explicados antes de usarlos →
  desarrollo → lo más complejo → consecuencias o aplicaciones. La dificultad está en el
  conocimiento, no en el estilo: sin jerga innecesaria y sin tono infantil.
- Material para los ítems: al menos 12 hechos distintos separados por una frase entera (18 si
  escribes A, B y C), porque dos variantes no pueden citar el mismo tramo; un dato concreto en el
  primer tercio que no reaparezca en el último 20 % (RETENTION), uno por variante; una cuenta o
  consecuencia que el texto no haga explícita (INFERENCE); un mecanismo repartido en dos frases
  separadas (CAUSAL); y algo que el lector esperaría y el texto NO menciona (trampa).

FUENTES Y LICENCIA
- Wikipedia y fuentes fiables: instituciones científicas, museos, universidades, organismos
  oficiales, sociedades científicas, divulgación de calidad. Redacta de cero: no copies ni sigas
  frase a frase ninguna fuente. Wikipedia es CC BY-SA, que el esquema excluye.
- Cada cifra o hecho que pregunte un ítem, en dos fuentes independientes (las dos Wikipedias no lo
  son). Si difieren, no la uses o redacta sin ella, y anótalo. Lo que solo tenga una fuente va en
  «sin_segunda_fuente», sin esconderlo. Cita SOLO páginas que hayas abierto: nunca inventes una URL.
- license "PROPIO", attribution "Escrito para el corpus de Lectio", sourceUrl null, author null.

PREGUNTAS
- Conjuntos A y B (y C si se pide), cada uno con 7 ítems: seis que puntúan (LITERAL, MAIN_IDEA,
  INFERENCE, CAUSAL, DETAIL, RETENTION, uno de cada) y la trampa (trap: true, la última).
- 4 opciones. La correcta no es la más larga ni la más corta. Distractores del mismo tipo
  semántico y verosímiles; mejor si salen del propio texto usados en el sitio equivocado. Sin
  «todas/ninguna de las anteriores» salvo en la trampa. La posición de la correcta, repartida.
- Cada ítem con tramo lleva en "evidencia" la CITA LITERAL del texto, una frase o parte de ella que
  aparezca UNA sola vez. NO escribas offsets: los calcula scripts/corpus/ensamblar.py.
- NO escribas id de ítem, answerableWithoutText, reviewedBy, reviewedAt ni textSha256.
- Lee la sección «Trampas que ya hemos pisado» de este documento antes de escribir los ítems.

SALIDA: un solo fichero, build/corpus/<id>.fuente.json, con la forma de
scripts/corpus/ejemplo.fuente.json (la fuente de div-006). Nada más.
NO ejecutes Gradle: otro Gradle puede estar corriendo sobre el mismo árbol.
```

### La forma del fichero fuente

Es el esquema v1 de `docs/06` §2.2 con tres cambios: los ítems no llevan `id`, ni
`answerableWithoutText`, ni offsets; cada ítem lleva `evidencia` (la cita, o `null` en la trampa y
si quieres en `MAIN_IDEA`); y hay un bloque `metadata`, que va a la ficha y no se empaqueta:

```json
"metadata": {
  "verificado": "2026-09-26",
  "resumen": "2–4 frases de qué trata, SIN revelar la respuesta de ningún ítem",
  "fuentes": [{ "titulo": "…", "url": "…", "que": "qué datos se tomaron de ahí" }],
  "sin_segunda_fuente": ["dato y de dónde sale"],
  "cifras_descartadas": ["cifra, qué dice cada fuente y cómo se evitó"],
  "temas_descartados": [],
  "observaciones": []
}
```

El `notes` de cada ítem dice por qué es la correcta y de dónde sale cada distractor.

## El proceso de una oleada

1. **Asignación.** De los temas sin tachar, diez, con su identificador (el siguiente número libre
   del prefijo). Se escribe en el apartado de oleadas de `temas-candidatos.md`.
2. **Redacción**, un agente por texto y en paralelo, con el encargo de arriba. Los agentes no
   ejecutan Gradle y escriben solo su fichero en `build/corpus/`.
3. **Ensamblado**, por quien integra:
   `python scripts/corpus/ensamblar.py build/corpus/<id>.fuente.json`. Calcula los offsets con
   `str.index`, rechaza la cita que no está o está dos veces, y escribe
   `docs/corpus/borradores/<id>.json` y su ficha en `docs/corpus/borradores/fuentes/<id>.md`.
4. **Validación**, una sola vez y por quien integra:
   `./gradlew validateCorpus -Pcorpus=docs/corpus/borradores`. Cero errores; cada aviso se arregla
   o se explica en el `notes` del ítem.
5. **Comprobación de hechos**, por un agente distinto del que redactó, que abre las fuentes de la
   ficha y busca otras: cada frase del texto, verdadera, sin cifras en discordia.
6. **Lectura a ciegas de una máquina**, con la hoja de tapado
   (`-Popts="--hoja-tapado --semilla N"`). Sirve para cazar forma y fugas entre ítems, **no** para
   el filtro 1: lo que acierta un modelo por conocimiento no dice nada de lo que aciertas tú.
7. **Como mucho dos vueltas de arreglo automático.** En A4 quedó medido que iterar contra un
   revisor de máquina no converge: cada ronda encuentra algo distinto (`borradores/validacion-a4.md`).
8. **Tu revisión**, igual que A5 y en este orden: la hoja de tapado, el texto, la hoja de evidencia
   y la ficha de fuentes. La ficha va la última porque nombra datos que preguntan los ítems. Lo que
   sobreviva se firma y se mueve a `aceptados/` (`aceptados/README.md`).

## Trampas que ya hemos pisado

Del piloto, de A4 y de la lectura a ciegas de `div-006`. Cada una se aprendió porque un ítem se
acertaba sin leer.

- **Un nombre propio en un enunciado regala el ítem que pregunta por quién.** Si A-1 dice «Segrè y
  Perrier» y B-1 pregunta quién hizo otra cosa entre esos nombres, se acierta por descarte.
- **Un enunciado que enumera lo que explica la correcta regala el ítem de idea principal** del
  otro conjunto.
- **Las dos correctas de un mismo tipo en A y en B no comparten plantilla** («mucho más viejo que
  lo que aguanta»): ver una da la otra.
- **Marcas que delatan un distractor:** «moderno», «de la época», «nunca», «cualquier», «siempre».
- **La trampa:** sus cebos hablan del mismo asunto que el enunciado y no chocan con otro ítem; la
  correcta no lleva la palabra «texto» si los cebos no la llevan; las cuatro con la misma silueta.
  Aun así, una trampa se reconoce por su forma en cuanto se ha visto otra: es el diseño.
- **Cifras que se delatan por la escala:** si tres opciones llevan «cuatro» y una «cuarenta»,
  sobresale la cuarenta. Mejor cuatro órdenes de magnitud con la misma forma.
- **La cita literal cuenta en contra en los tipos que piden deducir:** una `CAUSAL` o una
  `INFERENCE` que copia más de 30 caracteres seguidos del texto avisa (`LITERAL_QUOTE`).
- **Dos respuestas que comparten tres raíces miden lo mismo** (`ECHO`), aunque sean de tipos
  distintos: se ve en cuanto la idea principal y la causal hablan de lo mismo.
- **«Al principio del texto»** solo si el dato está de verdad en el primer párrafo.

## Lo que enseñó la oleada 1 (26-09-2026)

Diez textos `div` con A, B y C, escritos en tres vueltas de agentes. Cuenta honesta, para decidir
cómo se hace la siguiente.

- **Lo mecánico salió limpio a la primera.** Los diez pasan `validateCorpus` con **cero errores y
  ningún aviso salvo la firma**, con 629–697 palabras y dificultad 0,38–0,42 (banda 0,35–0,50). Los
  redactores escribieron un espejo del validador en Python y lo usaron: en el encargo, las reglas
  del validador copiadas enteras funcionan.
- **La variante C cabe.** Quince tramos con una frase entera entre cada dos, en 500–700 palabras,
  con 35–38 frases de 14–20 palabras: ningún texto dio un `RANGE_OVERLAP`. El coste está en los
  ítems, que son 21 y hay que hacer que no se regalen entre sí.
- **Los hechos son lo que más cuesta.** Después de la redacción, ningún texto pasó limpio al
  primer verificador (entre 2 y 6 errores cada uno); tras una reparación, seis seguían con errores;
  tras la tercera vuelta puntual, los diez quedan en «ok» **con avisos anotados en la ficha**. Los
  errores fueron casi todos de cuatro clases: una cifra en discordia entre fuentes, un cebo que un
  lector informado podía elegir con razón, un dato con una sola fuente y un campo «que» de la ficha
  que decía más de lo que decía la página. Dos fuentes «independientes» resultaron a menudo ser la
  misma cadena repetida (Wikipedia, dos divulgadores y un blog): hay que abrir la primaria.
- **La lectura a ciegas de un modelo acierta casi todo:** 175 de 180 ítems que puntúan, casi todos
  por conocimiento del tema. No dice nada de lo que aciertas tú (filtro 1); sí sirvió para cazar
  fugas entre ítems y formas que delatan.
- **Lo que no se arregla.** Las trampas se reconocen por su forma; una tesis única hace que los
  dos `MAIN_IDEA` de A y B se den la respuesta; y algunos ítems se aciertan por lógica. Es el
  diseño de `docs/06`, no un defecto de la oleada.
- **Coste:** unos **18,7 millones de tokens de subagentes y unas 2 h 50 min** de reloj para diez
  textos (10,3 M la redacción con su primer verificador, 6,4 M la segunda vuelta, 2,0 M la
  tercera). Cien textos así serían unos 190 millones. Para escalar sin multiplicarlo: **quitar el
  paso «reparar» de la primera vuelta y comprobar los hechos una sola vez con dos verificadores
  a la vez**, y dejar la lectura a ciegas para el final.
- **Nada se ha copiado a `data/corpus/.../assets`.** Antes de empaquetar variantes C hay que
  comprobar de punta a punta que el cargador las acepta (el esquema sí las admite).

## Piloto del flujo barato (27-09-2026)

Dos textos, `div-017` (plantas CAM) y `div-018` (efecto Leidenfrost), con A y B, para medir si el
coste de la oleada 1 se puede bajar. Se quedan en `build/corpus/piloto/` y **no** en `borradores/`:
son una medida, no corpus.

**El flujo.** Todo lo que se puede decidir sin modelo lo hace un script: `scripts/corpus/fuentes.py`
baja las dos ediciones de Wikipedia con su revisión fija (`curl`, cero tokens);
`scripts/corpus/piloto.py` comprueba que cada cita del dossier es literal, **elige qué frase respalda
cada ítem** (diez frases separadas, dos en el primer tercio, sin eco al final), monta, pasa el
validador real y aplica parches. Los modelos hacen cuatro tareas pequeñas, cada una de un solo fichero
y sin buscar en la web: dossier (Haiku), texto por frases con sus hechos, ítems sobre el plan y
verificación que devuelve parches (Sonnet). Se miden con `scripts/corpus/medir_tokens.py`, que suma lo
que la API anota en cada turno de cada agente.

| Por texto | Oleada 1 | Piloto |
|---|---|---|
| Turnos de agente | 619 | 33 |
| Llamadas a herramientas | 421 | 15 |
| Tokens procesados, caché incluida | 114 M | 2,1 M |
| Coste equivalente (entrada = 1, caché escrita = 1,25, leída = 0,1, salida = 5) | 18,8 M | 1,2 M |

**Unas dieciséis veces más barato**, sin contar el primer intento fallido; contándolo, siete veces y
media. La cifra de «tokens de subagentes» que da la herramienta de workflows (18,7 M la oleada 1) se
parece al coste equivalente pero no es una suma de tokens: la medida buena sale de las transcripciones.

**Lo que enseñó el fallo.** El primer redactor recibió texto e ítems a la vez, con todas las reglas
numéricas (números de frase, separaciones, primer tercio). Los dos agentes deliberaron hasta agotar
64 000 tokens de salida, cuatro veces cada uno, y no entregaron nada: 450 000 tokens de salida
perdidos. **Una restricción combinatoria no se le pide a un modelo: la resuelve un script.** Con el
plan hecho por el script, texto e ítems salieron en cuatro turnos cada uno.

**Lo mecánico, perfecto; lo semántico, peor que la oleada 1.** Los dos textos acaban con cero errores
y cero avisos del validador, y cada frase remite a un hecho con su cita literal y su revisión. Pero una
lectura humana encuentra lo que un verificador de una sola pasada dejó pasar:

- en `div-017`, un conector que inventa una causa («las plantas con fotosíntesis común pierden **así**
  el noventa y siete por ciento»), una `INFERENCE` cuya respuesta no sale del texto (B-3, «necesita
  energía»), una trampa con dos respuestas defendibles (B-7), un cebo agramatical (A-7) y un
  `MAIN_IDEA` cuyo enunciado da la respuesta (B-6);
- en `div-018`, un último párrafo confuso («esa misma paradoja» sin antecedente, el efecto Mpemba
  traído sin explicar) e inferencias triviales que se aciertan sin leer (A-1, B-2);
- en los dos, prosa de «hechos cosidos»: correcta, pero menos trabada que la de la oleada 1.

**El verificador de `div-017` se fue de paseo:** 32 turnos y 16 llamadas a herramientas a pesar de
tener prohibido usarlas, el 65 % de todo el piloto, y fue el que peor verificó. `Explore` no obedece
«no uses herramientas»; hace falta un agente al que no se le den.

**Para la siguiente oleada (versión 2, sin probar):**
1. Un tipo de agente propio con solo `Read`, para que ninguno pueda ponerse a buscar.
2. El script marca los conectores causales («así», «por eso», «gracias a») de las frases cuyos hechos
   no son causas, y los hechos del dossier que no encajan en el hilo, para que el verificador los mire.
3. Verificación en dos piezas baratas: frase contra cita (Haiku) e ítems (Sonnet), y antes una lectura a
   ciegas de la hoja con Haiku, en una llamada, para cazar lo que se acierta por lógica o por forma.
4. El dossier propone un guion de cinco o seis pasos y el texto lo sigue, en vez de coser hechos.

Estimación, sin medir: 1,5 M de coste equivalente por texto, unas doce veces menos que la oleada 1.

## Versión 2 del flujo barato (27-09-2026)

Los mismos dos temas, con las mismas revisiones de Wikipedia, en `build/corpus/piloto2/`. Cambios:
los datos van **dentro del encargo** de cada agente (`scripts/corpus/workflow_v2.py` genera el
workflow con ellos, así que ningún agente abre un fichero ni tiene nada que explorar); el dossier trae
un **guion** que el texto sigue; la comprobación **frase contra cita** va antes de escribir los ítems;
el script pone los hechos de cada ítem desde su plan y reordena opciones cuando la correcta se repite
de posición; y hay una lectura a ciegas barata (Haiku) antes del verificador de ítems.

| Por texto | Oleada 1 | Piloto v1 | Piloto v2 |
|---|---|---|---|
| Turnos de agente | 619 | 33 | 22 |
| Llamadas a herramientas | 421 | 15 | 9 |
| Tokens procesados, caché incluida | 114 M | 2,1 M | 0,95 M |
| Coste equivalente | 18,8 M | 1,2 M | 1,5 M |
| Avisos del validador al final | 0 | 0 | 0 |

**Unas trece veces más barato que la oleada 1**, con una repetición incluida. Cuesta algo más que la v1
porque tiene más pasos y porque ahora **la salida es el 57 % del coste** —el verificador de ítems con
esfuerzo alto es el paso más caro—, pero la calidad sube de forma visible:

- **Texto.** Leidenfrost sigue un arco claro (la gota, la capa de vapor, el aislamiento, las calderas y
  la vuelta a la pregunta). CAM mejora en estructura pero conserva frases de relleno o repetidas, y
  **pide una pasada humana de estilo**. Ningún conector inventa ya una causa.
- **Ítems.** Opciones que responden a la pregunta con naturalidad, casi sin cebos absurdos, y los que
  la lectura a ciegas acertaba por lógica, reescritos. Quedan riesgos de filtro 1, que son tuyos.

**Lo que enseñó la v2:**
- **Con los datos en el encargo, cada agente hace una sola llamada** (la de devolver el resultado) en
  dos o tres turnos. En la v1, un verificador que tenía que leer un fichero hizo dieciséis.
- **Haiku comprueba bien frase contra cita, pero obedece demasiado.** Con una marca ambigua («usa hechos
  tangenciales») vació diecisiete frases correctas de Leidenfrost y las cambió por relleno; ese
  resultado se descartó y el paso se repitió con el encargo corregido (tres parches sensatos). En CAM
  añadió una vez un dato que ninguna cita daba. **Lo que va al verificador tienen que ser errores
  posibles, no pistas**, y el encargo tiene que prohibir vaciar y añadir.
- **Un modelo no cuadra longitudes a la primera:** el verificador arregló unas y descuadró otras, y hizo
  falta una vuelta corta con las longitudes ya contadas en el encargo. Lo que es mecánico —la posición
  de la correcta— lo hace el script.
- **Cada agente arrastra unos 50 000 tokens fijos** (instrucciones del sistema y herramientas). Se escriben
  en caché una vez y los agentes que arrancan a la vez los leen a una décima parte del precio: conviene
  lanzar juntos los agentes del mismo paso.

**Para producción** faltan dos cosas, sin medir: bajar el verificador de ítems a esfuerzo medio (es el
paso más caro) y encadenar los pasos en un solo workflow por oleada con la lógica determinista en el
propio script, para que quien orquesta no tenga que intervenir entre paso y paso. El validador real
seguiría fuera, porque es Gradle.

## El flujo mínimo v3 (25-10-2026)

Para la oleada 2 (`div-019` a `div-028`, informática, redes y ciberseguridad) el usuario pidió gastar el
mínimo de tokens: «solo tienes que leer la Wikipedia, hacer el texto y hacer las preguntas». El flujo es
`scripts/corpus/v3.py` y se diferencia del v2 en lo que **quita**:

- **Una sola edición de Wikipedia**, la española, recortada a 12.000 caracteres. Sin la inglesa no hay
  hechos «coincidentes»: la rebaja de contraste del v2 se hace mayor.
- **Un agente por texto y una sola pasada.** Sin dossier de hechos, sin comprobación de frases por un
  segundo modelo, sin lectura a ciegas y sin verificador. El encargo (`build/corpus/v3/<id>.encargo.md`,
  ~14.000 caracteres) lo genera el script con la fuente dentro, así que el agente solo hace `Read` y
  devuelve un JSON.
- **El agente es `corpus-lector`** (solo `Read`, sistema mínimo): arrastra ~56.000 tokens de contexto por
  turno, y el `general-purpose` ~103.000 porque carga el `CLAUDE.md` entero.
- **Lo determinista, fuera del modelo y gratis:** `v3.py extraer` saca el JSON de la transcripción del
  agente; `comprobar` monta la fuente, la ensambla, pasa el validador real con `java` directo (0,6 s,
  sin Gradle, en paralelo; classpath en `build/corpus/v3/cp.txt`, de `cp.init.gradle`) y vigila la
  fidelidad con dos guardas que sustituyen al segundo modelo: **toda cifra y todo nombre propio del texto
  tiene que estar en la fuente**, y **no se copian doce palabras seguidas de ella** (salvo listas de
  nombres y cifras). `integrar` lo deja en `borradores/` con su ficha.
- **Los avisos del validador no bloquean:** van a las «Observaciones» de la ficha. Los **errores**, sí.

**Lo que cuesta, medido** (tokens leídos de las transcripciones, **una vez por mensaje**: el registro
repite el uso en cada bloque de un mismo mensaje, y `medir_tokens.py` lo suma de más): el piloto con
`general-purpose` fueron **1,25 M brutos y 3 rondas** (574.000 ponderados por precio); con `corpus-lector`,
**167.000 brutos por texto** (273.000 ponderados), de los que la salida es 28.000–56.000 tokens, casi todo
razonamiento. La oleada entera de 10 textos, **2,75 M** brutos contando el piloto caro, frente a unos
15 M al ritmo del v2 y los 188 M de la oleada 1. Sin tocar: `effort: low` en la definición del agente no
se aplicó en esa sesión.

**Lo que no hace, y la revisión humana tiene que cubrir:** nadie contrastó los hechos con una segunda
fuente, y un script no ve una causa mal atribuida («esa tendencia se llama…») ni un hecho de otro
fenómeno vecino que el modelo mezcló (en `div-028`, Spectre y Meltdown). Las fichas lo dicen.

### Lo que enseñó la oleada 3 del flujo mínimo v3 (50 textos, 25-10-2026)

- **Los agentes escriben su fichero.** `corpus-lector` lleva `Read` y `Write`: lee su encargo, escribe
  `build/corpus/v3/<id>.redaccion.json` y responde `<id>: escrito`. Así los 50 JSON no pasan por la conversación
  de quien coordina (~7.000 tokens cada uno, 350.000 en total) y no hay que extraerlos de la transcripción.
- **La sesión admite 20 subagentes a la vez** (`CLAUDE_CODE_MAX_CONCURRENT_SUBAGENTS`): se lanzan en cuanto se
  libera un hueco y los rechazados no gastan nada.
- **Qué falló y cómo se arregló, casi todo sin modelo.** De los 50, 19 salieron limpios. El resto: 15 con un
  `INFERENCE` sin cita, 7 con dos ítems que citaban la misma frase y 1 con una `RETENTION` fuera del primer
  tercio (`v3.py reparar` reasigna la cita por solapamiento de palabras, y lo anota en el `notes` del ítem);
  3 trampas que nombraban «ello» (cambiado a «eso»); y 16 frases con doce palabras o más copiadas de la
  fuente (`v3.py copias` las junta en **un** encargo para un solo agente y `v3.py aplicar` las sustituye). Cinco
  copias cruzaban el final de una frase y el detector por frases no las veía; y dos ítems, más un par de
  nombres que el agente añadió de su cosecha, se arreglaron a mano.
- **Avisos que quedan** (no bloquean, van a la ficha de cada texto): 113 `RANGE_OVERLAP` (dos ítems citan frases
  pegadas), 30 `RETENTION_RECENCY` (una palabra de la correcta vuelve a salir al final), 14 `LITERAL_QUOTE`, 3 `ECHO`,
  2 `OPTION_LENGTH` y 1 `TEMPLATE`. Los 85 textos de `borradores/` pasan el validador con 0 errores.
- **Coste real, sin duplicados:** 51 agentes, **12,4 M de tokens brutos** (6,2 M de caché leída, 4,7 M de entrada
  nueva y 1,5 M de salida), unos **247.000 por texto**, o 279.000 ponderando la salida por su precio. Más que los
  167.000 de la oleada 2 porque ahora cada agente da un turno más (leer, escribir, confirmar), y cada turno
  relee ~60.000 tokens de contexto fijo. La cifra que da cada agente al terminar (`subagent_tokens`, ~93.000)
  **no cuenta la caché y no sirve para esto**: con ella se estimó 4,5 M y era casi el triple.

# 01 — Revisión crítica: qué propone Campayo, qué muestra la investigación, qué es hipótesis nuestra

> Este documento se escribe **antes** de implementar nada, y es el que autoriza o desautoriza cada característica.
> Regla: si una característica solo se sostiene en 🟨 o 🟦, se implementa **como experimento medible**, nunca como promesa.

**Aviso de método.** Las referencias de este documento se han localizado y contrastado en fuentes públicas. Antes de publicar la app conviene verificar cada una contra el artículo original: los datos numéricos citados proceden de resúmenes y páginas de editorial, no de una lectura íntegra de cada PDF.

---

## 1. El punto de partida: qué sabemos de la lectura normal

Estos son los números de referencia sobre los que se apoya todo lo demás. Son 🟩 EVIDENCIA.

| Parámetro | Valor típico en lectores adultos hábiles | Fuente |
|---|---|---|
| Velocidad de lectura silenciosa (no ficción, inglés) | **238 palabras/min**, rango 175–300, DE ≈ 51 | Brysbaert (2019) |
| Velocidad de lectura silenciosa (ficción) | **260 palabras/min**, rango 200–320 | Brysbaert (2019) |
| Lectura en voz alta | **183 palabras/min** | Brysbaert (2019) |
| Duración media de fijación | ~200–250 ms | Rayner (1998) |
| Longitud media de sacada | ~7–9 espacios de carácter | Rayner (1998) |
| Proporción de regresiones | ~10–15 % de las sacadas | Rayner (1998) |
| Amplitud perceptiva (alfabetos de izquierda a derecha) | ~3–4 caracteres a la **izquierda** de la fijación, ~14–15 a la **derecha** — asimétrica | McConkie y Rayner (1975); Rayner (1998) |
| Amplitud de identificación de palabras | Bastante menor que la amplitud perceptiva | Rayner (1998) |

**Consecuencias directas para el diseño:**

1. La amplitud perceptiva es **asimétrica y modesta**. No hay base para prometer que se capten líneas enteras, ni párrafos, de una fijación. Los niveles de campo visual del documento 07 están calibrados dentro de este orden de magnitud, no por encima.
2. Un WPM basal realista para un usuario hispanohablante adulto está en la zona de **200–260**. La app calcula el basal del usuario en lugar de asumirlo, pero usa este rango como comprobación de cordura: si la primera medición da 700 WPM con 95 % de comprensión, lo más probable es que el test de comprensión sea malo, no que el usuario sea excepcional.
3. **Español e inglés no son intercambiables.** Brysbaert (2019) señala que las tasas en otras lenguas se predicen razonablemente ajustando cuántas palabras necesita cada lengua para transmitir el mismo mensaje, y su revisión incluye estudios en español. 🟦 **Hipótesis operativa:** como el español tiende a necesitar más palabras y más sílabas que el inglés para el mismo contenido —es un hecho conocido en localización, con factores de expansión habitualmente citados entre el 15 % y el 30 %, aunque referidos sobre todo a caracteres—, un mismo WPM representaría **menos información por minuto** en español. Conviene no dar por buena una cifra concreta de conversión: la app guarda también **caracteres por minuto** y **sílabas por minuto**, menos dependientes de la lengua, y si algún día se entrena en dos idiomas será el propio usuario quien estime su factor personal en lugar de heredar uno de la bibliografía.

---

## 2. Tabla maestra: característica por característica

### 2.1 Fijaciones y captación de grupos de palabras

| | |
|---|---|
| 🟨 **Campayo propone** | Que se puede entrenar la lectura para pasar de recorrer palabra a palabra a hacer "paradas" (fijaciones) que capten un grupo de palabras a la vez, y que ese número de palabras por fijación se amplía progresivamente con práctica. Estructura su curso en ejercicios de 3 "fotos" por renglón, luego 2, y luego menos. |
| 🟩 **La investigación muestra** | Que la lectura normal **ya funciona** por fijaciones y sacadas, no palabra a palabra de forma continua (Rayner, 1998). Que la amplitud perceptiva es real pero limitada y asimétrica (McConkie y Rayner, 1975). Que los lectores más rápidos tienen amplitudes perceptivas **mayores** que los lentos: Rayner, Slattery y Bélanger (2010) comparan lectores a ~330 ppm con lectores a ~200 ppm y encuentran esa diferencia. |
| ⚠️ **El matiz decisivo** | Rayner et al. (2010) muestran una **correlación**, no una dirección causal establecida. Que los lectores rápidos tengan más amplitud perceptiva no demuestra que entrenar la amplitud perceptiva produzca lectores rápidos. Podría ser al revés: procesar el lenguaje con más eficacia permite extraer más de la periferia. Esta distinción es el corazón honesto del proyecto. |
| 🟦 **Nuestra hipótesis** | Que forzar fijaciones en posiciones predeterminadas con grupos progresivamente mayores produce alguna mejora medible en velocidad **sin** caída de comprensión, para este usuario. |
| 🔬 **Cómo lo medimos** | Experimento D del doc. 08: bloques de lectura por grupos frente a lectura **palabra a palabra** sobre textos equiparados, con comprensión medida con ítems del corpus curado. El contraste es el **modo 2** y no la lectura convencional, decidido al abrir la fase 8 (doc. 08 §8): es el que aísla la palanca, porque lo único que cambia entre los dos es cuántas palabras van por fijación. Y sobre todo: **test de transferencia** — si mejora solo dentro del modo grupos, no hemos entrenado lectura, hemos entrenado el modo grupos. |

### 2.2 "Lectura fotográfica"

| | |
|---|---|
| 🟨 **Campayo propone** | El término describe una captación visual rápida de un conjunto de texto mediante fijaciones, por analogía con una instantánea. |
| 🟩 **La investigación muestra** | Que la información obtenida por visión periférica "aparece borrosa y desenfocada" y que la idea de absorber frases, párrafos o páginas enteras de un vistazo choca con los límites cognitivos conocidos (Rayner et al., 2016). |
| 🚫 **Lo que la app no hará** | Usar "fotográfica" sin explicación. En la interfaz el término aparece siempre como *"lo que Campayo llama lectura fotográfica"*, con una nota que aclara que no hay ninguna captura de imagen de la página, sino un intento de captar un grupo de palabras en una fijación breve. |
| 🔬 **Cómo lo medimos** | Indirectamente: el nivel máximo de palabras por fijación que el usuario sostiene con ≥ 85 % de comprensión. Ese número es el techo real y sustituye a cualquier metáfora. |

### 2.3 Ampliación del campo visual

| | |
|---|---|
| 🟨 **Campayo propone** | Ampliar lateralmente el campo visual "de forma natural" con ejercicios. |
| 🟩 **La investigación muestra** | Que el campo visual **anatómico** no se amplía con entrenamiento de lectura. Lo que varía entre lectores es la amplitud perceptiva **funcional**: cuánta información útil se extrae de la región disponible (Rayner et al., 2010). |
| 🚫 **Lo que la app no hará** | Decir "amplía tu campo visual". Dice: **"mejora tu aprovechamiento de la información fuera del centro de fijación"**. Es más largo y es lo correcto. |
| 🔬 **Cómo lo medimos** | Ejercicios de campo visual con detección en posiciones excéntricas controladas (doc. 07 §4). Métrica: excentricidad máxima, en grados aproximados, con ≥ 80 % de aciertos a una exposición dada. Es una medida psicofísica sencilla y repetible, y da una curva de progreso honesta. |

### 2.4 RSVP

| | |
|---|---|
| 🟩 **Hecho** | RSVP es una técnica de presentación establecida en investigación de procesamiento del lenguaje. Reduce la necesidad de ejecutar sacadas entre palabras porque la posición es aproximadamente fija. |
| 🟩 **La investigación muestra (y esto es incómodo)** | Benedetto et al. (2015), comparando Spritz con lectura tradicional: **sin ventaja de velocidad** (209 ppm con Spritz frente a 200 ppm tradicional, diferencia no significativa, p = .160) y **peor comprensión literal** (60 % con Spritz frente a 72 % tradicional, p = .009). La comprensión inferencial no difirió (44 % frente a 48 %). Además, la tasa de parpadeo cayó de 8,5 a 4,67 por minuto, lo que apunta a mayor fatiga visual, no menor. |
| 🟩 **Y además** | Schotter, Tran y Rayner (2014) impidieron las regresiones con un paradigma de máscara y encontraron que la imposibilidad de releer **perjudicó la comprensión**, y no solo en frases ambiguas. Concluyen explícitamente que esto "pone en cuestión la viabilidad de las apps de lectura rápida que eliminan los movimientos oculares (p. ej., las que usan RSVP)". |
| ❌ **NO demostrado** | Que eliminar los movimientos oculares mejore la lectura funcional. La evidencia disponible apunta más bien en contra. |
| 🟦 **Nuestra hipótesis, reformulada con honestidad** | RSVP **no** se incluye porque creamos que es superior. Se incluye porque (a) es un buen estímulo de entrenamiento para reducir la subvocalización y la dependencia del recorrido palabra a palabra, (b) permite forzar un ritmo que el lector no se impondría solo, y (c) **es exactamente la afirmación que el usuario quiere someter a prueba con sus propios datos**. |
| 🔬 **Cómo lo medimos** | Experimentos A/B/C del doc. 08, con la predicción explícita registrada antes de empezar: *esperamos que RSVP no supere a la lectura convencional en velocidad efectiva*. Si los datos del usuario contradicen esa predicción, mejor: es un resultado. |
| 🛠️ **Consecuencia de diseño** | Como las regresiones importan, el modo RSVP **tiene** función de retroceso (←) y se registra cuántas veces se usa. "Retrocesos por cada 100 palabras" es una métrica de primer nivel, no un detalle. |

### 2.5 OVP / ORP

| | |
|---|---|
| 🟩 **Hecho experimental** | El efecto de posición óptima de visión existe: dónde cae la fijación dentro de una palabra aislada influye en la facilidad de reconocerla. En lenguas alfabéticas como el inglés y el francés, la posición favorable está **un poco a la izquierda del centro** de la palabra, con latencias de decisión léxica y tiempos de denominación menores y menos refijaciones (O'Regan et al., 1984; Vitu, O'Regan y Mittau, 1990; Brysbaert y Nazir, 2005). |
| 🟩 **Y un matiz importante** | Durante la lectura natural existe además la *preferred viewing location* (PVL), donde de hecho caen las fijaciones, también algo a la izquierda del centro. Pero Vitu et al. (2001) describen un **efecto OVP invertido** para las duraciones de fijación en lectura continua: las fijaciones son **más cortas** en el centro de la palabra, no más largas. Es decir, OVP en palabras aisladas y OVP en lectura continua **no se comportan igual**. |
| ❌ **NO demostrado** | Que alinear esa posición con un marcador fijo en una presentación RSVP produzca lectura más rápida con la misma comprensión. Benedetto et al. (2015) señalan justamente que la supuesta ventaja del ORP queda anulada porque el formato suprime el procesamiento parafoveal y las regresiones. |
| ❌ **Y desde luego no** | Que exista una letra exacta que sea "el ORP" de cada palabra. La posición depende de longitud, estructura, frecuencia, ambigüedad y lengua. |
| 🟦 **Nuestra hipótesis** | Que anclar la palabra reduce el **coste de reorientación visual** entre palabras de longitudes distintas. Nótese que esta hipótesis es **más modesta** que "el ORP acelera la lectura": dice solo que el ojo no tiene que saltar para recentrarse. Es comprobable. |
| 🔬 **Cómo lo medimos** | ORP ON / ORP OFF como variable experimental de primera clase, con cinco estrategias de cálculo intercambiables (doc. 04 §3) y registro de cuál se usó en cada sesión. Además, medida objetiva del anclaje: test de captura de pantalla que verifica que el glifo ancla cae en el mismo píxel para palabras de 2 a 20 caracteres. |

### 2.6 Velocidad de procesamiento mental y retentiva

| | |
|---|---|
| 🟨 **Campayo propone** | Que la velocidad de procesamiento mental y la retentiva son entrenables por separado y sostienen la lectura rápida. Incluye ejercicios independientes del texto (detección de elementos distintos, recuerdo de series breves). |
| 🟩 **La investigación muestra** | Que existen tareas psicofísicas clásicas de detección y de amplitud de memoria, y que mejoran con práctica. |
| ⚠️ **El problema real** | La literatura sobre **transferencia** del entrenamiento cognitivo es notablemente decepcionante: lo habitual es mejorar en la tarea entrenada y no en tareas distintas (Simons et al., 2016). Es el mismo problema que el "brain training". |
| 🟦 **Nuestra hipótesis** | Que las mejoras en estos ejercicios correlacionan con mejoras en lectura real **para este usuario**. |
| 🔬 **Cómo lo medimos** | Los ejercicios de procesamiento se registran como serie temporal aparte y se correlacionan con la serie de velocidad sostenible en lectura. Si las dos curvas suben pero no correlacionan, el ejercicio está entrenándose a sí mismo. La app **lo dirá**, con esas palabras. |

### 2.7 Entrenamiento progresivo por niveles

| | |
|---|---|
| 🟨 **Campayo propone** | Progresión por niveles con tests y medición del progreso. |
| 🟩 **La investigación muestra** | Que la práctica deliberada con dificultad graduada y retroalimentación es un principio sólido de adquisición de habilidades, con independencia de que el método concreto de lectura rápida funcione o no. |
| ✅ **Veredicto** | Esta parte del método de Campayo es la más defendible, porque no depende de una teoría discutida de la percepción, sino de una estructura pedagógica. Se adopta sin reservas. |
| 🔬 **Cómo lo medimos** | El desbloqueo de niveles exige comprensión sostenida, no solo WPM (doc. 07 §6). |

### 2.8 Subvocalización

| | |
|---|---|
| 🟨 **Lo que dice la tradición de la lectura rápida** | Que la voz interior es el cuello de botella: se subvocaliza a unas 200–250 palabras por minuto, luego eliminarla desbloquearía velocidades muy superiores. Es el argumento más repetido del género y aparece, de una forma u otra, en casi todos los métodos. |
| 🟩 **La investigación muestra** | Que la codificación fonológica **no es un vicio del lector lento**: interviene en el reconocimiento de palabras y en el mantenimiento en memoria de trabajo mientras se integra la frase. Rayner et al. (2016), al revisar las promesas de la lectura rápida, sitúan el límite en el procesamiento del lenguaje, no en el aparato ocular ni en la voz interior. |
| ❌ **NO demostrado** | Que suprimir la subvocalización aumente la velocidad **manteniendo la comprensión**. Reducirla es posible; lo que no está establecido es que salga gratis. |
| 🟦 **Nuestra posición** | La app **no incluye ejercicios para eliminar la subvocalización**, y esta omisión es deliberada: sería la característica más esperada y la peor sostenida. Lo que sí hace RSVP, de manera indirecta, es imponer un ritmo que dificulta articular cada palabra. Si eso ayuda o estorba es justamente lo que mide el experimento B. |
| 🔬 **Cómo lo medimos** | Una sola pregunta al final de las sesiones RSVP: *«¿has ido "oyendo" el texto?»* (0–10). Correlacionarla con la comprensión de esa sesión no demuestra causalidad, pero responde a algo útil: en tus sesiones buenas, ¿la voz interior estaba o no estaba? |

### 2.9 Relación velocidad ↔ comprensión

| | |
|---|---|
| 🟩 **Hecho** | "Un aumento de la velocidad de lectura viene acompañado de una reducción de la comprensión del material leído" (Rayner et al., 2016). Los autores sugieren que los programas de lectura rápida pueden, como mucho, formar mejores *lectores en diagonal* para situaciones que piden una visión general rápida. |
| 🟩 **Y** | Brysbaert (2019) concluye que velocidades por encima de las 1.000 palabras por minuto son imposibles sin pérdida grave de comprensión. |
| ✅ **Veredicto** | Esta es la razón de existir del proyecto tal como está planteado. El objetivo no es negar el compromiso entre velocidad y comprensión, sino **encontrar dónde está la rodilla de esa curva para este usuario y este tipo de texto**, y comprobar si esa rodilla se desplaza con el entrenamiento. |
| 🔬 **Cómo lo medimos** | Ajuste de una curva psicométrica comprensión ≈ f(WPM) por tipo de texto, con la velocidad sostenible como punto de operación (doc. 04 §6). El gráfico central del dashboard **es** esa curva. |

### 2.10 Las cifras personales de Campayo

Ramón Campayo es una figura reconocida en competición de memoria y ha reivindicado marcas en memorización rápida. Sus cifras de **velocidad de lectura**, sin embargo, son autoinformes de su propio método y no constan verificadas de forma independiente en literatura revisada por pares.

**Regla en la app:** si alguna cifra suya aparece en un texto de ayuda, va acompañada literalmente de la etiqueta *"cifra autoinformada por el autor del método, no verificada de forma independiente"*. Y no aparece nunca como objetivo, ni como referencia de comparación, ni en ninguna pantalla de progreso.

### 2.11 Lo que la ingesta mide del texto (fase 2)

La ingesta añade tres cifras que no vienen de la literatura de la lectura, sino de mirar un PDF y adivinar. Van juntas aquí porque comparten el mismo estado y el mismo compromiso: son **🟦 hipótesis de esta app**, se recalibran con los datos de este usuario, y ninguna se presenta como una medida establecida.

| Cifra | Etiqueta | Qué es y qué la sostiene |
|---|---|---|
| **Pesos de la reconstrucción de párrafos** (doc. 05 §3.5) | 🟦 **HIPÓTESIS DE ESTA APP** | Sangría, salto vertical, cambio de fuente, puntuación de cierre y línea corta, con sus pesos y un umbral de 2. No hay literatura de la que salgan esos números: están ajustados sobre PDF generados a propósito, y lo que los corrige es un fallo visible en la pantalla de revisión, donde el usuario lo ve y lo arregla. La única señal con respaldo lingüístico claro es la penalización por minúscula inicial, que en español es fuerte |
| **Calidad de la extracción** (doc. 05 §7) | 🟦 **HIPÓTESIS DE ESTA APP** | Cinco síntomas de extracción rota, cada uno con su tolerancia, su saturación y su peso, combinados en una sola cifra de 0 a 1 con umbral 0,8. Calibrada con prosa generada y con la misma prosa rota a propósito: la prosa limpia puntúa 0,9 o más y la rota por debajo de 0,8. No está calibrada con extracciones reales, y la cifra depende del léxico con el que se mide, así que **no es comparable** entre versiones que cambien la lista. Hasta recalibrarla no debe usarse para excluir sesiones de un análisis |
| **Heurística de género** (doc. 05 §6) | 🟦 **HIPÓTESIS DE ESTA APP** | Cuatro reglas en cascada sobre densidades por mil palabras (registro jurídico, citas con año, raya de diálogo, INFLESZ). Es una conjetura sobre el registro de un texto, no una clasificación validada, y por eso el género siempre es corregible y se guarda quién lo puso. Lo que la pone a prueba es la app misma: cada texto guarda a la vez lo que propuso la heurística y lo que eligió el usuario (doc. 03 §2.1), y con suficientes correcciones se puede medir cuánto acierta |

Las tres separan el género y la dificultad de los resultados del entrenamiento: agrupar sesiones por un género adivinado y sacar conclusiones de la comparación sería construir sobre una conjetura sin decirlo. Mientras el género sea el propuesto, la ficha del texto lo dice.

### 2.12 Lo que el adaptativo supone (fase 5)

El controlador de doc. 04 §6 tiene forma de la literatura —la escalera de Kaernbach, una curva logística, un contraste de pendiente— y números que no vienen de ninguna parte más que de hacerlo funcionar sobre lectores simulados. Son **🟦 hipótesis de esta app**, cada una con lo que la sostiene y con lo que la cambiaría:

| Cifra | Etiqueta | Qué es y qué la sostiene |
|---|---|---|
| **Escalas del prior** (A 0,1; w50 250; s 100) y **suelo de ruido** 0,15 (doc. 04 §6.2) | 🟦 **HIPÓTESIS DE ESTA APP** | Cuánto tira el prior de la curva y cuánta incertidumbre mínima lleva el «±». Calibradas con lectores sintéticos de curva conocida: con escalas más estrechas el ajuste no seguía a un lector con el codo lejos del prior, y sin el suelo cinco puntos daban un «±2» inventado. Con el prior por defecto la asíntota casi no baja aunque los datos sean planos: «objetivo inalcanzable» solo aparece con un prior bajo. Los datos de este usuario pueden recalibrarlas. |
| **Prior con línea base**: w50 = WPM basal + 2·s (doc. 04 §6.2) | 🟦 **HIPÓTESIS DE ESTA APP** | Una lectura cómoda con comprensión alta se sitúa unas dos anchuras por debajo del codo. Es una lectura de la forma de la logística, no una medida. |
| **Tolerancia de la meseta**, 3 % en ocho sesiones, y **15 observaciones** antes de buscarla (doc. 04 §6.5) | 🟦 **HIPÓTESIS DE ESTA APP** | La serie de la velocidad sostenible es suave por construcción y el contraste de la *t* declaraba tendencia con un +0,1 % por sesión: sin la tolerancia no había mesetas. El 3 % es lo que en la simulación separa una deriva real de una serie que ya no se mueve. |
| **Racha de fatiga**: > 7 por sesión, tres para acortar, seis para descansar (doc. 04 §6.4, doc. 10 §137) | 🟦 **HIPÓTESIS DE ESTA APP** | El documento decía «media» en un sitio y «supera 7» en otro, y «si continúa» sin cifra. Se eligió la muestra de cada sesión, y el doble de tres. Benedetto et al. (2015) justifican que la fatiga sea variable de control, no estos números. |
| **Criterio de los niveles acumulado**, bajar por tres seguidas (doc. 07 §6) | 🟦 **HIPÓTESIS DE ESTA APP** | Con el adaptativo apuntando al 85 % y seis ítems, «≥ 85 %» ocurre en un 38 % de las sesiones: cuatro seguidas costarían unas 78 sesiones y tres, unas 28. El simulador da 5 · 5 · 6 · 7 · 5 · 6 · 6 · 7 sesiones de mediana por nivel, unas 47 hasta el 9; ese número no describe a ningún lector real. |
| **Lectores del simulador y lectura de sus criterios** (doc. 04 §6.5, `:tools:simulator`) | 🟦 **HIPÓTESIS DE ESTA APP** | Tres curvas (estrecha 0,92/450/30; ancha 0,92/500/90; techo bajo 0,85/300/40), línea base al 75 % de la sostenible, seis ítems binomiales por sesión, y la operacionalización de «converge», «oscila» y «sigue una deriva» (ventana 25–50, banda del 8 % mantenida cinco sesiones, escalón en la sesión 60, cuota del 90 % por lector). Cambiar cualquiera cambia el veredicto. La cota de Cramér–Rao del cruce (8,8 / 26,5 / 26,1 WPM con 240 ítems leídos en la sostenible) sí es matemática: dice que con seis ítems por sesión un lector de transición ancha no puede estimarse al 8 % leyendo solo en su velocidad sostenible. |

Ninguna de estas cifras se enseña como medida. Lo que la app enseña es la velocidad sostenible **con su ±** y el porqué de cada ajuste; lo que supone para calcularla está aquí.

### 2.13 Lo que los ejercicios y la sesión de varios pasos suponen (fase 6)

Los ejercicios de campo visual y de procesamiento tienen forma de la psicofísica —una escalera ponderada, un umbral al 80 %, una máscara que corta la memoria icónica— y **números que no salen de ninguna parte más que de hacerlos funcionar sobre observadores simulados**. Lo mismo la geometría, el calentamiento y los pocos números que la sesión de varios pasos tuvo que inventar. Son **🟦 hipótesis de esta app**, y ninguna se ha medido sobre este lector: lo que dan los tests es convergencia en simulación, no una medida (doc. 04 §8.1). La advertencia que la app **sí** enseña como evidencia junto a estos ejercicios es la contraria: la mejora en una tarea entrenada suele no transferirse a otras (Simons et al., 2016; §2.6).

| Cifra | Etiqueta | Qué es y qué la sostiene |
|---|---|---|
| **Los cortes de subida de nivel** (`advanceAt`): 70 ms, 100 ms, 6,5 cifras, 5,5 letras, 10,5 de la serie, 4 del grupo, 4° y 220 ms por salto (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Con qué umbral se sube de nivel, el mismo en todos los niveles de un ejercicio. Elegidos algo más difíciles que el umbral del adulto conjeturado de los tests —un cuarto más rápido en las exposiciones y el ritmo, un elemento o un grado más en las cantidades—: ese adulto los alcanza en menos del 2 % de las pasadas y un observador dos casillas mejor, en más del 75 %. **No** son el extremo de la rejilla, que nadie alcanza al 80 % y con el que en simulación no subía nadie. Lo que los corregiría son los umbrales de verdad de este lector. |
| **Las escaleras por defecto**: partida, límites y paso de cada ejercicio (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | El punto de partida, del lado fácil de lo que se espera de un adulto pero no lejos: empezar el elemento distinto en 250 ms en vez de 150 subía un tercio la desviación típica del umbral en 400 pasadas simuladas, porque las reversiones contadas caían aún en la bajada. Los límites, holgados; el paso inicial, de una casilla o poco más. |
| **El paso se multiplica por ½ cada dos reversiones, hasta un cuarto de casilla** (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Se aparta del ×0,7 de §6.1 a propósito: con 0,7 y un paso inicial de 25 ms, el cuarto de casilla no llegaba hasta la reversión 12 a 60 Hz y la 16 a 144 —la última de la pasada—, así que casi todas las reversiones promediadas caerían con el paso grande. Con ×½ llega en la 6 o la 8. |
| **La parada de una pasada**: 70 ensayos que mueven la escalera (50 en el campo visual, 60 en las columnas), 16 reversiones o 20 marcados (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Medido con 400 pasadas simuladas por ejercicio: pasar de 12 a 16 reversiones baja la desviación típica del umbral entre un 6 y un 16 % a cambio de unos 12 ensayos, y de 16 a 18 menos de un 5 % por otros 6. Con 16 se termina hacia el ensayo 50. Los 20 marcados son un tope de cortesía: un display que no presenta lo pedido no debe repetir ensayos sin fin. |
| **La censura del umbral**: prueba binomial unilateral al 5 % con al menos 5 ensayos en la casilla del extremo (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Con la tasa puntual, entre un 17 y un 29 % de las pasadas simuladas con el umbral a una casilla de un extremo se declaraban censuradas; con la prueba, menos de un 1 %. El precio, también medido: quien está dos casillas más allá del tope solo queda censurado en un tercio de las pasadas. El 5 % y el mínimo de 5 son convenciones, no una medida. |
| **«Por debajo del 70 % de forma sostenida» son dos pasadas seguidas** (doc. 04 §8.1, doc. 07 §4) | 🟦 **HIPÓTESIS DE ESTA APP** | Una pasada puede ser un mal día; tres alargarían la espera sin necesidad. No hay dato que elija el dos: es la lectura más corta de «sostenida» que no se dispara con una pasada suelta. Su único efecto es informar, así que equivocarse no bloquea nada. |
| **El 0,69 del campo visual**, y la premisa de que la izquierda se acierta cerca del azar (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Es el número con el que se decidió que la regla de parada lea la tasa de la escalera y no el acierto de la pasada (doc. 09 G217). Sale de una simulación: con tres de cada cuatro ensayos a la derecha al 80 % y el cuarto a la izquierda cerca del azar, la media ronda 0,69, por debajo del corte del 70 %. Tiene su guarda en `LevelProgressionTest` —60 pasadas del nivel 1 dejan el acierto de pasada entre 0,63 y 0,73 y la tasa de la escalera entre 0,78 y 0,88—, pero **la premisa no está medida en este lector**: medir de verdad los dos lados puede mover la cifra, y es lo que haría falta para revisar el corte. |
| **La geometría del campo visual**: punto de fijación al 35 % del ancho, tres de cada cuatro ensayos a la derecha (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | La asimetría sí tiene respaldo (§1: ≈ 3–4 caracteres a la izquierda, ≈ 14–15 a la derecha, y doc. 10 §117b). Las **proporciones** no: el 35 % es lo que deja recorrido a la derecha sin pegar el punto al borde, y el 3 a 1 es una elección entre medir la derecha deprisa y tener algo con lo que comparar. En vertical el techo lo pone el móvil: unos 5,5° a la derecha y 2,3° a la izquierda en 65 mm a 35 cm. |
| **Los niveles de cada ejercicio, y las zonas A–G del campo visual** (doc. 04 §8.1, doc. 07 §4) | 🟦 **HIPÓTESIS DE ESTA APP** | Las siete zonas A–G las nombra doc. 07 §4; lo que cada una fija —cuántas palabras, cuánto duran, cuánto miden— es de la app, y con ellas los cuatro niveles de los otros siete ejercicios. Una lectura declarada: **E tiene un solo punto de fijación** y no las «varias fijaciones» del dibujo, porque el umbral es una excentricidad medida **desde un punto** y con varios no mediría lo mismo que A–D. |
| **Las tolerancias del periodo de fotograma**: 1,25 ms por exposición y un 2 % en la mediana, con 20 intervalos (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Razonadas, no medidas en pantalla: 1,25 ms está por encima del peor ruido de vsync que suponen los tests (±1 ms) y por debajo de medio fotograma a cualquier refresco de móvil; el 2 % separa un display que miente de uno que solo redondea, porque los modos entre los que salta un móvil distan un 4 % como poco (48 y 50 Hz) y un 59,94 Hz declarado a 60 se separa un 0,1 %. Los 20 intervalos son el mínimo para que una mediana signifique algo. Lo mismo vale para el `FrameIntervals` de la lectura, que guarda hasta 7.200 🟦. |
| **Los números del calentamiento**: 50 % seguimiento, 30 % foco cada 6 s, 20 % parpadeo (1 s de cada 4) y una figura de Lissajous de 8 × 6 s (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | La duración total sí está decidida (doc. 10 §120 b+d: 2 min y 1 min); el reparto y la figura son de la app. El punto va a unos 10 °/s como mucho, por debajo de lo que el seguimiento suave sigue sin sacadas, que es lo único con respaldo. Y el calentamiento **no mide nada**, así que no hay dato del lector que estos números puedan estropear: la pantalla lo presenta como higiene visual y no promete que mejore el rendimiento (doc. 10 §121d). |
| **El alfabeto y los sorteos de los estímulos** (doc. 04 §8.1) | 🟦 **HIPÓTESIS DE ESTA APP** | Qué letras se confunden en una exposición breve (I, L, O, Q, Ñ, W, Y fuera), que una vocal cambiada por otra vocal sigue pareciendo una palabra, que dos cifras iguales seguidas se leen como una, y que con todas las casillas de las columnas a la vista la pregunta se responde de un vistazo. Cada una es una conjetura sobre qué delataría la respuesta por algo que no es lo que se mide. También la lista de palabras: las 5.000 primeras formas de P7 de 3 a 8 letras, sin k ni w, que deja pasar nombres propios frecuentes de una lista de subtítulos. |
| **El hueco entre las dos columnas**: un cuadratín de la letra de la página, 18 dp (doc. 07 §2.4) | 🟦 **HIPÓTESIS DE ESTA APP** | Nada especifica el hueco. Un cuadratín es la convención tipográfica más corriente y deja unos 18 caracteres por renglón en un móvil de 411 dp, que es lo que hace que la variante sea otra condición de lectura y no el modo 1 con márgenes. |
| **La letra de los estímulos**: 20 sp fijos, sin seguir la escala del sistema (doc. 07 §4) | 🟦 **HIPÓTESIS DE ESTA APP** | El tamaño cambia lo que se percibe en una exposición breve y entra en la geometría congelada, así que tiene que ser el mismo en todas las pasadas o los umbrales no se comparan. Qué tamaño concreto es una elección. |
| **La línea base del perfil es la media de las dos lecturas** (doc. 07 §6.2, doc. 03 §2.8) | 🟦 **HIPÓTESIS DE ESTA APP** | **Ningún documento fijaba la agregación.** Se eligió la media de los WPM reales y la media de las comprensiones brutas, porque el prior de la curva (§2.12, doc. 04 §6.2) parte de un solo número y los dos textos —uno de cada género— tienen que pesar igual para que la primera ronda y la segunda sean comparables. Una mediana no tiene sentido con dos valores; ponderar por palabras daría más peso al texto más largo, que es una propiedad del corpus y no del lector. |
| **El tope de una pasada de ejercicio dentro de una sesión** son los minutos del paso, y 3 si el paso no los tiene (doc. 07 §4) | 🟦 **HIPÓTESIS DE ESTA APP** | Los minutos del plan sí están decididos (doc. 07 §7.1–7.2); lo conjetural es el respaldo de un paso migrado, que se queda con 3 —los del campo visual de la completa, el paso de ejercicio más largo que el plan programa— porque con 1 minuto una pasada mediría muchos menos ensayos de los previstos. Ningún plan ni ninguna migración crea hoy un paso así, así que el caso no se puede medir. |
| **El recorte de la evidencia de la corrección**: 220 caracteres (doc. 07 §7) | 🟦 **HIPÓTESIS DE ESTA APP** | Calibrado contra las longitudes de los tramos del corpus, que rondan los 75–160 caracteres: deja pasar entera cualquier frase corriente y corta solo los tramos de varias frases. **No está medido en pantalla**, y si en un móvil sigue tapando la tarjeta de la pregunta es el único número que hay que mover. Se corta por la cola, así que en los tipos que citan varias frases la respuesta puede quedar fuera del recorte. |

Ninguna de estas cifras se enseña como medida. Lo que la app enseña de un ejercicio es **su umbral con su unidad**, la serie de umbrales del mismo nivel y, cuando el umbral toca un extremo de la rejilla, que es un límite y no una medida; lo que supone para calcularlo está aquí.

### 2.14 Lo que la retención diferida supone (fase 7)

La fase 7 tiene **muy pocos números propios**, y eso no es casualidad: los plazos de las cuatro ventanas los fija doc. 06 §7, y lo demás que parece una cifra —las tres omisiones que apagan las sondas, la hora del aviso, el día de calendario de la copia diaria— son **decisiones** de doc. 10 (§93c, §94b, §96d, §23b) y viven allí, no aquí. Esta tabla es para lo que la fase tuvo que elegir sin que ningún documento lo dijera. Por ahora es **una sola cifra**:

| Cifra | Etiqueta | Qué es y qué la sostiene |
|---|---|---|
| **La ventana de gracia: el 25 % del plazo nominal** (`RetentionWindows.GRACE_DIVISOR`, doc. 06 §7) | 🟦 **HIPÓTESIS DE ESTA APP** | Hasta cuánto se puede tardar **de más** sobre la cita sin que la respuesta deje de contar como esa ventana: 6 h en la de 24 h (un retraso efectivo de hasta 30 h) y 1 día y 18 h en la de 7 días (hasta 8,75 días). Doc. 10 §95b decide que una sonda fuera de plazo **se acepta y se agrupa aparte**, nunca se descarta, y deja el umbral abierto con estas palabras: «no lo da ningún documento». Se elige proporcional para que un solo criterio valga para las dos ventanas en vez de dos números sueltos que habría que volver a elegir con cada ventana nueva; el empate cuenta como dentro, porque hay que elegir un lado. **Qué la haría falsa:** que el olvido a las 30 h se parezca al de las 24 h tanto como el de las 40, o que ya a las 29 h no se parezca. Nada de eso está medido en este lector. Lo que la corregiría son los retrasos reales de este lector, y **moverla no pierde ningún dato**: el retraso efectivo sale de la fila y no del nominal (`RetentionWindows.effectiveDelay`), así que cambiar el umbral reagrupa los puntos de la curva y no los reescribe. |

Esta cifra **no se enseña como medida y no afirma nada sobre el olvido**: solo elige dónde una respuesta deja de llamarse «24 h». Lo que la app enseña de una sonda es su ventana pegada al dentro/fuera (`RetentionGroup`) y su retraso efectivo, que es el dato; una sonda sin responder no es un cero y se cuenta aparte (doc. 06 §7). Lo que falte de la fase —la copia diaria y el recordatorio— añadirá aquí sus conjeturas si las tiene.

### 2.15 Lo que los experimentos suponen (fase 8)

La fase 8 es la que **mide**, no la que supone: sus condiciones salen de doc. 08 §3, sus predicciones de esta revisión y sus números de decisión de doc. 10 (§129a, §130b, §131b, §132b, §134c, §176d). Lo que queda para esta tabla es lo poco que hubo que elegir sin que ningún documento lo dijera. De la **capa A** —los datos— es una sola cifra, la primera fila; la segunda lleva aquí lo que doc. 08 §4.2 tenía escrito desde el principio sin nada que lo sostuviera; y las tres últimas son de la **capa B** —el motor y los casos de uso—, donde la primera es la que más pesa de toda la fase: **la definición de la dispersión con la que se lee cualquier diferencia entre condiciones**.

| Cifra | Etiqueta | Qué es y qué la sostiene |
|---|---|---|
| **Los 20,0 WPM efectivos de la predicción sugerida de B y C** (`ExperimentCatalog`, doc. 08 §2 y §3) | 🟦 **HIPÓTESIS DE ESTA APP** | La diferencia mínima que la predicción sugerida de esos dos experimentos pone como «esto ya sería una diferencia»: por debajo de ella, la predicción de que **no hay diferencia** se cumple. La cifra es **del orden del ejemplo de doc. 08 §2** —«diferencia ≥ 20 WPM efectivos»— y **no es una cifra medida**: nada la calibra, y quien preregistra la puede cambiar antes de empezar, que es donde tiene que decidirse. Lo que la volvería un número con sentido es la **dispersión propia de este lector entre sesiones**, que es contra lo que el informe compara la diferencia (§3.2) y que hoy no está medida; una predicción de 20 sobre una dispersión de ±34 no distingue nada, y es justo lo que el informe dirá cuando sea el caso. La sugerencia **no entra sola** en ninguna fila: lo que se guarda es lo que el usuario dejó escrito en el preregistro (doc. 03 §2.9). |
| **Las tolerancias de equiparación: ±0,05 de dificultad y ±10 % de longitud** (doc. 08 §4.2) | 🟦 **HIPÓTESIS DE ESTA APP** | Con qué margen dos textos se consideran equiparados para comparar una prueba de transferencia con la anterior. Aparecen **una sola vez** en los documentos, sin referencia y sin derivación: no salen de ninguna medida sobre este lector, ni de la dispersión de las dificultades del corpus, ni de ninguna cita. Son un criterio razonable y nada más. Lo que las corregiría es saber cuánto mueve la velocidad efectiva de este lector un 0,05 de dificultad, que es exactamente lo que estas pruebas existen para medir. **Moverlas no pierde ningún dato:** `difficultyDelta` y `lengthRatio` se guardan en cada fila (doc. 03 §2.9, doc. 09 G343), así que otro umbral **reclasifica** `matched` y no reescribe ninguna medida. |
| **La dispersión propia entre sesiones es la desviación típica agrupada dentro de cada brazo** (*pooled within-arm SD*; doc. 08 §3.2, doc. 09 G350) | 🟦 **HIPÓTESIS DE ESTA APP** | Contra qué se lee una diferencia entre condiciones. Doc. 08 §3.2 escribía «dispersión entre sesiones: ±34» y **ningún documento decía de qué serie sale**, que es un hueco grande: de esa cifra depende que el informe diga «estos datos no distinguen las dos condiciones». Se elige la variación **dentro** de cada condición, agrupando los dos brazos, porque es la variación del lector leyendo lo mismo de la misma manera; la desviación de las 24 sesiones juntas **incluiría el efecto que se busca** y taparía justo lo que se mide. **Qué la haría falsa:** que la variación de este lector dentro de una condición **dependa de la condición** —dos brazos con dispersiones muy distintas—, y entonces agruparlas describiría mal las dos. Eso se ve en cuanto haya un experimento completo, y mirarlo no cuesta nada: los valores de cada brazo se guardan enteros, así que **cambiar la definición recalcula y no reescribe** ninguna medida. Lo que no es conjetura es el resto: que con menos de dos valores en un brazo no haya dispersión, y que el veredicto de la predicción y el «no distinguen» sean dos cosas independientes, son consecuencias de la definición y no elecciones. |
| **«El texto más cercano» es el de peor desvío relativo más pequeño** (doc. 08 §4.2, doc. 09 G367) | 🟦 **HIPÓTESIS DE ESTA APP** | Cuál se elige cuando ningún texto disponible cumple las tolerancias de equiparación y hay que usar el más parecido. La distancia se mide en unidades de tolerancia y es **la peor de las dos** —dificultad y longitud—, no la suma: así «cumple» es exactamente `distancia ≤ 1` y el mínimo nunca deja fuera un texto que cumplía. Que la **peor** sea la buena forma de resumir dos desvíos es la conjetura: no hay ninguna medida de cuánto pesa cada uno sobre la velocidad efectiva de este lector, que es justo lo que estas pruebas existen para averiguar. **Moverla no pierde ningún dato**, por lo mismo que las tolerancias: las dos cifras se guardan en la fila. |
| **El tope de 750 WPM de un brazo con grupos** (doc. 08 §3.1, doc. 09 G356) | 🟦 **HEREDA UNA CONJETURA** | Por encima de él el preregistro no deja empezar un experimento con grupos, y **la aritmética que lo calcula no es una conjetura**: es exacta (`targetWpm ≤ 60 000 / fixedCostMillis`, con el caso peor de todos los grupos de una palabra). Lo que es conjetura es **el número del que sale**: los 80 ms de coste fijo de aparición de un grupo (doc. 10 §49b, 🟦 desde la fase 4, doc. 09 §11), que nunca se han estimado de una lectura real. Con otro coste fijo el tope se mueve solo, así que **no hay un 750 escrito en ninguna parte**; lo que hay que recordar es que el tope hereda esa conjetura, y que el motivo de comprobarlo antes —que los dos brazos de D duren lo mismo— no depende del valor exacto. |

Ninguna de las cinco se enseña como medida, y hoy no se enseñan en absoluto: la pantalla de experimentos es la capa D de la fase y no existe todavía (doc. 08 §8). Lo que está decidido que enseñe de un experimento son sus números por condición, la diferencia, la dispersión propia entre sesiones y el veredicto de la predicción **que el usuario escribió**, sin declarar ganador (doc. 08 §3.2, doc. 10 §132b); y de una prueba de transferencia, su velocidad efectiva con la nota de doc. 08 §4.3 y, cuando el texto no cumplió las tolerancias, que la comparación es más débil. Lo que falte de la fase —armar el informe, escribir las sesiones de las pruebas y la pantalla— añadirá aquí sus conjeturas si las tiene. Una más de la capa B que no ocupa fila porque no es una cifra que se compare con nada: los **minutos orientativos de una prueba de transferencia** (5 de lectura y 3 de preguntas) son los de una lectura de la línea base, porque doc. 08 §4 no le pone duración a ninguna; como en el resto de los planes, cada lectura lee su texto entero y esos minutos solo se enseñan antes de empezar.

---

## 3. Lo que esta revisión implica para el producto

Si se toman en serio Rayner et al. (2016), Schotter et al. (2014) y Benedetto et al. (2015), la conclusión incómoda es esta: **es bastante probable que RSVP no haga leer más rápido a este usuario con la misma comprensión.**

Hay dos formas de reaccionar. Una es ignorarlo y construir otra app de WPM grandes. La otra —la que adopta este proyecto— es aceptar que la respuesta puede ser negativa y construir el instrumento que sea capaz de detectarlo. Eso cambia tres cosas concretas del diseño:

1. **La lectura convencional guiada no es "el modo aburrido": es la condición de control y es tan de primera clase como RSVP.** Recibe la misma calidad de implementación y aparece en igualdad en el dashboard.
2. **Las regresiones se conservan y se miden en todos los modos.** Es directamente lo que Schotter et al. (2014) señalan como coste de eliminarlas.
3. **El objetivo declarado del entrenamiento no es "subir WPM" sino "desplazar la curva".** Una sesión en la que el usuario lee a 400 WPM con 90 % vale más que una a 700 WPM con 55 %, y la interfaz lo refleja sin ambigüedad.

También hay un espacio legítimo que la propia literatura deja abierto: Rayner et al. (2016) admiten que estos programas pueden entrenar **lectura en diagonal** eficaz. Eso es una habilidad útil y real. La app la trata como un modo declarado (*modo exploración*), con su propio criterio de éxito —localizar información, no comprender a fondo— en lugar de venderla como lectura completa.

---

## 4. Referencias

1. Brysbaert, M. (2019). How many words do we read per minute? A review and meta-analysis of reading rate. *Journal of Memory and Language*, 109, 104047.
2. Benedetto, S., Carbone, A., Pedrotti, M., Le Fevre, K., Bey, L. A. Y., y Baccino, T. (2015). Rapid serial visual presentation in reading: The case of Spritz. *Computers in Human Behavior*, 45, 352–358.
3. Brysbaert, M., y Nazir, T. (2005). Visual constraints in written word recognition: Evidence from the optimal viewing-position effect. *Journal of Research in Reading*, 28(3), 216–228.
4. Cuetos, F., González-Nosti, M., Barbón, A., y Brysbaert, M. (2011). SUBTLEX-ESP: Spanish word frequencies based on film subtitles. *Psicológica*, 32(2), 133–143.
5. McConkie, G. W., y Rayner, K. (1975). The span of the effective stimulus during a fixation in reading. *Perception & Psychophysics*, 17(6), 578–586.
6. O'Regan, J. K., Lévy-Schoen, A., Pynte, J., y Brugaillère, B. (1984). Convenient fixation location within isolated words of different length and structure. *Journal of Experimental Psychology: Human Perception and Performance*, 10(2), 250–257.
7. Rayner, K. (1998). Eye movements in reading and information processing: 20 years of research. *Psychological Bulletin*, 124(3), 372–422.
8. Rayner, K., Slattery, T. J., y Bélanger, N. N. (2010). Eye movements, the perceptual span, and reading speed. *Psychonomic Bulletin & Review*, 17(6), 834–839.
9. Rayner, K., Schotter, E. R., Masson, M. E. J., Potter, M. C., y Treiman, R. (2016). So much to read, so little time: How do we read, and can speed reading help? *Psychological Science in the Public Interest*, 17(1), 4–34.
10. Schotter, E. R., Angele, B., y Rayner, K. (2012). Parafoveal processing in reading. *Attention, Perception, & Psychophysics*, 74(1), 5–35.
11. Schotter, E. R., Tran, R., y Rayner, K. (2014). Don't believe what you read (only once): Comprehension is supported by regressions during reading. *Psychological Science*, 25(6), 1218–1226.
12. Vitu, F., McConkie, G. W., Kerr, P., y O'Regan, J. K. (2001). Fixation location effects on fixation durations during reading: An inverted optimal viewing position effect. *Vision Research*, 41(25–26), 3513–3533.
13. Vitu, F., O'Regan, J. K., y Mittau, M. (1990). Optimal landing position in reading isolated words and continuous text. *Perception & Psychophysics*, 47(6), 583–600.
14. Kaernbach, C. (1991). Simple adaptive testing with the weighted up-down method. *Perception & Psychophysics*, 49(3), 227–229.
15. Barrio-Cantalejo, I. M., Simón-Lorda, P., Melguizo, M., Escalona, I., Marijuán, M. I., y Hernando, P. (2008). Validación de la Escala INFLESZ para evaluar la legibilidad de los textos dirigidos a pacientes. *Anales del Sistema Sanitario de Navarra*, 31(2), 135–152.
16. Campayo, R. *Desarrolla una mente prodigiosa* y *Curso definitivo de lectura rápida*. Edaf. — Fuente de las propuestas etiquetadas 🟨 en este documento. Material divulgativo, no revisado por pares.
17. Simons, D. J., Boot, W. R., Charness, N., Gathercole, S. E., Chabris, C. F., Hambrick, D. Z., y Stine-Morrow, E. A. L. (2016). Do "brain-training" programs work? *Psychological Science in the Public Interest*, 17(3), 103–186. — La referencia de la advertencia de §2.6 que los ejercicios de procesamiento enseñan como 🟩 (fase 6).

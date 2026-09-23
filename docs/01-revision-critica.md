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
| 🔬 **Cómo lo medimos** | Experimento D del doc. 08: bloques de lectura por grupos frente a lectura convencional sobre textos equiparados, con comprensión medida con ítems del corpus curado. Y sobre todo: **test de transferencia** — si mejora solo dentro del modo grupos, no hemos entrenado lectura, hemos entrenado el modo grupos. |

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

# Segunda validación de los borradores (revisión 2)

> Informe de un revisor independiente sobre los ítems **rehechos** el 20-09-2026 por la tarde, los
> que están ahora en esta carpeta. El primero, `validacion.md`, describe la revisión 1 y ya no
> corresponde a estos ficheros. **Aquí tampoco se ha tocado ningún ítem al revisarlo**: lo que se
> arregló después está separado más abajo, con su motivo.

## Lo que dice el validador

Cero errores en los dos ficheros. Los únicos avisos son los dos que tienen que estar: «sin
`reviewedBy`: es un borrador». La revisión 1 dejaba 5 errores y 18 avisos en `div-001` y 6 y 11 en
`nar-001`; de eso ya no queda nada. Las longitudes de las 112 opciones cumplen, las evidencias no
tienen ningún par de frases consecutivas, los dos `MAIN_IDEA` van sin tramo y las cuatro trampas no
citan el texto y afirman cosas que de verdad no están en él, que era el defecto que se llevó por
delante dos ítems del piloto.

**Eso es la forma.** Lo que sigue es lo otro.

## El titular, y lo que no significa

El revisor respondió los catorce ítems de cada texto **sin abrir el texto, y acertó los veintiocho**.

Antes de sacar conclusiones, lo que `docs/06` §2.3 dice de esto, que está escrito precisamente para
un momento así: la pregunta del filtro 1 no es una propiedad del ítem, es una propiedad **de este
lector**, N = 1. Una máquina tiene otro conocimiento previo y otro perfil de fallo, y **lo que ella
acierte a ciegas no predice lo que aciertas tú, en ninguna de las dos direcciones**. Que un modelo
sepa que bombear un acuífero hunde el terreno no dice si tú lo sabes; y al revés, que falle algo no
garantiza que tú lo falles.

Por eso el veintiocho de veintiocho **no es un veredicto sobre estos ítems**. Lo que sí es, y por eso
se guarda, es un mapa de **por dónde se puede acertar sin leer**, y ahí el informe distingue cosas
muy distintas:

| Por dónde acertó | Ítems | ¿Es defecto del ítem? |
|---|---|---|
| Conocimiento previo del tema | 8 de `div-001`, 3 de `nar-001` | **Solo lo puedes decir tú.** Es el filtro 1 |
| Forma de las opciones: registro, longitud, categoría, atributos mayoritarios | 6 | **Sí**, y para cualquier lector. Arreglado |
| Lógica del enunciado o del tipo de pregunta | 4 | **Sí.** Arreglado en parte |
| Fuga desde otro ítem del mismo cuadernillo | 5 | **Sí**, y es lo más grave que encontró |
| Azar | 1 | — |

## Lo que se arregló después de este informe

Doce ítems, y ninguno por gusto: los doce tenían un defecto que delata la respuesta a **cualquier**
lector, no solo a una máquina con mucha hidrogeología encima.

| Ítem | Qué le pasaba |
|---|---|
| `div-001-A-1` | Tres de los cuatro tríos de materiales se descartaban con geología elemental. Ahora los cuatro son mezclas de sedimento verosímiles y hay que recordar cuál dice el texto |
| `div-001-A-2`, `B-2` | Tres opciones eran detalles estrechos y solo una una tesis. En un `MAIN_IDEA`, eso se elige sin leer. Ahora las cuatro son tesis de la misma amplitud |
| `div-001-A-7`, `nar-001-A-7`, `nar-001-B-7` | La trampa se reconocía por la forma de su correcta: la única opción que niega entre tres afirmaciones, o la única sin «Se llamaba». Ahora las cuatro opciones son cláusulas paralelas y el enunciado presupone un asunto que el texto no toca, que es el formato que ya tenía `div-001-B-7` |
| `div-001-B-4` | Tres distractores eran pérdidas de otra cosa —grietas, canales, balsas— y la correcta se reconocía por categoría |
| `div-001-B-5` | Preguntaba por la magnitud, que se acierta sabiendo que un satélite mide fino. Ahora pregunta qué compara el método, que solo lo dice el texto |
| `div-001-B-6` | Dos de los cuatro distractores no eran maneras posibles de trabajar, así que el ítem era binario |
| `nar-001-A-6` | «bicicleta» salía en dos opciones y «doce» en tres: la correcta era la suma de las dos mayorías y se acertaba contando. Ahora el cruce es 2 × 2 |
| `nar-001-B-3` | Un distractor nombraba las pasas en remojo, que es la respuesta de `A-5`. **Un distractor también filtra**, y el validador solo compara respuestas correctas |
| `nar-001-B-5` | Los tres distractores connotaban quietud frente a un corazón acelerado: la correcta era la única viva |
| `nar-001-B-4` | **El peor de todos: un distractor era cierto.** «Porque fuera de la jaula se quedaba quieto del todo» lo dice el relato («Suelto está quieto»), así que el ítem tenía dos respuestas correctas y se decidía por cuál sonaba más a la frase citada |

## Lo que queda abierto, y es tuyo

**1. El filtro 1, que es el que cuenta.** Los dos textos tratan cosas que un adulto con estudios
conoce a grandes rasgos —cómo se hunde un terreno bombeado, cómo se cura un pájaro—, y los ítems
preguntan sobre todo por el mecanismo. Cuando lo hagas con la hoja de tapado
(`-Popts="--hoja-tapado --semilla N"`), lo que hay que apuntar no es cuántos aciertas, sino **por
qué**: si es porque ya lo sabías, el ítem mide conocimiento previo y se descarta, lo bien escrito que
esté da igual.

**2. Los dos `CAUSAL` de cada texto son, según el informe, `LITERAL` con «¿por qué?» delante.** El
texto enuncia la causa con su «porque» y responder es reconocer la frase, no encadenar nada. La
propuesta del revisor es buena y no la he aplicado porque cambia el diseño del ítem, no su forma:
llevar al menos uno de los dos a un punto donde la causa **no esté enunciada** —en `nar-001`, por qué
al final la lata se queda vacía; en `div-001`, por qué desaparece la capacidad de guardar agua—.

**3. `nar-001-B-3` y `div-001-B-3` son `INFERENCE` que no infieren**: el texto enuncia la conclusión
y el único paso es aplicarla a un caso. Mismo tipo de arreglo, mismo motivo para no hacerlo aquí.

**4. Los dos revisores se contradicen en un ítem.** El primero pidió añadir a `nar-001-A-4` el
distractor «Porque no recibía a nadie desde que se quedó viuda», porque el relato siembra esa causa
alternativa justo para que el `CAUSAL` distinga la razón del texto de la de sentido común. El segundo
dice que ese distractor es cierto en general y solo lo salva el anclaje temporal del enunciado
(«aquellas semanas»). **Se ha conservado**, con el criterio del primero, pero es una de las cosas que
conviene que mires tú.

**5. La trampa sigue siendo reconocible, y eso es una pregunta de diseño, no un defecto de estos
ítems.** `docs/06` §3.1 define la trampa como una pregunta cuya respuesta correcta es que eso no
aparecía en el texto. Si el formato se repite en los doce textos, un lector avisado aprende a
reconocerlo y la trampa deja de medir lo que dice medir —si estás adivinando—. El formato nuevo
(enunciado que presupone un asunto ausente, cuatro cláusulas paralelas) lo disimula bastante, pero no
lo resuelve. Si al escribir los doce textos ves que la reconoces siempre, hay que volver a §3.1.

**6. `nar-001-B-6` se resuelve a medias con el título.** «El pan de la calle del Pozo» y la frase 4
dejan esa calle en último lugar sin necesidad de recordar el orden de la ruta. Es el único `RETENTION`
que de verdad exige memoria, así que no conviene perderlo: o cambia el título, o cambia el ítem.

**7. Concentración de evidencias.** La regla mecánica pasa —ningún par de frases consecutivas—, pero
en `nar-001` tres ítems salen del mismo parlamento de Remedios, seis líneas del texto, y en `div-001`
la variante B no toca los párrafos 1, 2 ni 4. El reparto por frases no basta: hay que mirar también
el reparto por párrafos.

## Lo que esto enseña para los diez textos que faltan

Es lo más valioso que deja esta pasada, y vale la pena tenerlo delante al escribir el resto:

1. **Un texto cuyo contenido el lector ya conoce solo se puede preguntar por sus decisiones**: las
   cifras que da, los casos que descarta, la condición que pone, el orden en que lo cuenta. Preguntar
   por el mecanismo general es preguntar por lo que el lector ya traía.
2. **Los distractores buenos son verdad en el mundo y falsos en este texto**, no al revés. Un
   distractor absurdo se descarta sin leer; un distractor que el texto afirma en otro sitio convierte
   el ítem en una trampa para el lector atento.
3. **Los siete ítems de un conjunto se filtran entre sí.** Un enunciado que nombra al mirlo herido
   regala el `CAUSAL`; un distractor que nombra las pasas regala el `DETAIL`. Hay que leer los catorce
   juntos al final, y el validador no puede hacerlo: solo compara respuestas correctas.
4. **El tipo declarado se gana, no se declara.** Un `CAUSAL` cuya causa el texto enuncia con su
   «porque» es un `LITERAL`; una `INFERENCE` cuya conclusión el texto afirma es un `LITERAL`. Al
   elegir la evidencia hay que preguntarse qué paso tiene que dar el lector.
5. **Las cuatro opciones se escriben juntas y se cuentan.** El margen de tres caracteres, el reparto
   2 × 2 de los atributos, el mismo registro y la misma categoría gramatical en las cuatro. Esta parte
   sí la vigila la herramienta, y desde esta pasada la cumplen los veintiocho ítems.

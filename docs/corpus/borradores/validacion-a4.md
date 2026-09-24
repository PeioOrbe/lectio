# El corpus del MVP: qué hay, qué está comprobado y qué te toca a ti

> Cierre de la tarea A4 de la fase 3, 20-09-2026. Doce textos escritos, 168 ítems, y la cuenta
> honesta de qué se ha podido comprobar a máquina y qué no.

## Lo que hay

| Género | Textos | De qué van |
|---|---|---|
| Divulgación | `div-001` … `div-005` | El terreno que baja · Afinar una campana · Por qué el puente se hiela primero · Cuando los anillos mienten · La vía sin juntas |
| Narrativa sencilla | `nar-001` … `nar-005` | El pan de la calle del Pozo · Un martes de octubre · El olivo del ribazo · Cortarle el pelo al abuelo · La portera y el buzón |
| Ensayo | `ens-001` | Por qué se conservan las ruinas |
| Noticia | `not-001` | La reapertura del puente |

Doce textos × 2 variantes × (6 ítems que puntúan + 1 trampa) = **168 ítems escritos, 144 que
puntúan**, que es el MVP de `docs/06` §2.4. El jurídico se queda fuera a propósito: es el género
reservado a la prueba de transferencia 3, y entrenar con él la estropearía (`docs/06` §2.5).

**Cuatro textos están reservados para la línea base** (`reservedFor: BASELINE`), porque una medida
comparable gasta los dos conjuntos del mismo texto y la línea base doble pide dos textos de géneros
distintos por ronda (`docs/10` §84b y §85b):

| Ronda | Textos (la intención de A4) |
|---|---|
| Primera | `div-004` y `nar-004` |
| Segunda | `div-002` y `nar-005` |

Se eligieron entre los que mejor resistieron la lectura a ciegas. **No entrenes con ellos**: la
línea base solo se puede medir una vez.

> **El reparto por rondas de esa tabla no lo lleva el corpus** (nota de la fase 6, 24-09-2026). Los cuatro
> ficheros dicen lo mismo, `reservedFor: BASELINE`, y ningún campo dice a qué ronda va cada uno. La app
> —`PlanBaselineSession`, `docs/fase-6-diseno.md` §3.3— se lleva los que quedan **sin leer**, dos de
> géneros distintos y en orden estable por género e identificador, así que con este corpus la **primera
> ronda lee `div-002` y `nar-004`** y a la segunda le quedan `div-004` y `nar-005`. Las dos parejas valen
> igual: los cuatro se eligieron con el mismo criterio y cada ronda se lleva un texto de cada género, que
> es lo que §84b y §85b piden. Si alguna vez importa **qué** par mide primero, el dato tiene que estar en
> el corpus (un `baselineRound`, o `BASELINE_R1`/`BASELINE_R2` en `reservedFor`) y no en una tabla de
> prosa: está sin decidir. La línea del **Estado** de `CLAUDE.md` repite el reparto de esta tabla y
> conviene ajustarla al cerrar la fase.

## Lo que sí está comprobado

`./gradlew validateCorpus` no encuentra **ningún error** en los doce. Los únicos avisos son los
veinticuatro que tienen que estar: falta tu firma en cada conjunto.

Eso son veintiuna reglas cumplidas en 168 ítems: longitudes dentro de tres caracteres, ninguna
correcta extrema, seis tipos por conjunto, trampas sin evidencia y sin nombrar lo que niegan,
offsets en frontera de palabra, evidencias separadas por al menos una frase entera, retenciones en
el primer tercio y sin recencia, y ninguna de las ocho frases prohibidas de `docs/00` §4.

La capa mecánica **converge**: se llega a cero y se queda en cero.

## Lo que no converge, y es el resultado que importa

Cada texto pasó por un revisor independiente que respondió sus catorce ítems **sin abrir el texto**.
Sobre los 84 ítems de la última tanda, con la causa de cada acierto clasificada por el propio
revisor:

| Causa | Ítems | ¿Defecto del ítem? |
|---|---|---|
| Conocimiento previo del tema | 25 | **No.** Es una propiedad de **este** lector, N = 1 |
| Forma de las opciones | 27 | Sí |
| Fugas de un ítem a otro | 9 | Sí |
| Lógica del enunciado | 6 | Sí |
| Azar | 5 | — |
| **Hubo que leer el texto** | **13** | — |

Y después se intentó lo obvio: **una pasada de corrección centrada en la forma**, sobre cuatro
textos, con el informe delante. El resultado, medido otra vez a ciegas: **de 56 ítems corregidos,
dos resistieron**. Los revisores nuevos encontraron entre diez y dieciocho defectos por texto,
distintos de los anteriores, y las fugas entre ítems **subieron** —lo esperable cuando se reescriben
ocho ítems de catorce a la vez—.

Dos advertencias sobre esas cifras, para no sacarles más de lo que dan:

1. **El antes y el después no son comparables.** Los midieron revisores distintos con instrucciones
   distintas, así que la diferencia mezcla el efecto de la corrección con el de cambiar de revisor.
   No se puede decir que la pasada mejorase ni que empeorase.
2. **La pasada no llegó a aplicarse**, y no por su contenido: los correctores numeraron las frases
   del texto por su cuenta para citar las evidencias, su numeración no coincidió con la del
   ensamblador, y once ítems acabaron citando un tramo que no respaldaba su respuesta. El validador
   lo cazó y los ficheros se revirtieron a la versión limpia. La lección es de método: **el que
   escribe el texto es quien tiene que numerar sus frases**; pedirle a otro que las vuelva a contar
   es fabricar errores silenciosos.

Con todo, lo que estas pasadas dicen es lo que `docs/06` §2.3 ya decía antes de empezar:

> **El filtro 1 no se automatiza.** La pregunta «¿se puede responder sin leer?» no es una propiedad
> del ítem, es una propiedad de **este** lector. Un modelo trae otro conocimiento previo y otro
> perfil de fallo, y lo que él acierte no predice lo que aciertas tú, en ninguna de las dos
> direcciones.

Iterar contra un revisor de máquina **no converge**: cada ronda arregla lo que la anterior señaló y
la siguiente señala otra cosa. Aquí es donde se para, y no por cansancio: porque el siguiente paso
es tuyo por definición.

## Qué te toca, y cómo se hace

Los 168 ítems necesitan tu revisión contra los tres filtros de `docs/06` §2.3. La herramienta te
quita todo lo mecánico y te prepara las dos cosas que no puede decidir:

```bash
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-004.json
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-004.json -Popts="--hoja-tapado --semilla 7"
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-004.json -Popts="--evidencia"
```

La **hoja de tapado** baraja las opciones y esconde el texto: es la única manera de hacer el filtro 1
de verdad, porque el JSON enseña la respuesta tres líneas más abajo. Lo que hay que apuntar no es
cuántos aciertas, sino **por qué**: si es porque ya lo sabías, el ítem mide conocimiento previo y se
descarta, por bien escrito que esté.

En `revisiones/` está, por texto, lo que encontró el revisor de máquina: sus catorce respuestas a
ciegas con el motivo de cada una, y sus listas de descartar y revisar. **Úsalo como pista, no como
veredicto**: acierta en lo que es forma y se equivoca en lo que es conocimiento, porque el suyo no
es el tuyo. Empieza por los cuatro reservados para la línea base, que son los que no admiten una
segunda oportunidad.

Lo que sobreviva se firma con `reviewedBy`, `reviewedAt` y `textSha256`, y el fichero se mueve a
`../aceptados/`. El procedimiento está en el README de esa carpeta.

## Lo que hemos aprendido escribiendo, y sirve para los sesenta textos de la fase 8

1. **Un texto cuyo contenido el lector ya conoce solo se puede preguntar por sus decisiones**: las
   cifras que da, las explicaciones que descarta, las condiciones que pone, el caso que cuenta. Esta
   se aplicó y funcionó: los doce textos toman decisiones preguntables, y los revisores los elogian.
2. **Una respuesta que es una proposición se adivina; una que es un dato, no.** Medido: en un relato,
   los cuatro ítems que el revisor falló fueron los cuatro cuya respuesta era una lista, unos litros
   o unos plazos. Tiene un límite incómodo: `MAIN_IDEA` e `INFERENCE` son forzosamente
   proposicionales y son los tipos de más peso (1,5 cada uno, el 41 % de la nota). **Eso es una
   pregunta abierta para `docs/06` §6**, no un defecto de estos ítems.
3. **Los catorce ítems de un texto se filtran entre sí**, y es el defecto que más aparece después de
   la forma. Un enunciado que nombra algo regala el ítem que pregunta por ello; un distractor que
   nombra la respuesta de otro la regala. Ninguna regla lo ve: el validador compara respuestas
   correctas, no distractores.
4. **Ningún distractor puede ser cierto en el texto.** Apareció en tres de los cuatro textos de la
   primera tanda y en el piloto: crea ítems con dos respuestas correctas.
5. **Los textos narrativos resisten mejor que los expositivos.** Coherente con la lección 1: de un
   relato con nombres y fechas propias no se sabe nada de antemano; de cómo se hiela un puente, sí.
   Si en la fase 8 hay que elegir dónde crecer, esto es un argumento.

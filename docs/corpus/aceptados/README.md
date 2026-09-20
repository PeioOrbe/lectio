# Corpus aceptado

Aquí vive el corpus curado de verdad: los textos cuyos ítems ha revisado una persona contra los
tres filtros de `docs/06` §2.3. **Es la única copia**; `:data:corpus` empaquetará este directorio
en sus *assets* con una tarea de Gradle, para que lo que se valida y lo que viaja en el APK sean
los mismos bytes.

De momento está vacío: los dos textos del piloto siguen en `../borradores/`, porque la revisión
humana es lo que falta y es lo que no puede hacer nadie más.

## Cómo llega un fichero hasta aquí

1. Se redacta en `../borradores/`, con `revision: 1` y sin firma.
2. `./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/<id>.json` hasta que no quede ningún
   error. Los avisos se miran uno a uno: son heurísticos y a veces la respuesta correcta es
   dejarlos, pero entonces conviene decir por qué en `notes`.
3. **La revisión**, que es el paso que cuenta. Con la hoja de tapado (`-Popts="--hoja-tapado
   --semilla N"`) para el filtro 1 y la de evidencia (`-Popts="--evidencia"`) para los otros dos.
4. Lo que sobrevive se firma: `reviewedBy`, `reviewedAt` y `textSha256` en cada conjunto, y
   `answerableWithoutText: false` en cada ítem, que es la firma de que se hizo la prueba de taparlo.
5. El fichero se mueve aquí y sube su `revision`.

El `textSha256` es lo que hace comprobable todo lo demás: si alguien toca el cuerpo después, los
offsets se desplazan, la revisión hecha «con el texto delante» deja de valer y el validador lo
dice. Sin esa huella sería un silencio.

## Lo que no se hace aquí

Ningún ítem se corrige al pasar por aquí. Un ítem que arregla quien lo valida —persona o máquina—
vuelve a `../borradores/` con su `revision` subida y se revisa entero otra vez: la calidad A dice
que alguien lo leyó tal como está, no que alguien lo dejó presentable.

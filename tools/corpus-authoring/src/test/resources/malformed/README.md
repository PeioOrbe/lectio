# Ficheros con un defecto cada uno

Copias del fixture limpio (`../clean/div-900.json`) con **un** cambio, para que cada test sepa
exactamente qué está comprobando. Los cuatro primeros ni siquiera llegan a leerse: son la defensa
de que el lector del esquema es estricto (`docs/06` §2.2).

| Fichero | Qué le pasa |
|---|---|
| `div-901.json` | `"tramp"` en vez de `"trap"`. Si el lector ignorase las claves desconocidas, esa trampa contaría en la comprensión |
| `div-902.json` | Trae `wordCount`, que salió del formato a propósito: lo mide `:engine:difficulty` |
| `div-903.json` | `schemaVersion: 2`, posterior a la que este código entiende |
| `div-904.json` | Seis preguntas en un conjunto, sin trampa |
| `div-905.json` | Dos trampas en el mismo conjunto |
| `div-906.json` | Dos ítems `LITERAL` entre los que puntúan, así que falta uno de los seis tipos y Σpesos deja de valer 7,3 |

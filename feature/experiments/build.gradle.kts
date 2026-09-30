// Experimentos y transferencia (docs/02 §3 y §4, docs/08 §2–§4; fase 8, capa D). El módulo 42, y el
// único de la fase: las tres capas anteriores son datos, motor y persistencia, y aquí vive **toda** la
// prosa —el nombre de cada experimento, la hipótesis sugerida y la predicción redactada desde su
// estructura (docs/09 G334)—.
//
// Cuatro cosas que esta pantalla no puede hacer, y son de diseño:
//  - **no declara ganador** (docs/10 §132b): pone los números, el veredicto de la predicción que
//    escribió el lector y su dispersión propia, y la conclusión la escribe él;
//  - **ningún WPM de resultado sin su comprensión** (regla 2): las filas del informe se pintan juntas
//    o no se pintan;
//  - **no promete lo que el corpus no da**: con ítems de calidad B no se puede preregistrar, y lo que
//    se dice es qué falta (A5), no un error genérico;
//  - **no deja editar la hipótesis ni la predicción** una vez escritas: el preregistro nace bloqueado
//    (docs/10 §129a), y la pantalla no ofrece una puerta que la base no tiene.

plugins {
    id("lectio.android.feature")
}

android {
    namespace = "app.lectio.feature.experiments"
}

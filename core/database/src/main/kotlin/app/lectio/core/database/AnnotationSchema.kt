package app.lectio.core.database

/*
 * Lo que la v12 crea para las marcas del lector cómodo (fase 11, G594): `bookmark` y `highlight`, **vacías**.
 * No hay filas antiguas que rellenar ni centinela que poner: antes de la v12 no se podía marcar ni
 * subrayar nada.
 *
 * Va en su propio fichero, como `SummarySchema.kt` y `BookQuizSchema.kt` en la v11: la v12 es **una**
 * migración para toda la fase —las columnas nuevas de `text`, `book_quiz`, `session` y `session_step`, y
 * estas dos tablas— y `MIGRATION_11_12`, en `LectioDatabase`, es el único sitio que las junta.
 *
 * El SQL es **el que genera Room** para [app.lectio.core.database.entity.BookmarkEntity] y
 * [app.lectio.core.database.entity.HighlightEntity], con los mismos tipos, nulabilidad, clave ajena e
 * índices: `MigrationTest` valida la base migrada contra el `12.json` que escribe KSP, y `BookmarkDaoTest`
 * y `HighlightDaoTest` comparan cada tabla con la que crea Room desde la entidad. Cómo cae cada tipo: los
 * `Instant` a `INTEGER` por `Converters`; `HighlightColor` a `TEXT`, que es como Room guarda un enum por su
 * nombre; los offsets, `Int`, a `INTEGER`; y la nota, la única que admite nulo, sin `NOT NULL`.
 *
 * Las dos cuelgan de `text` con `CASCADE` (el porqué, en el KDoc de `AnnotationEntities.kt`), y por eso
 * cada una lleva el índice de `textId`: sin él, borrar un texto recorrería la tabla entera buscando hijas,
 * y es también el de su única lectura, las marcas de un libro.
 *
 * Pensado para el SQLite de la API 26 (3.18): dos `CREATE TABLE` y dos `CREATE INDEX`, sin `ALTER TABLE`
 * ni recrear ninguna tabla.
 */

/** Las dos tablas. `text` ya existe desde la v1, así que su clave ajena tiene a qué apuntar. */
internal val CREATE_V12_ANNOTATIONS: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `bookmark` (" +
        "`id` TEXT NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`bodyOffset` INTEGER NOT NULL, " +
        "`quote` TEXT NOT NULL, " +
        "`createdAt` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`textId`) REFERENCES `text`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE IF NOT EXISTS `highlight` (" +
        "`id` TEXT NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`startOffset` INTEGER NOT NULL, " +
        "`endOffset` INTEGER NOT NULL, " +
        "`quote` TEXT NOT NULL, " +
        "`color` TEXT NOT NULL, " +
        "`note` TEXT, " +
        "`createdAt` INTEGER NOT NULL, " +
        "`updatedAt` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`), " +
        "FOREIGN KEY(`textId`) REFERENCES `text`(`id`) " +
        "ON UPDATE NO ACTION ON DELETE CASCADE )",
)

/** Los dos índices que declaran las entidades, ni uno más: el de `textId` de cada tabla. */
internal val INDEX_V12_ANNOTATIONS: List<String> = listOf(
    "CREATE INDEX IF NOT EXISTS `index_bookmark_textId` ON `bookmark` (`textId`)",
    "CREATE INDEX IF NOT EXISTS `index_highlight_textId` ON `highlight` (`textId`)",
)

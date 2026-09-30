package app.lectio.core.database

/**
 * `text_summary` tal como la declara `TextSummaryEntity` (v11, fase 9), para `MIGRATION_10_11`. Cómo
 * cae cada tipo: `SummaryLevel` y `SummaryStatus` a `TEXT`, que es como Room guarda un enum por su
 * nombre; los tres `Instant` a `INTEGER` por `Converters`, y el único obligatorio, `enqueuedAt`, con
 * `NOT NULL`; y `segmentId`, `lastError`, `summary`, `model`, `promptVersion` y `questionSetId` sin él,
 * porque son nulos hasta que la unidad se cierra o en el libro, que no tiene segmento.
 *
 * **Sin claves ajenas y sin `DEFAULT`**: la tabla nace vacía, así que no hay filas antiguas que
 * rellenar ni centinela que poner, y la entidad no declara ningún valor por defecto. Es un `CREATE
 * TABLE` y un `CREATE INDEX`, que el SQLite 3.18 de la API 26 ejecuta sin más.
 *
 * El SQL tiene que ser **exactamente** el que Room genera para la entidad —columnas, tipos, `NOT
 * NULL`, clave primaria e índice con su nombre—: `MigrationTest` valida la base migrada contra el
 * `11.json` que exporta KSP, y `SummaryDaoTest` compara las dos tablas columna a columna.
 */
internal val CREATE_V11_SUMMARY: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `text_summary` (" +
        "`id` TEXT NOT NULL, " +
        "`textId` TEXT NOT NULL, " +
        "`level` TEXT NOT NULL, " +
        "`segmentId` TEXT, " +
        "`orderIndex` INTEGER NOT NULL, " +
        "`segmentHash` TEXT NOT NULL, " +
        "`status` TEXT NOT NULL, " +
        "`attempts` INTEGER NOT NULL, " +
        "`lastError` TEXT, " +
        "`summary` TEXT, " +
        "`model` TEXT, " +
        "`promptVersion` TEXT, " +
        "`enqueuedAt` INTEGER NOT NULL, " +
        "`lastAttemptAt` INTEGER, " +
        "`completedAt` INTEGER, " +
        "`questionSetId` TEXT, " +
        "PRIMARY KEY(`id`))",
)

/**
 * El índice **único** de `text_summary` sobre (`textId`, `level`, `orderIndex`): una fila por unidad,
 * aunque dos filas lleguen con ids construidos de forma distinta. Es lo que hace idempotentes encolar
 * y restaurar con un `IGNORE` (el porqué, en el KDoc de `TextSummaryEntity`).
 */
internal val INDEX_V11_SUMMARY: List<String> = listOf(
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_text_summary_textId_level_orderIndex` " +
        "ON `text_summary` (`textId`, `level`, `orderIndex`)",
)

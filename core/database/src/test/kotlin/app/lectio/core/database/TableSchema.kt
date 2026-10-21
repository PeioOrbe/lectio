package app.lectio.core.database

import android.database.Cursor

/**
 * Todo lo que `PRAGMA` dice de una tabla: sus columnas, cada índice con sus columnas y sus claves ajenas.
 * Es lo que se compara para ver que el SQL escrito a mano de una migración crea **la misma tabla** que Room
 * crea desde la entidad en una base nueva: si se separan, una base migrada y una recién instalada serían
 * dos esquemas distintos. `MigrationTest` lo comprueba contra el JSON que exporta KSP; esto lo dice al lado
 * de cada DAO, con las dos tablas delante.
 */
internal data class TableSchema(
    val columns: List<List<String?>>,
    val indices: Map<String, List<String?>>,
    val foreignKeys: List<List<String?>>,
) {
    companion object {
        /**
         * El esquema de [table] leído con [query], que es la forma de consultar de la base que sea: la de Room
         * (`SupportSQLiteDatabase.query`) o una hecha a mano (`SQLiteDatabase.rawQuery`).
         */
        fun of(
            table: String,
            query: (String) -> Cursor,
        ): TableSchema = TableSchema(
            columns = query("PRAGMA table_info(`$table`)").rows(),
            // `index_list` da (seq, name, unique, origin, partial); de cada índice, si es único, de dónde sale
            // —«c» si lo declara un CREATE INDEX, «pk» el de la clave primaria— y sus columnas en orden.
            indices = query("PRAGMA index_list(`$table`)").rows().associate { row ->
                val name = row[1].orEmpty()
                name to (listOf(row[2], row[3]) + query("PRAGMA index_info(`$name`)").rows().map { it[2] })
            },
            foreignKeys = query("PRAGMA foreign_key_list(`$table`)").rows(),
        )

        private fun Cursor.rows(): List<List<String?>> = use { cursor ->
            buildList {
                while (cursor.moveToNext()) add((0 until cursor.columnCount).map(cursor::getString))
            }
        }
    }
}

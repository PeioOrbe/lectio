---
description: Añade o modifica una entidad de Room con su DAO, la migración de esquema y el test de migración. Úsala para cualquier cambio en la base de datos.
arguments: [entidad]
---

Cambio en `$entidad`, según `docs/03`.

1. Modifica la entidad y su DAO.
2. Sube `version` en la clase de base de datos.
3. Escribe la `Migration` explícita. **Nunca `fallbackToDestructiveMigration`.**
4. Columna nueva sobre filas existentes: centinela explícito, no el valor por defecto.
5. Exporta el esquema a `core/database/schemas/`.
6. Añade el caso a `MigrationTest` y ejecútalo.
7. Si el campo afecta a la presentación, añádelo también a `SessionConfigSnapshot`.

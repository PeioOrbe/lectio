---
paths:
  - "core/database/**"
---

# Reglas de persistencia

- Cada cambio de esquema: subir versión, escribir `Migration`, exportar el
  esquema a `schemas/`, y añadir un caso a `MigrationTest`.
- Columna nueva en una tabla con filas antiguas: centinela explícito
  (`-1`, `"UNKNOWN"`), nunca el valor por defecto actual. Hay que poder
  distinguir "no lo sabemos" de "era ese valor".
- El texto de los documentos va a `filesDir`, no a la base de datos. En Room
  solo metadatos.
- Los DAO devuelven `Flow`. Los agregados iterativos (ajuste psicométrico) se
  calculan en `engine/metrics`, no en SQL.

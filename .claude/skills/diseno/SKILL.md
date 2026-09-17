---
description: Consulta los documentos de diseño del proyecto (docs/00 a docs/11) y responde una pregunta concreta sobre la especificación. Úsala antes de implementar cualquier cosa, para saber qué dice el diseño.
context: fork
agent: Explore
---

Busca en `docs/*.md` la respuesta a: $ARGUMENTS

Devuelve:
1. La respuesta directa.
2. El documento y la sección exactos (`docs/04` §3.2).
3. Si dos documentos se contradicen, dilo en lugar de elegir uno.
4. Si la especificación no lo cubre, dilo claramente. No inventes lo que
   debería decir.

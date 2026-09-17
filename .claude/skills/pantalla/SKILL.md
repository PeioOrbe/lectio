---
description: Crea una pantalla nueva de Compose con Route, Screen sin estado, ViewModel, UiState e Intents, siguiendo la estructura de docs/02 §3.1.
arguments: [feature, nombre]
---

Crea `feature/$feature/…/$nombre` con:
- `${nombre}Route.kt` — entrada de navegación, obtiene el ViewModel
- `${nombre}Screen.kt` — composable sin estado, `@Preview` en ES y EN, claro y oscuro
- `${nombre}ViewModel.kt`
- `${nombre}UiState.kt` — `data class` + `sealed interface ${nombre}Intent`

Requisitos:
- Ni una cadena literal: todo a `strings.xml`, en ES **y** EN.
- El diseño visual de `docs/07`: colores, tipografía, tamaños de esa sección.
- Si la pantalla muestra un WPM de resultado (resumen, estadística, gráfico,
  informe o notificación), comprueba que muestra también la comprensión
  (regla 2 de `CLAUDE.md`). El WPM objetivo o en curso de lector y controles
  no cuenta como resultado (`docs/10` §179a).

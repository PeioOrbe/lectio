# Registro de cambios

Generado a partir de los commits con `scripts/changelog.sh` (docs/10 §165b): no se edita a mano.
Se regenera al cerrar cada fase y al etiquetar una versión.

## Sin publicar

### Funcionalidad

- **app:** Application, MainActivity y navegación vacía con rutas tipadas (5778bb0)
- **core/i18n:** cadenas ES/EN, ForbiddenClaimsTest y test de traducciones (5e8bdd3)
- **core/designsystem:** tema base con las paletas de docs/07 §1.1 (594667b)
- **build:** convention plugins, 19 módulos y guardas de docs/02 §6 (aab1c5f)

### Correcciones

- **core/i18n:** ForbiddenClaimsTest cubre las ocho frases de docs/00 §4, en ES y EN (198118f)
- **ci:** ejecutar checkPresentationTiming, que no cuelga de nada que el CI lance (b51313d)

### Documentación

- cierre de la fase 0; siguiente, la fase 1 (lector) (9ddf14c)
- la app arranca en el emulador; Android Studio Quail 4 para AGP 9.4 (1d5c7f9)
- remoto configurado y CI en verde en GitHub (295ed94)
- estado de la fase 0 tras la tarea 10 (842260a)
- CHANGELOG generado hasta la tarea 10 de la fase 0 (2a249c5)
- README y generador del CHANGELOG (docs/10 §164b y §165b) (94bebb0)
- estado de la fase 0 tras las tareas 1-9 y comandos reales (cf42f4c)
- estado de la fase 0 y decisiones §154b y §156b (88e25c4)
- especificación completa de Lectio Trainer y contexto de Claude Code (04f3aab)

### Integración continua

- workflow de GitHub Actions en JVM y Dependabot (d14a40d)

### Mantenimiento

- **build:** catálogo de versiones (docs/10 §20d) (614cc10)
- **build:** wrapper de Gradle 9.7.1 y base del proyecto (355343e)
- **claude:** skills, subagentes, hooks y permisos del doc. 11 (90fc5ed)

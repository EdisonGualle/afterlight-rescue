# Skills y recursos para AFTERLIGHT RESCUE

Investigado el 23-nov-2026. Complementa `ANALISIS_Y_ARQUITECTURA.md`.

> **Actualización:** las secciones 6 y 9 de este documento quedan reemplazadas por `KIRO_SETUP.md`. Las reglas del protocolo, la seguridad y la seguridad clínica van en steering, no en skills. Solo se planea una skill propia (`nearby-connections-android`) y 3-4 skills oficiales de Android. Las secciones 3 a 5 siguen vigentes como catálogo.

## 1. Cómo funcionan las skills en Kiro

Fuente: [Kiro docs, Agent Skills](https://kiro.dev/docs/skills/).

- Una skill es una carpeta con un `SKILL.md` (frontmatter `name` y `description`) y, opcionalmente, `scripts/`, `references/` y `assets/`.
- `name` debe coincidir con el nombre de la carpeta (minúsculas, números y guiones, máximo 64 caracteres). `description` máximo 1024 caracteres.
- Ubicación del proyecto: `.kiro/skills/` (se versiona en el repo, cuenta como evidencia de uso de Kiro). Ubicación global: `~/.kiro/skills/`.
- Se activan solas cuando la petición coincide con la descripción, o a mano escribiendo `/nombre-de-la-skill`.
- Se pueden importar desde el panel "Agent Steering & Skills" → `+` → "Import a skill". La URL debe apuntar a una subcarpeta del repositorio, no a la raíz.
- Diferencia: skill = flujo reutilizable y portable. Steering = reglas del proyecto (modos always, auto, fileMatch, manual). Power = MCP + conocimiento.

## 2. Lo que ya tienes instalado (global, `~/.kiro/skills/`)

| Skill | Utilidad para el proyecto |
|---|---|
| `task-planning` | Útil: desglose de tareas y criterios de aceptación para los specs |
| `accessibility-a11y` | Útil como referencia de criterios WCAG para el steering de accesibilidad (la app es Compose, no web) |
| `laravel-specialist` | Solo para el backend P2 |
| `frontend-*`, `react-*`, `daisyui`, `responsive-design`, `building-dashboards`, `kpi-dashboard-design` | Solo para el panel web P2. No aplican a la app Android |

Conclusión: no tienes ninguna skill de Android, Kotlin, Room, seguridad móvil ni documentación de decisiones. Hay que añadirlas.

## 3. Skills oficiales de Google para Android (recomendadas)

Fuentes: [repositorio android/skills](https://github.com/android/skills) (Apache-2.0), [catálogo](https://developer.android.com/tools/agents/android-skills/browse), [visión general](https://developer.android.com/tools/agents/android-skills). Siguen el estándar Agent Skills, así que funcionan en Kiro.

Google aclara que no cubre prácticas básicas de Compose que los modelos ya manejan bien. Se centra en flujos donde los modelos fallan.

| Skill | Ruta en el repo | Por qué sirve aquí | Prioridad |
|---|---|---|---|
| Android CLI | `devtools/android-cli` | Crear proyecto, compilar, instalar y ejecutar en dispositivo, inspeccionar pantalla, renderizar previews de Compose sin dispositivo | Alta |
| Permissions security | `security/android-permissions-security` | Auditar permisos y componentes IPC (BLUETOOTH_*, NEARBY_WIFI_DEVICES, ubicación, servicio en primer plano) | Alta |
| Intent security | `security/android-intent-security` | Evitar componentes exportados y escalada de privilegios en el servicio y los receivers | Alta |
| Testing setup | `testing/testing-setup` | Estrategia de pruebas unitarias, UI y de capturas | Alta |
| ANR audit | `performance/anr-audit-and-fix` | El servicio en segundo plano y los hilos bloqueados son un riesgo real | Media |
| Navigation 3 | `navigation/navigation-3` | Navegación actual de Compose | Media |
| Edge-to-edge | `system/edge-to-edge` | Obligatorio en targets recientes | Media |
| Compose performance | `jetpack-compose/jetpack-compose-performance` | Panel con listas que se actualizan en vivo | Baja |
| Profilers | `profilers/android-profiler` | Medir consumo del nodo en segundo plano | Baja |
| Play policy | `play/play-policy-insights` | Solo si se publica en Play Store | Baja |
| LiteRT / ML Kit GenAI | `device-ai/*` | Solo si se hace IA local en P2 | Descartada para MVP |

Instalación en Kiro (cualquiera de las dos):
1. Panel de Kiro → Agent Steering & Skills → `+` → Import a skill → pegar la URL de la subcarpeta, por ejemplo `https://github.com/android/skills/tree/main/security/android-permissions-security`.
2. Instalar [Android CLI](https://developer.android.com/tools/agents/android-cli) y ejecutar `android skills add <nombre> --project=.`; luego mover la carpeta a `.kiro/skills/`. La herramienta instala por defecto en directorios de otros agentes, no necesariamente en el de Kiro.

## 4. Android CLI

Fuente: [documentación](https://developer.android.com/tools/agents/android-cli).

- Crea proyectos, compila, instala y ejecuta en dispositivo o emulador, inspecciona la UI en vivo, renderiza previews de Compose, perfila y analiza APKs.
- `android init` instala la skill `android-cli` para el agente.
- Recoge métricas de uso. Se desactivan con `--no-metrics`.
- **[VERIFICAR]** Estado actual: no está instalado en tu PC (tampoco `adb` en el PATH).

## 5. Skills de la comunidad (revisar antes de instalar)

Una skill son instrucciones que el agente sigue. Una skill de un tercero puede contener instrucciones dañinas. Léela completa antes de importarla y prefiere las de organizaciones conocidas.

| Recurso | Contenido | Uso sugerido |
|---|---|---|
| [Drjacky/claude-android-ninja](https://github.com/Drjacky/claude-android-ninja) | Arquitectura modular, Navigation 3, convenciones de Gradle, dependencias, testing | Muy alineada con el monolito modular del plan |
| [haidrrrry/compose-kotlin-agent-skills](https://github.com/haidrrrry/compose-kotlin-agent-skills) | MVVM/MVI, Room, coroutines, Kotlin 2.x, Compose | Referencia general de Kotlin y Compose |
| [aldefy/compose-skill](https://github.com/aldefy/compose-skill) | Guía de Compose con referencias al código fuente de androidx | Opcional |
| [wshobson/agents, architecture-decision-records](https://github.com/wshobson/agents/blob/main/plugins/documentation-generation/skills/architecture-decision-records/SKILL.md) | Redacción de ADR | Para `docs/adr/` |
| [affaan-m/ECC, architecture-decision-records](https://github.com/affaan-m/ECC/blob/main/skills/architecture-decision-records/SKILL.md) | ADR durante sesiones de código | Alternativa |
| [TerminalSkills, documentation-and-adrs](https://github.com/TerminalSkills/skills/blob/main/skills/documentation-and-adrs/SKILL.md) | Documentación y ADR | Alternativa |

Recomendación: instalar una sola de cada tipo (una de arquitectura Android, una de ADR). Tener muchas skills solapadas empeora la selección automática.

## 6. Lo que no existe y hay que crear (skills propias del proyecto)

No encontré skills públicas para Nearby Connections, redes DTN/mesh, Health Connect ni Tink. Escribirlas en `.kiro/skills/` es además la mejor evidencia de uso de Kiro. Propuesta:

| Skill propia | Contenido |
|---|---|
| `afterlight-mesh-protocol` | Formato del sobre, reglas de aceptación, máquina de estados, sincronización por inventario. `references/` con vectores de prueba |
| `afterlight-clinical-safety` | Prohibido inferir salud, vida o muerte; textos permitidos; antigüedad y fuente obligatorias |
| `afterlight-security-rules` | Qué se firma y qué no, cifrado, no loguear contenido ni coordenadas, manejo de claves |
| `nearby-connections-android` | Resumen verificado de la documentación oficial: estrategias, permisos por versión, límites de payload, ciclo de vida |
| `afterlight-demo-and-docs` | Guion del video, README en inglés, checklist de Devpost |

Cada una se redacta a partir de la documentación oficial (con enlaces en `references/`) y no de memoria.

## 7. Recursos de Kiro para specs y evidencia

- [AWS Builder: Spec-Driven Development explained](https://builder.aws.com/content/3LVVkug9bMKuJ7A0HB9hFan8gY1/aws-kiro-spec-driven-development-explained)
- [AWS Builder: planificar una función pequeña desde un spec](https://builder.aws.com/content/3Lza1kaz2WAzNe0FAOgi6hfpsFC/spec-driven-development-with-kiro-planning-a-small-feature-from-a-spec)
- [AWS Builder: steering docs](https://builder.aws.com/content/32ocJQtMKLT0I8zUp3Kg8C3eAkJ/master-kiro-steering-docs-in-minutes)
- Ejemplos de participantes de Kiroween 2026 para ver cómo documentan el proceso: [PROMETHEUS-iPSC](https://dev.to/jongin-lee-openmarket/building-prometheus-ipsc-with-kiro-spec-driven-development-kiroween-2026-55cm), [Ferret](https://dev.to/ledenti/ferret-a-rule-engine-with-a-mood-built-spec-first-in-kiro-4o4i), [Spec-Driven Frankenstein](https://dev.to/aditwisteria/spec-driven-frankenstein-how-kiro-stitched-a-game-out-of-five-browser-apis-3ia5)
- Página del concurso: [kiroween.devpost.com](https://kiroween.devpost.com/). El sitio de la convocatoria menciona Kiro Crew, specs, hooks, steering, powers y MCP como herramientas a usar.
- **No pude leer** las reglas ni los criterios de evaluación (la página devolvió HTTP 403). Hay que pegarlos a mano para verificar plazo, criterios y requisitos.

## 8. Servidores MCP para Android (opcional, no recomendado de inicio)

Existen varios servidores que controlan dispositivos por ADB: [claude-in-mobile](https://github.com/AlexGladkov/claude-in-mobile), [minhalvp/android-mcp-server](https://github.com/minhalvp/android-mcp-server), [martingeidobler/android-mcp-server](https://github.com/martingeidobler/android-mcp-server).

Por qué esperar:
- Android CLI ya cubre capturas, entrada e inspección de pantalla.
- Dan al agente control de los teléfonos. Es un riesgo innecesario mientras no haya una necesidad concreta.
- Tu MCP actual (`codegraph`, `pencil`) ya basta para código y diseño.
- Útil más adelante solo para leer `logcat` de los tres teléfonos.

## 9. Plan de adopción

1. Importar skills oficiales de prioridad Alta: `android-cli`, `android-permissions-security`, `android-intent-security`, `testing-setup`.
2. Elegir una skill comunitaria de arquitectura modular y una de ADR, tras leerlas.
3. Crear `.kiro/steering/` (producto, tecnología, estructura, seguridad, seguridad clínica, accesibilidad, pruebas).
4. Crear las skills propias de la sección 6, empezando por `afterlight-mesh-protocol` y `afterlight-clinical-safety`.
5. Crear los specs y los hooks.

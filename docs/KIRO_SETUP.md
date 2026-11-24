# Cómo usamos Kiro en AFTERLIGHT RESCUE

Principio: cada función de Kiro se usa donde aporta algo medible. No se activa nada solo por tener muchas piezas.
Versión del IDE instalada: **Kiro 1.5.11** (comprobada), por encima de los mínimos que exigen skills, memoria, permisos y los triggers de hooks revisados.

Fuentes (documentación oficial de Kiro): [specs](https://kiro.dev/docs/specs/), [correctness](https://kiro.dev/docs/specs/correctness/), [analyze requirements](https://kiro.dev/docs/specs/analyze-requirements/), [plan](https://kiro.dev/docs/specs/plan/), [best practices de specs](https://kiro.dev/docs/specs/best-practices/), [steering](https://kiro.dev/docs/steering/), [hooks](https://kiro.dev/docs/hooks/), [triggers](https://kiro.dev/docs/hooks/types/), [skills](https://kiro.dev/docs/skills/), [agentes](https://kiro.dev/docs/custom-agents/creating/), [subagentes](https://kiro.dev/docs/custom-agents/subagents/), [permisos](https://kiro.dev/docs/permissions/), [modos](https://kiro.dev/docs/ide/chat/autopilot/), [kiroignore](https://kiro.dev/docs/kiroignore/), [checkpoints](https://kiro.dev/docs/checkpoints/), [memoria](https://kiro.dev/docs/memory/), [powers](https://kiro.dev/docs/powers/).

---

## 0. Lo más importante que cambió con esta revisión

1. **Elegibilidad.** Según la página del concurso, solo son elegibles proyectos nuevos, construidos entre el **30-oct y el 4-dic de 2026**. Cualquier código anterior a esa fecha descalifica. Hay que confirmarlo en las reglas oficiales, que no pude abrir (HTTP 403). Para respaldarlo, el primer commit del repositorio debe quedar con fecha posterior al 30-oct y sin código reutilizado.
2. **El uso de Kiro se evalúa.** Los criterios de la edición 2025 eran tres, con el mismo peso: valor potencial, implementación (profundidad y variedad en el uso de Kiro) y calidad y diseño. Exigen además un texto explicando cómo se usó Kiro. **[VERIFICAR]** que 2026 mantenga esto. Por eso se crea `docs/kiro-workflow.md` desde hoy.
3. **El directorio `.kiro/` debe estar en la raíz del repositorio público y no estar en `.gitignore`.** Es lo que los jueces revisan.
4. **Hay que mostrar variedad con sentido.** Esto me hizo corregir una decisión anterior: sí se crea **un** agente personalizado (revisor de solo lectura), y se usan funciones que antes no había considerado (Analyze Requirements, Plan mode, MCP Pencil, checkpoints).

---

## 1. Mapa de funciones y decisión

| Función | Decisión | Para qué en este proyecto |
|---|---|---|
| Feature Specs, Requirements-First | **Usar** | `sos-management`, `security-privacy`, `lifesignal-engine` |
| Feature Spec, Design-First | **Usar una vez** | Spike de transporte (ver sección 4). La doc recomienda Design-First para validar viabilidad técnica |
| Analyze Requirements | **Usar ya** | Detecta contradicciones y huecos entre requisitos. La doc lo recomienda para proyectos sensibles (salud) |
| Markdown Review | **Usar** | Comentar pasajes de los specs y enviarlos juntos a Kiro. Deja rastro del proceso |
| Correctness (pruebas de propiedades) | **Usar** | Invariantes del mesh, protocolo y LifeSignal. Solo en el IDE |
| Ejecución paralela de tareas | **Usar** | Kiro agrupa tareas independientes en oleadas |
| Sync Files en `tasks.md` | **Usar** | Cuando cambie un requisito, regenera las tareas afectadas |
| Bugfix Specs | **Usar si ocurre un fallo real** | Reproducción, comportamiento actual, esperado y "debe seguir igual". Evidencia fuerte |
| Plan mode | **Usar para tareas medianas** | Configurar Gradle, permisos, onboarding. La doc lo sugiere para trabajo de 15 a 60 minutos. No escribe archivos |
| Quick Spec | No usar | Omite las revisiones |
| Steering (`always`, `fileMatch`) | **Usar (7 archivos)** | Ver sección 2 |
| Hooks | **Usar (3)** | Ver sección 3 |
| Skills oficiales de Android | **Usar 3 o 4** al existir el proyecto | `android-cli`, `android-permissions-security`, `testing-setup` |
| Skill propia | **Máximo 1** | `nearby-connections-android`, tras verificar la doc oficial |
| Agente personalizado | **Usar 1** | `.kiro/agents/safety-reviewer.md`: revisor de solo lectura invocable como subagente. Contexto aislado, no puede escribir ni ejecutar |
| Subagentes integrados | Usar cuando convenga | Validation (comprueba un cambio terminado contra lo pedido) y context gathering |
| MCP | **Usar los que ya hay** | `pencil` para diseñar las pantallas (criterio de calidad y diseño) y `codegraph` para navegar el código. No añadir otros |
| Powers | No usar | Ninguno aplica a Android ni a Nearby |
| `.kiroignore` | **Usar** | Impedir que el agente lea llaves y firmas. Ver sección 6 |
| Permisos (`permissions.yaml`) | **Usar** | Denegar escritura de secretos y comandos destructivos. Ver sección 6 |
| Checkpoints y "Fork conversation" | **Usar** | Probar enfoques del transporte sin riesgo |
| Memoria | Dejar desactivada | Ver sección 7 |
| Compaction hooks | No por ahora | El steering `always` ya se reenvía. Reevaluar si las sesiones se vuelven muy largas |
| Kiro Crew | No usar | Es un agente personal persistente, otra aplicación. No aporta al producto |
| Kiro Web / Cloud sessions / Mobile | No usar | Las pruebas necesitan teléfonos físicos y el equipo local |
| Kiro CLI | Opcional | Útil si se quiere correr tareas sin interfaz |

---

## 2. Steering

| Archivo | Modo | Razón |
|---|---|---|
| `product.md` | always | Alcance, estados de entrega, no-objetivos |
| `tech.md` | always | Stack y regla de módulos JVM puros |
| `structure.md` | always | Estructura y convenciones |
| `clinical-safety.md` | always | La regla más importante del producto |
| `security-privacy.md` | fileMatch (`core/security`, `protocol`, `mesh`, `network`, manifest) | Se carga solo al tocar código sensible |
| `testing.md` | fileMatch (tests, mesh, protocol, lifesignal) | Propiedades obligatorias |
| `accessibility.md` | fileMatch (`feature/**`, designsystem, strings) | Solo al tocar interfaz |

Notas de la documentación:
- Los agentes personalizados **no heredan steering automáticamente** en el IDE: hay que listarlo en `resources`. El revisor ya lo hace.
- Steering admite referencias vivas a archivos (`#[[file:ruta]]`). No se usan para `docs/ANALISIS_Y_ARQUITECTURA.md` porque es largo y en español. Se adjunta a mano (`#ANALISIS_Y_ARQUITECTURA.md`) al generar `design.md`.
- No incluir secretos en steering: forma parte del repositorio público.

---

## 3. Hooks

| Hook | Trigger | Acción | Notas |
|---|---|---|---|
| `jvm-tests-on-core-change` | `PostFileSave` en `core/protocol`, `core/mesh`, `core/domain`, `feature/lifesignal` | Pruebas JVM de esos módulos | Timeout 300 s |
| `tests-after-spec-task` | `PostTaskExecution` | `test` completo | Timeout 600 s |
| `guardrails-on-save` | `PostFileSave` en `app/`, `core/`, `feature/` (`.kt` y `.xml`) | Datos sensibles en logs, secretos, afirmaciones de salud prohibidas | Matcher acotado según la guía de hooks |

Cómo se comportan (documentación oficial):
- Si el comando termina con código 0, su salida pasa al contexto del agente. Con otro código, el error se envía al agente y se le avisa que el hook falló. Así el agente se corrige solo.
- Los hooks de comando son deterministas, rápidos y no gastan créditos. La guía los prefiere a los hooks de prompt.
- Los triggers de archivo se disparan cuando **el agente** guarda archivos.

Triggers disponibles y que no se usan todavía: `PreToolUse` (bloquear llamadas), `PostToolUse`, `PromptSubmit`, `Stop`, `SessionStart`, `PreTaskExecution`, `File Create/Delete` y compaction. Candidatos si hace falta:
- `PreTaskExecution`: comprobar que el spec tiene `design.md` aprobado.
- `Stop`: compilar al terminar el turno del agente.

Requisito de nombres: el hook de pruebas asume los módulos Gradle `:core:protocol`, `:core:mesh` y `:feature:lifesignal`. Si el proyecto los nombra distinto, ajustar `.kiro/hooks/jvm-tests-on-core-change.json`.

---

## 4. Specs: flujo exacto

Estado: cuatro `requirements.md` escritos a mano en EARS. Kiro los trata como specs "sin tipo registrado", y Analyze Requirements funciona con ellos. **[VERIFICAR]** abriendo el IDE que aparecen en el panel de Specs.

Orden recomendado:

0. **Spike de transporte (Design-First, nuevo).** Spec corto `transport-spike`: dos teléfonos, Nearby, un mensaje de texto, con servicio en primer plano. La documentación recomienda Design-First para validar viabilidad antes de comprometer el alcance. Es el mayor riesgo del proyecto.
1. `mesh-network`: **Analyze Requirements** → corregir → generar `design.md` (adjuntar `#ANALISIS_Y_ARQUITECTURA.md`) → revisar propiedades de correctness → `tasks.md`.
2. `security-privacy`: mismo ciclo. Ejecutar sus tareas en modo **Supervised**.
3. `sos-management`.
4. `lifesignal-engine`.

En cada spec:
- Comentar con Markdown Review y enviar todos los comentarios juntos.
- Marcar como **no opcionales** las tareas de pruebas de propiedades del mesh, protocolo y LifeSignal (por defecto son opcionales).
- Capturar pantalla de cada fase para `docs/kiro-workflow.md`.

Si un requisito cambia: actualizar `requirements.md` → pedir a Kiro que actualice `design.md` → **Sync Files** en `tasks.md`.

---

## 5. Modos de trabajo y herramientas

Modos de permiso del chat (IDE):

| Modo | Cuándo usarlo aquí |
|---|---|
| Supervised | `core/security`, `core/protocol`, manifest y cualquier cosa que toque claves o permisos |
| Accept file changes | UI, documentación, tests, scripts |
| Approve for me | No usarlo en código de seguridad. Un modelo decide lo no cubierto por reglas |

Otras prácticas:
- **Checkpoints:** cada prompt crea uno. Restaurar deshace archivos y contexto. No registran cambios hechos a mano ni por comandos de shell.
- **Fork conversation:** probar dos enfoques de transporte sin perder el hilo.
- **Android Studio y Kiro conviven.** Android Studio para compilar, depurar, ejecutar y ver el diseño. Kiro para specs, hooks y el agente. Ambos abren la misma carpeta. Cuidado con editar un mismo archivo en los dos a la vez: Kiro no rastrea cambios externos al restaurar checkpoints.
- **Pencil:** diseñar las 5 pantallas P0 en un archivo `.pen` antes de escribir Compose. Solo se accede con las herramientas MCP, nunca leyendo el archivo.
- **Code intelligence:** Kotlin está entre los 18 lenguajes con soporte integrado (búsqueda de símbolos y patrones). Referencias y renombrado requieren un servidor de lenguaje. **[VERIFICAR]** si hay una extensión de Kotlin compatible con Kiro.

---

## 6. Seguridad de la configuración

### `.kiroignore` (pendiente, hazlo tú)
Kiro bloqueó que el agente creara este archivo, protección propia del sistema. Crea `.kiroignore` en la raíz con:

```
# Secrets and signing material: the agent must never read these
.env
.env.*
!.env.example
*.jks
*.keystore
*.p12
*.pem
*.key
keystore.properties
local.properties
google-services.json
secrets/

# Build output and caches
build/
.gradle/
.idea/
*.apk
*.aab
*.hprof
node_modules/
vendor/
```

Después comprueba que `kiroAgent.agentIgnoreFiles` incluya `.kiroignore` y pide a Kiro que lea un archivo ignorado: debe negarse.

### Permisos (`permissions.yaml`)
El archivo del workspace vive fuera del repositorio, en `~/.kiro/workspace-roots/<hash>/permissions.yaml`. Reglas sugeridas (la sintaxis está en la doc de permisos):

```yaml
rules:
  - capability: fs_write
    match: ["*.jks", "*.keystore", "*.pem", "*.key", "keystore.properties", ".env*"]
    effect: deny
  - capability: shell
    match: ["rm -rf *", "git push --force*", "git reset --hard*"]
    effect: deny
  - capability: shell
    match: ["git status*", "git diff*", "git log*"]
    effect: allow
```

Una regla `deny` siempre gana sobre `allow`. Los subagentes quedan además limitados por los permisos de la sesión que los invoca.

### Skills de terceros
Una skill es texto que el agente obedece. Con herramientas de escritura o `shell` activadas, una skill maliciosa podría hacer que el agente ejecute comandos. Leer cada skill externa entera antes de importarla. Las oficiales de Google (`android/skills`) son la excepción razonable.

---

## 7. Memoria

Memoria es por usuario, no por proyecto, y por defecto está en "Don't use". Recomendación: **dejarla desactivada** en este proyecto.
- Las reglas importantes ya están en steering, que es explícito y queda en el repositorio.
- Una memoria que solo existe en tu cuenta no sirve como evidencia ni la ven los jueces.
- La documentación dice que si una regla debe aplicarse siempre, va en steering.

---

## 8. Skills

Regla: una skill se justifica si es un procedimiento que se necesita a veces, es largo y no cabe en steering.

Instalar cuando exista el proyecto Android (de [android/skills](https://github.com/android/skills), Apache-2.0):
1. `devtools/android-cli`
2. `security/android-permissions-security`
3. `testing/testing-setup`
4. Opcional: `security/android-intent-security`, `performance/anr-audit-and-fix`

Importación: panel Agent Steering & Skills → `+` → Import a skill. La URL debe apuntar a la **subcarpeta** de la skill, no a la raíz del repositorio. Las skills del workspace van en `.kiro/skills/` y se versionan.

Skill propia: `nearby-connections-android` (permisos por versión, límites de payload, ciclo de vida, con enlaces a la doc oficial en `references/`).

Se descartó crear skills para protocolo, seguridad y seguridad clínica: están en steering.

---

## 9. Qué mostrar a los jueces (evidencia de "Implementación")

Cada punto con captura o commit en `docs/kiro-workflow.md`:

| Evidencia | Función |
|---|---|
| Análisis de requisitos con preguntas resueltas | Analyze Requirements |
| `design.md` con propiedades de correctness y sus pruebas Kotest | Correctness |
| Un hook que detectó un problema real y el commit que lo corrigió | Hooks |
| Un Bugfix Spec de un fallo del transporte o la batería | Bugfix Specs |
| Informe del `safety-reviewer` sobre `core/security` | Agente personalizado y subagentes |
| Pantallas diseñadas con Pencil y su implementación | MCP |
| Steering que impidió una afirmación de salud en la UI | Steering |
| Tareas de un spec ejecutadas en oleadas | Ejecución paralela |

Un texto explicativo del uso de Kiro es **obligatorio** en el envío. Redactarlo a partir de este registro, no al final desde la memoria.

---

## 10. Estado

Creado:
- 7 steering, 3 hooks, 2 scripts (probados), 4 `requirements.md`.
- `.kiro/agents/safety-reviewer.md` (solo lectura, sin escritura ni shell).
- `docs/kiro-workflow.md` (plantilla de evidencia).

Pendiente, requiere tu acción:
- Crear `.kiroignore` (contenido en la sección 6).
- Revisar permisos del workspace (sección 6).
- Abrir el IDE y comprobar que Specs, Hooks, Steering y el agente aparecen.
- Ejecutar Analyze Requirements en los cuatro specs.
- Pegar aquí las reglas y criterios de evaluación de Devpost 2026.

Pendiente, lo hago yo cuando lo pidas: `git init`, `LICENSE`, `README`, spec `transport-spike`, proyecto Android.

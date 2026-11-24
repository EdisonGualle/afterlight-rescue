# Pendientes: lista maestra

Actualizado el 23-nov-2026. Es la única lista que hay que mirar para saber qué falta. Las demás documentos explican el porqué.

## 0. Urgente por las reglas oficiales (ver `REGLAS_OFICIALES.md`)

| Prioridad | Qué | Plazo |
|---|---|---|
| 1 | **Pedir los créditos de Kiro** (4000 por persona) con el formulario del sitio del concurso. Hace falta tu ID de usuario de Kiro o ID de cuenta de AWS. La revisión tarda hasta 48 horas hábiles | Pedirlos esta semana. Límite: 1-dic, 12:00 PT (15:00 Ecuador) |
| 2 | **Conseguir un tercer dispositivo Android** prestado (teléfono viejo o tableta con Google Play Services) | 27-nov |
| 3 | Decidir quién es el Representante del equipo y si hay más miembros (máximo 3) | Hoy |
| 4 | Definir si encajan los premios adicionales (estudiante, startup, Kiroween 2025) | Hoy |
| 5 | Planear el **blog** y el post **Social Blitz** (empiezan con `#KiroweenHackathon26`). Deben publicarse durante el período de presentación, es decir, antes del 4-dic | Borradores el 1-dic |

## A. Estado verificado del entorno

| Elemento | Estado |
|---|---|
| Android Studio | Instalado (`C:\Program Files\Android\Android Studio`) |
| JDK | JBR con OpenJDK 21 incluido. Sirve para Gradle |
| Android SDK | Presente. `platform-tools` con `adb`, plataformas 34 y 36.1, build-tools 34, 36.1 y 37 |
| `adb` | Existe pero **no está en el PATH** |
| `JAVA_HOME` | **No definido** |
| Teléfonos | Tienes **2 Android**. `adb devices` no lista ninguno todavía (falta cable y depuración USB). Para la prueba A→B→C y el video se necesita un **tercer dispositivo** |
| Git | Identidad configurada (Edison Gualle) |
| GitHub CLI | Sesión iniciada como `EdisonGualle`, con permisos `repo` y `workflow`. Puede crear el repositorio |
| Docker | Funciona |
| Equipo | 15,7 GB de RAM, 71,8 GB libres en C: |
| Repositorio git del proyecto | **No existe** |

Los emuladores existen, pero no sirven para probar Nearby entre dispositivos.

## B. Decisiones tuyas que bloquean el trabajo

| # | Decisión | Recomendación |
|---|---|---|
| 1 | Marca y versión de Android de cada uno de tus 2 teléfonos, y de dónde saldrá el tercero | Con 2 se puede desarrollar y hacer el spike. El tercero es para la prueba final y el video |
| 2 | ¿Cuántas personas trabajan? (hasta 3 según lo que leí, **[VERIFICAR]**) | |
| 3 | Licencia | Apache-2.0 (incluye cláusula de patentes) |
| 4 | Mejoras M1 a M8 de `REVISION_IDEA.md` | M1, M3 y M7 como P0; M2, M4 y M6 como P1 |
| 5 | Plan B de la demo (primer plano con botón "Sync now") | Aceptarlo |
| 6 | Modo simulación en la app | Incluirlo |
| 7 | Nombre del repositorio y visibilidad | `afterlight-rescue`, público desde el primer día. Un repositorio público es acción visible, por eso pido confirmación |
| 8 | Idioma de la interfaz | Inglés (jueces). Español como segunda lengua solo si sobra tiempo |
| 9 | Inyección de dependencias | Ver brecha E2 |
| 10 | Número de módulos Gradle | Ver brecha E3 |

## C. Acciones tuyas (no puedo hacerlas yo)

1. Pegar aquí las reglas y los criterios de evaluación de Devpost 2026 (la página devuelve 403 a mi herramienta).
2. Crear `.kiroignore` con el contenido de `KIRO_SETUP.md`, sección 6 (Kiro bloquea que el agente lo cree).
3. Revisar o crear las reglas de `permissions.yaml` del workspace (misma sección).
4. Abrir el IDE y comprobar que aparecen Specs, Steering, Hooks y el agente `safety-reviewer`.
5. En cada teléfono: activar opciones de desarrollador y depuración USB, y conectar con cable para que `adb devices` los liste.
6. Ejecutar Analyze Requirements en los cuatro specs desde el IDE.

## D. Acciones mías, listas para ejecutar cuando lo apruebes

Orden, con la puerta de salida de cada una:

| Paso | Qué | Verificación |
|---|---|---|
| 1 | Definir `JAVA_HOME` y añadir `platform-tools` al PATH del usuario | `java -version` y `adb version` funcionan en terminal nueva |
| 2 | `git init`, `.gitignore` (sin ignorar `.kiro/`), `LICENSE`, `README.md` base en inglés | `git status` limpio; `.kiro/` aparece como rastreado |
| 3 | Primer commit y creación del repositorio en GitHub | Repositorio visible y con `.kiro/` |
| 4 | Actualizar los cuatro specs con las mejoras aprobadas | Diff revisado por ti |
| 5 | Spec `transport-spike` (Design-First) | `design.md` y `tasks.md` aprobados |
| 6 | Crear el proyecto Android (Gradle, catálogo de versiones, módulos aprobados) | `gradlew test` y `assembleDebug` pasan |
| 7 | Spike de Nearby con 2 teléfonos | Mensaje recibido sin Internet, pantalla bloqueada |
| 8 | Instalar las skills oficiales de Android | Visibles en el panel de skills |
| 9 | Workflow de CI en GitHub Actions | Insignia verde |
| 10 | Diseño de pantallas P0 en Pencil | Archivo `.pen` revisado por ti |

## E. Brechas nuevas que no había cubierto

**E1. Autenticidad del uso de Kiro.** Los `design.md` y `tasks.md` deben generarse con el flujo de specs del IDE y quedar con tus comentarios de revisión. Un spec escrito entero a mano pierde valor como evidencia. Los `requirements.md` actuales son un borrador inicial; conviene regenerarlos o refinarlos desde el IDE con Analyze Requirements y dejar capturas.

**E2. Hilt puede ser un riesgo de tiempo.** Hilt con KSP en varios módulos añade fricción de compilación y errores crípticos. Con 11 días, recomiendo **inyección manual por constructor con un contenedor simple** (`AppContainer`). Es más fácil de probar y de explicar. Hay que cambiar `tech.md` y `structure.md` si se acepta.

**E3. Demasiados módulos Gradle.** El plan define unos 15. Cada módulo cuesta configuración y tiempo de compilación. Recomiendo para el MVP:
- Módulos JVM puros (los que alimentan los hooks): `:core:protocol`, `:core:mesh`, `:core:domain`.
- Todo lo de Android en `:app`, organizado por paquetes (`security`, `database`, `network`, `feature.*`).
- Dividir en módulos solo si sobra tiempo. El valor para los jueces está en la separación de lógica pura y plataforma, no en el número de módulos.
Habría que ajustar `structure.md` y el hook `jvm-tests-on-core-change` (hoy referencia `:feature:lifesignal`; la lógica de LifeSignal pasaría a `:core:domain`).

**E4. Distribución del APK.** Un APK de GitHub Releases pide "instalar apps desconocidas" y puede mostrar avisos de Play Protect. Documentarlo en el README con capturas. Firmar el release con una clave propia guardada fuera del repositorio.

**E5. Pérdida de claves.** Reinstalar la app borra la identidad. Documentarlo. No añadir copia de seguridad (sería un riesgo de seguridad).

**E6. Datos personales.** El SOS contiene ubicación y contacto. Ecuador tiene una ley de protección de datos personales **[VERIFICAR]**. Para el prototipo basta con: consentimiento explícito, cifrado, borrado local y una nota en `docs/limitations.md`. No es asesoría legal.

**E7. Logística del video.** Los tres teléfonos hay que filmarlos físicamente. Grabar pantallas con `adb shell screenrecord` o `scrcpy` exige cable USB y no modifica el escenario sin red, pero limita el movimiento. Planear una toma con cámara y capturas de pantalla aparte. Considerar un trípode. Las grabaciones por `screenrecord` tienen límite de duración por archivo.

**E8. Identidad del proyecto.** Falta nombre final de la app, ícono, paleta de colores y `applicationId`. Se define junto al diseño en Pencil. El paquete `app.afterlight` ya está en `structure.md`; cambiarlo luego es costoso.

**E9. Respaldo.** Subir a GitHub cada día. Un disco fallando el 3-dic cuesta el proyecto.

**E10. Versión de dependencias.** Antes de crear `libs.versions.toml`, consultar la última versión estable de cada librería. Ninguna versión debe escribirse de memoria (regla de `tech.md`).

## F. Las próximas 48 horas

| Cuándo | Tú | Yo |
|---|---|---|
| Hoy | Responder la sección B. Conectar los teléfonos. Crear `.kiroignore`. Pegar las reglas de Devpost | Pasos 1 a 3 de la sección D |
| 24-nov | Revisar los specs actualizados y correr Analyze Requirements | Pasos 4 a 6 |
| 25-nov | Probar el spike con los teléfonos y registrar resultados | Paso 7 y el plan B según el resultado |

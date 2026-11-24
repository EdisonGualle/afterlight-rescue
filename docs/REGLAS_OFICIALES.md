# Reglas oficiales de Kiroween 2026: resumen y cumplimiento

Fuente: reglas oficiales pegadas por el equipo el 23-nov-2026. Este resumen es una lectura de trabajo, no asesoría legal. Si algo no coincide con el texto oficial, manda el texto oficial.

## 1. Fechas (con hora de Ecuador)

Ecuador continental es UTC-5 todo el año. En diciembre, la hora del Pacífico es UTC-8 (PST). La diferencia es de 3 horas.

| Hito | Hora oficial (PT) | Hora de Ecuador |
|---|---|---|
| Inicio del período de presentación | 30-oct-2026, 9:00 | 30-oct, 12:00 |
| **Último día para solicitar créditos Kiro** | **1-dic-2026, 12:00** | **1-dic, 15:00** |
| Último día para canjear los créditos | 4-dic-2026 | 4-dic |
| **Cierre de presentaciones** | **4-dic-2026, 14:00** | **4-dic, 17:00** |
| Período de evaluación | 16-dic-2026 a 29-ene-2027 | |
| Anuncio de ganadores (aprox.) | 3-feb-2027 | |

Reglas: no hay prórrogas ni envíos tardíos. Tras el cierre no se puede modificar la propuesta. El proyecto debe seguir disponible, gratis y sin restricciones, **hasta que termine el período de evaluación (29-ene-2027)**. Esto implica no borrar el repositorio ni el APK, y no romper los enlaces.

La propuesta del 17-nov ya decía 17:00 de Ecuador. Coincide.

## 2. Elegibilidad

- Mayores de edad donde residan, solos o en equipos de **hasta 3 personas**. Una persona puede estar en varios equipos.
- Un equipo designa a un **Representante** que presenta la propuesta. Hay que decidir quién es.
- Ecuador no figura entre los países excluidos. La lista incluye otros países y "cualquier otro sujeto a sanciones integrales de EE. UU.".
- Quedan excluidos empleados de AWS/Devpost y sus familiares, y jueces.
- **[VERIFICAR]** que la disponibilidad de Kiro y de sus modelos en Ecuador sea suficiente. Las reglas dicen que cada participante es responsable de las restricciones regionales.

## 3. Créditos de Kiro (acción urgente)

- Cada persona elegible puede recibir **4000 créditos Kiro**, una sola vez.
- Se piden con el Formulario de Solicitud de Créditos del sitio del concurso. Hace falta el **ID de usuario de Kiro** o el **ID de cuenta de AWS** asociado a Kiro.
- Plazo: 1-dic, 12:00 PT. La revisión tarda hasta 48 horas hábiles. **Pedirlos esta semana.**
- Los códigos deben canjearse antes del 4-dic. Los canjeados caducan el 31-dic-2026, 23:59 PT.
- Un ID incorrecto puede hacer que se rechace la solicitud. Cada miembro del equipo lo pide por separado.

## 4. Qué se debe crear

- Una aplicación de software funcional creada **con Kiro** (IDE, CLI, Web y/o Crew). "El uso insuficiente de Kiro conllevará la descalificación."
- Categoría: **Frankenstein** (quimera de tecnologías aparentemente incompatibles). Hay que indicar la categoría en el envío. Las otras son Resurrection, Skeleton Crew y Costume Contest.
- Debe instalarse y ejecutarse de forma consistente en su plataforma y **funcionar tal como se muestra en el video**.
- **Solo proyectos nuevos**: creados después del 30-oct-2026. Se pueden usar frameworks, bibliotecas y plantillas estándar, pero hay que **declarar cualquier otro código o trabajo previo**.
- SDK, API o datos de terceros: hay que tener derecho a usarlos según sus términos y licencias.
- Ningún proyecto debe haber recibido apoyo financiero o preferencial del patrocinador o administrador.

## 5. Requisitos de envío (lista de control)

| # | Requisito | Cómo lo cumplimos |
|---|---|---|
| 1 | Proyecto creado con Kiro | Specs, steering, hooks, agente, PBT. Evidencia en `docs/kiro-workflow.md` |
| 2 | URL de la aplicación funcional | APK en GitHub Releases, con instrucciones. Credenciales: no aplican |
| 3 | Descripción de texto de funciones | Borrador listo el 1-dic |
| 4 | Video de demostración < 3 min | Ver sección 6 |
| 5 | Repositorio **GitHub** público (no GitLab ni Bitbucket) | `EdisonGualle/afterlight-rescue` (a confirmar) |
| 6 | Todo el código, recursos e instrucciones | README con pasos de compilación e instalación |
| 7 | Licencia de código abierto **visible en la sección "About"** del repositorio | Archivo `LICENSE` con texto estándar para que GitHub lo detecte |
| 8 | `/.kiro` en la raíz y **no** en `.gitignore` | Ya cumplido en estructura; verificar tras `git init` |
| 9 | Indicar categoría y categoría adicional | Frankenstein; adicionales en sección 8 |
| 10 | **Informe de uso de Kiro** | Ver sección 7 |
| 11 | Materiales en inglés (o con traducción) | Video con subtítulos en inglés, README, descripción en inglés |

El jurado "no está obligado a probar el proyecto" y puede evaluar solo con descripción, imágenes y video. Por eso el video y las capturas son el material principal.

## 6. Reglas del video

- Menos de 3 minutos. Los jueces no tienen que ver más.
- Subido a **YouTube** y **público**. El enlace va en el formulario.
- **Debe mostrar el proyecto funcionando en el dispositivo para el que fue diseñado**: teléfonos Android reales.
- **Sin marcas registradas de terceros ni música con derechos de autor**, salvo permiso. Evitar logotipos de Google, Android u otras apps en pantalla, y no mostrar otras apps de mensajería. Usar sin música, o música con licencia libre que se pueda acreditar.

## 7. Informe de uso de Kiro (pregunta por pregunta)

Debe mostrar "conocimiento avanzado". Estas son las preguntas oficiales y el plan para responderlas con evidencia real.

| Pregunta oficial | Qué haremos | Evidencia |
|---|---|---|
| ¿IDE, CLI, Web o Crew? ¿En qué se diferenciaban? | IDE como herramienta principal. **Probar el CLI** en una tarea corta (por ejemplo, ejecutar el revisor o una tarea de spec sin interfaz) y comparar. Web y Crew solo si hay tiempo; no son necesarios | Notas en `kiro-workflow.md` |
| Agentes personalizados | `safety-reviewer` de solo lectura, invocado como subagente. Probar en IDE y en CLI | Informes del revisor, capturas |
| Ganchos | 3 hooks. Registrar un caso real en que atraparon un problema | Commit y captura |
| Desarrollo basado en especificaciones y comparación con vibe coding | Specs completos. **Experimento:** implementar una pieza pequeña (por ejemplo, la validación de mensajes) con vibe coding y otra con spec, y comparar defectos, tiempo y pruebas | Tabla comparativa |
| Documentos de dirección (steering) | 7 archivos. Indicar cuál tuvo más efecto (probable: seguridad clínica) | Ejemplo de respuesta corregida por steering |
| MCP | Pencil para diseño, codegraph para navegación. Explicar qué habría sido más difícil sin ellos | Capturas del diseño en Pencil |
| Pruebas basadas en propiedades | Propiedades de idempotencia, límite de saltos, caducidad, convergencia, firma alterada. Registrar si alguna encontró un fallo real | Contraejemplos reducidos (shrinking) |
| Kiro Powers | **Ver sección 7.1** | |

### 7.1 Decisión sobre Powers (corrige una recomendación anterior)
Dije que no usaría Powers. El informe oficial los pregunta y el criterio de implementación premia variedad y experimentos. Revisé el registro: no hay ningún power para Android, Nearby, Health Connect ni Tink. Los de terceros (BrowserStack, Qodo, GitWarren, Mintlify, etc.) no resuelven un problema que tengamos, y cada uno es código externo con acceso a tu entorno.

Propuesta honesta:
1. **Crear un power propio, solo de skills,** que empaquete lo que ya vamos a necesitar: la skill `nearby-connections-android` verificada contra la documentación oficial y las skills oficiales de Android seleccionadas. Estructura: `plugin.json` más `skills/`. Está documentado en [crear powers](https://kiro.dev/docs/powers/create/). Se importa desde "Add Custom Power → Import from folder".
2. **Evaluar** uno externo solo si se justifica (por ejemplo, GitWarren para revisión local de código, tras leer su contenido), y reportar el resultado aunque sea "no aportó".
3. Informar con franqueza qué se probó y qué no.

Esto es una decisión tuya. Si no hay tiempo, se responde esa pregunta del informe con lo que se evaluó y por qué no se adoptó.

## 8. Criterios de evaluación y cómo los trabajamos

**Etapa 1 (aprobado/reprobado):** que el proyecto encaje en el tema y use razonablemente Kiro.

**Etapa 2 (5 criterios, 20 % cada uno, 10 puntos):**

| Criterio | Lo que preguntan | Qué haremos |
|---|---|---|
| Impacto potencial | ¿Problema real, público real, útil, intuitivo y accesible? ¿Alguien lo usaría? | Escenarios claros, accesibilidad visible, limitaciones honestas, tabla "alternativas" |
| Implementación tecnológica | ¿Uso minucioso y hábil de Kiro? ¿Estrategia pensada? ¿Varias herramientas? ¿Se hicieron **experimentos**? | Sección 7. Los experimentos son un criterio explícito |
| Diseño | ¿Experiencia completa y coherente, no solo prueba de concepto? ¿Pulido e intencional? | Diseño en Pencil, onboarding, estados vacíos y de error, radar, accesibilidad |
| Innovación / idea | ¿Creativo, novedoso, diferente? ¿Combina tecnologías de forma única? | Radar sin mapa, ACK como vacuna, incertidumbre honesta, salto por QR |
| Presentación | ¿El video muestra el funcionamiento de principio a fin? ¿Dice qué problema, para quién y por qué importa? ¿Memorable? | Guion de 3 minutos, ensayado, con subtítulos |

El diseño y la presentación pesan tanto como la parte técnica. Un motor mesh excelente con una interfaz mediocre pierde el 40 % de los puntos.

## 9. Premios adicionales alcanzables

| Premio | Requisito | Esfuerzo | Valor |
|---|---|---|---|
| **Mejor blog** (hasta 100 premios) | Entrada pública sobre Kiro y el proyecto, publicada **durante el período de presentación**, que mencione que se escribe para Kiroween 2026. Poner la URL | Bajo | **Alto: son 100 premios** |
| **Social Blitz** (5 premios) | Publicación en una red social que **empiece con `#KiroweenHackathon26`**, con lo que más te gusta de Kiro y cómo cambió tu forma de desarrollar. Se valora contenido original y no generado por IA, y recursos gráficos | Bajo | Medio |
| **Mejor demo** | Mejor puntuación en Presentación dentro del 10 % superior general | Incluido | Alto |
| Mejor proyecto estudiantil | **Todos** los miembros deben ser estudiantes; pueden pedir comprobante de matrícula | Pregunta abierta | |
| Mejor proyecto de startup | Ser fundador/a y dar LinkedIn y sitio de la startup | Pregunta abierta | |
| Mejor fantasma pasado | Haber participado en Kiroween 2025 | Pregunta abierta | |
| Mejor aplicación de Kiro Crew | Es para apps hechas con Crew | No aplica | |

Regla de oro del blog y del post: escribirlos con voz propia y con hechos reales del proyecto. Se juzga la originalidad frente a texto generado por IA.

## 10. Riesgos de descalificación

| Riesgo | Prevención |
|---|---|
| `.kiro/` ignorado o ausente | Verificar con `git check-ignore -v .kiro` antes de enviar |
| Licencia no visible en "About" | Usar el texto estándar y comprobar la página del repositorio |
| Código previo al 30-oct sin declarar | Todo se escribe desde cero. Declarar dependencias en el README |
| Video con marcas o música protegida | Revisar cada toma. Sin música o con licencia libre acreditada |
| Video sin dispositivos reales | Grabar con teléfonos físicos y mostrar el modo avión |
| Uso insuficiente de Kiro | Sección 7 y registro continuo |
| Enlace roto durante la evaluación | No borrar ni mover nada hasta el 29-ene-2027. Crear la etiqueta `v1.0-kiroween` y no tocarla |
| Cambios tras el cierre | Después del 4-dic no se puede editar la propuesta. Enviar con margen |
| Alegar algo no cierto (ej. cobertura, entrega garantizada) | Limitaciones honestas, estados de entrega fieles |
| Datos personales o secretos en el repositorio | `.kiroignore`, guardrails, revisión antes de publicar |

## 11. Impacto en el plan: solo hay 2 teléfonos

La prueba decisiva y el video necesitan tres dispositivos físicos. Con dos:

| Fase | ¿Alcanzan 2? | Nota |
|---|---|---|
| Spike del transporte (A↔B) | Sí | Es lo primero y lo más importante |
| Desarrollo del motor mesh | Sí | Se prueba con el transporte simulado y con pruebas de propiedades |
| Benchmarks de alcance, latencia y batería entre dos nodos | Sí | |
| Prueba A→B→C con A fuera del alcance de C | **No** | Necesita un tercer dispositivo físico |
| Video con el flujo completo | **No** | La regla exige mostrar el proyecto funcionando en el dispositivo real |

Opciones, de mejor a peor:
1. **Conseguir un tercer dispositivo Android prestado** (teléfono viejo o tableta con Google Play Services) para las pruebas finales y el video. Es lo más barato y no exige comprar nada. Fecha límite para tenerlo: 27-nov.
2. Si no se logra: video con dos teléfonos reales para A→B y la parte multi-salto en el **modo simulación**, rotulado en pantalla como "Simulation". Es honesto, pero menos convincente en Presentación y en Impacto.
3. No presentar como real una demo de tres nodos que no existe. Va contra las reglas y contra el steering de honestidad.

Un emulador de Android no sirve como tercer nodo: no comunica por Bluetooth ni Wi-Fi con teléfonos reales.

## 12. Preguntas abiertas para el equipo

1. ¿Quiénes son los miembros y quién es el Representante?
2. ¿Todos son estudiantes? ¿Alguien participó en Kiroween 2025? ¿Es una startup?
3. ¿Se puede conseguir un tercer dispositivo Android antes del 27-nov?
4. ¿Cada miembro tiene su ID de usuario de Kiro (o ID de cuenta de AWS) para pedir los créditos?
5. ¿Se crea el power propio de skills (sección 7.1)?
6. ¿Dónde se publicará el blog (dev.to, Medium, otro) y en qué red el Social Blitz?

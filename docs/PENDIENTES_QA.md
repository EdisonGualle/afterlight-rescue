# Pendientes después de las pruebas de QA (02/12/2026)

Este documento lista lo que quedó pendiente después de la revisión de QA.

- Rama: `fix/pre-demo-hardening`, creada desde `main` en `84a84e8`.
- Resultados de las pruebas y cómo repetirlas: [`scripts/qa/README.md`](../scripts/qa/README.md).
- Complementa a [`PENDIENTES.md`](PENDIENTES.md), que es del 23/11 y en parte está desactualizado.

Los números de línea marcados con `~` son aproximados.

## Cómo seguir en otra laptop

```powershell
git clone https://github.com/EdisonGualle/afterlight-rescue.git
cd afterlight-rescue
git switch fix/pre-demo-hardening
.\scripts\up.ps1
```

- `docker/.env` no está en git porque tiene los secretos. En una laptop nueva, `up.ps1` genera otro y la base empieza vacía.
- Hace falta un JDK 21 en `JAVA_HOME`. El backend no compila con Java 11 ni 17.
- Gradle descarga solo Android SDK Platform 37.1 la primera vez.

## Estado de esta rama (actualizado el 02/12/2026)

| Commit | Contenido | Estado |
|---|---|---|
| `772d7a3 chore(wip): ...` y `4d74240 test(backend): ...` | T1: `RejectedRequestAdvice.kt`, sus tests y una línea en `backend/README.md`. El segundo commit corrige la expectativa de un caso del test. | **Verificado.** `:backend:integrationTest` 35/35. `api-checks.ps1` contra el stack reconstruido: G1 y G2 PASS, 34 PASS, 0 FAIL, 6 RISK, 1 INFO. |
| `c503cb7 docs: ...` | `scripts/qa/` y este documento. | Listo. |
| `acc97f4 fix(app): ...` | T2, T3 y T5 en la app. | **Verificado:** `./gradlew test` 141/141 y `:app:lintDebug` con 0 errores (48 warnings, como antes). En el emulador Pixel 7, API 34: `connectedDebugAndroidTest` 15/15 (la prueba del reloj falló una vez con el equipo sin memoria y pasó al repetirla sola), y con R8 (`-Pafterlight.testRelease=true`, sin script extra) 0 fallos y 2 omitidas que solo corren en debug. |
| `796478f fix(dashboard): ...` | T4. | **Verificado:** los integration tests y el stack reconstruido muestran `provider=log`, `notificationsReachPeople=false` y los textos nuevos. |

## Antes del demo, en este orden

> T1 a T5 están hechos en esta rama. Cada tarea conserva su descripción original y una línea **Hecho** que dice cómo quedó.

1. **T1. Sacar los datos personales de los logs del backend** (api-checks G1 y G2).
   - El problema: Spring escribe en el log, en nivel WARN, el nombre y el teléfono rechazados de un registro inválido. Con un `encryptedPayload` gigante copia el payload entero. Esto contradice la spec `security-privacy` R8.2.
   - **Hecho.** Verificado con `:backend:integrationTest` y `api-checks.ps1` (G1 y G2 PASS).
2. **T2. Resolver los 2 errores de lint y no ocultar la pregunta "Are you OK?".**
   - `app/src/main/kotlin/app/afterlight/rescue/notify/Receivers.kt:67` y `:83` llaman a `notify()` sin revisar el permiso. Por eso `:app:lintDebug` falla.
   - Si el usuario negó las notificaciones, la pregunta no aparece, pero el SOS automático igual sale a los 120 s (`MeshRuntime.kt` ~368). Eso es una falsa alarma.
   - El arreglo: revisar el permiso antes de `notify()`, no dejar activar el monitoreo del reloj sin el permiso de notificaciones, y explicar el motivo en ese panel.
   - **Hecho.** Sin notificaciones, el bucle no pregunta, no cuenta y nunca manda un SOS automático; además olvida una pregunta abierta, para que un tick posterior no dispare por una pregunta que nadie vio. Tiene una prueba de propiedades. El interruptor del reloj pide el permiso y explica el motivo. Lint: 0 errores.
3. **T3. Pasar a la app las reglas de R8 que solo usan los tests.**
   - Copiar el contenido de `scripts/qa/r8-extra-keep.pro` a `app/proguard-test-release.pro`. Después tiene que pasar `.\gradlew.bat '-Pafterlight.testRelease=true' :app:connectedAndroidTest --no-configuration-cache` sin el init script.
   - Opcional: firmar el release con `keystore.properties`, que ya está en `.gitignore`, para entregar un APK firmado a los jueces.
   - Ojo: el release no acepta HTTP (`app/src/main/res/xml/network_security_config.xml`), así que no se conecta al stack local sin HTTPS.
   - **Hecho.** Las reglas están en `app/proguard-test-release.pro` y se borraron los archivos temporales de `scripts/qa/`. El release se firma con `keystore.properties` (ignorado por git) si existe. La clave está fuera del repo, en `%USERPROFILE%\.afterlight\afterlight-release.jks`: hay que respaldarla junto con `keystore.properties`. `.\gradlew.bat '-Pafterlight.minify=true' :app:assembleRelease` genera un APK de 2,22 MB firmado con esa clave (verificado con `apksigner`).
4. **T4. Poner textos honestos en el dashboard.**
   - Hoy dice "Notified", pero no hay proveedor de SMS: `LoggingNotificationDispatcher` solo escribe en el log (`NotificationService.kt` ~43-54).
   - También dice "Confirmed by a rescuer" con cualquier ACK, aunque el firmante no esté verificado (`DashboardApi.kt` ~55-56 y ~87).
   - El arreglo:
     - Que el resumen informe el proveedor de notificaciones.
     - Cambiar "Notified" por "Prepared, log only (no SMS provider)".
     - Mostrar "ACK received (signer not verified)" y "Sightings (unverified)".
     - Los textos están en `docker/dashboard/index.html` (~27-28) y `docker/dashboard/app.js` (~37, ~63).
   - **Hecho.** El resumen trae `notificationProvider` y `notificationsReachPeople`. Con el proveedor de log el panel dice "Prepared, log only (no SMS provider)" y avisa que nadie es contactado.
5. **T5. Poner la última posición conocida en el SMS a la familia.**
   - La plantilla (`app/src/main/res/values/strings.xml` ~134) avisa que hay un SOS, pero no dice dónde.
   - El SMS debe llevar la posición con su precisión, fuente y hora de medición, o decir que no hay posición conocida.
   - Los decimales deben salir iguales en cualquier idioma del teléfono.
   - Un solo armador de mensajes para el SMS automático y el manual, con test JVM.
   - Avisarlo en la pantalla Setup.
   - **Hecho.** `FamilySms` arma los dos SMS. Los tests leen las plantillas reales de `strings.xml` y prueban 5 idiomas del teléfono. No se probó un envío real: hace falta una SIM.

## Después del demo

### Backend y seguridad

- **Verificar quién firma los ACK y los avistamientos.**
  - Hoy cualquier clave puede marcar un SOS como confirmado (`DashboardApi.kt` ~55-56, `core/protocol/.../EnvelopeValidator.kt` ~59-61). Esto contradice la spec `security-privacy` R4.3.
  - Hay que compararlos con las claves registradas de rescatistas y nodos fijos.
- **Límites de abuso** (api-checks B11, F1, F2 y D8):
  - rate limit por IP y por clave,
  - tope de tamaño del body,
  - tope de mensajes guardados por clave,
  - bloqueo tras varios tokens del dashboard incorrectos.
- **TLS.**
  - Poner un proxy con TLS como única entrada y dejar de publicar el puerto 8180 (D5).
  - Con `BACKEND_BIND=0.0.0.0`, la API del dashboard y el actuator quedan expuestos en la red local por HTTP sin cifrar.
- **Notificaciones confiables** (`NotificationService.kt` ~112-126):
  - Hoy, si algo falla después de reservar la notificación, la fila queda en PENDING para siempre. Hay que capturar cualquier excepción.
  - Reintentar las FAILED con espera creciente.
  - Usar un estado propio para "solo log".
  - Contratar un proveedor real de SMS, con topes diarios por número y globales. Como el registro es abierto, sin topes alguien podría disparar miles de SMS.
- **Kafka.**
  - Agregar un volumen y `KAFKA_LOG_DIRS`: hoy su estado se pierde con `docker compose down`, que es lo que corre `up.ps1 -Down`.
  - Agregar un consumidor para `afterlight.envelopes.accepted.DLT`, que hoy nadie lee.
- **Relay del outbox** (`Outbox.kt` ~115-136):
  - El relay mantiene abierta la transacción mientras Kafka bloquea el envío (hasta 60 s por defecto).
  - Un evento que falla frena a todos los que vienen detrás.
- **Salud del backend.**
  - Que `readiness` incluya la base. Hoy Docker muestra el backend sano aunque la base esté caída.
  - Que las consultas del dashboard fallen rápido. Hoy tardan 14 s y devuelven 504.
- **Respaldos.**
  - `pg_dump` programado fuera del equipo.
  - Respaldar `CONTACTS_KEY`, que hoy solo existe en `docker/.env`.
  - Agregar un identificador de clave a los datos cifrados, para poder rotarla (`Secrets.kt` ~27).
- **Retención.** `users`, `contacts` y `sos_notifications` nunca se borran, y no hay endpoint para darse de baja.
- **Índices** en `envelopes.message_type` y `received_at`: el dashboard consulta esas columnas cada 5 s.
- **Métricas** de Prometheus para:
  - el backlog del outbox,
  - la DLT,
  - la antigüedad de PENDING y FAILED.

  Con alertas.

### Malla (`core/mesh`)

- **Deduplicar y confirmar por hash del contenido**, no solo por UUID. Hoy un nodo malicioso puede reusar el ID de un SOS real y bloquearlo (`MeshNode.kt` ~61 y ~101).
- **Autenticar los acuses de recibo** (`MeshNode.kt` ~133-140).
- **Medir los lotes en bytes y revisar el resultado de `sendPayload`.** Hoy se ignora (`MeshRuntime.kt` ~556), así que un lote demasiado grande para Nearby fallaría en silencio. El tope de Nearby hay que comprobarlo en un teléfono.
- **Poner un tope de conexiones y autenticarlas al aceptarlas** (`MeshRuntime.kt` ~791-792).
- **Revisar los límites de inundación.**
  - Usan nombres que elige el propio emisor.
  - Todos los SOS tienen prioridad HIGH, así que SOS falsos pueden desplazar a los reales.

### App

- **Mantener vivo el relay:**
  - `START_STICKY`,
  - arranque después de reiniciar el teléfono,
  - excepción de ahorro de batería,
  - revisar que Bluetooth y la ubicación estén encendidos,
  - reintentos con espera creciente (hoy son fijos: 30 s y 60 s).
- **Extender la vida del SOS.**
  - Renovarlo antes de que venza a las 24 h.
  - Mandar un último mensaje cuando queda poca batería.
- **Umbrales y cuenta regresiva por persona.** Hoy son fijos: 45 y 150 bpm, 120 s.
- **Vibración al tocar SOS** (`sos-management` R1.1 y `accessibility.md`).
- **Textos en español.** Hoy solo existe `values/strings.xml`, en inglés.
- **Validar la URL del servidor** y mostrar en pantalla los errores de subida.
- **Proteger el teléfono del rescatista.** Bloqueo de la app y una opción para quitar al rescatista emparejado.
- **Subir `targetSdk` a 37** cuando el onboarding maneje `ACCESS_LOCAL_NETWORK`.

### Producto y hackathon

- **Prueba con tres teléfonos (A→B→C) sin internet, con radios reales.** Anotar los resultados en `docs/battery-test-matrix.md`, que está vacío.
- **Evidencia de Kiro**, que vale el 20% de la nota:
  - `design.md` y `tasks.md` para las 5 specs de `.kiro/specs/`,
  - llenar `docs/kiro-workflow.md`, que está vacío,
  - corregir las rutas viejas en el steering (`structure.md`, `tech.md`, `accessibility.md`) y en el hook `jvm-tests-on-core-change.json`.
- **`docs/limitations.md`.** `product.md` lo menciona, pero el archivo no existe.
- **CI con GitHub Actions** para tests, tests de integración, lint y guardrails. Sumar Dependabot.
- **Ampliar los guardrails** para que `scripts/check-guardrails.ps1` también revise `backend/` y `docker/`.
- **Funciones sin construir:**
  - el radar del rescatista (`REVISION_IDEA.md` M1),
  - el buscador de señal BLE.

## Lo que no se puede probar sin hardware o cuentas

- La malla por Bluetooth y Wi-Fi Direct entre teléfonos reales.
- Los SMS y las llamadas desde el teléfono. Hace falta una SIM, y en las pruebas no se concedieron `SEND_SMS` ni `CALL_PHONE`.
- Un reloj real con Health Connect, el comportamiento en Doze y después de reiniciar el teléfono.
- El proveedor de SMS del servidor, que necesita una cuenta.

## Antes de grabar el video

1. **Limpiar los datos de prueba.** `.\scripts\up.ps1 -Down; docker volume rm afterlight_db-data; .\scripts\up.ps1` borra toda la base. En una laptop nueva no hace falta, porque la base ya empieza vacía.
2. **Ajustar la zona horaria del emulador** en Settings, System, Date & time. Estaba en UTC.
3. **Configurar la app.** Real, "I may need help (person)", Setup:
   - Servidor: `http://10.0.2.2:8180` en el emulador. En un teléfono físico, la IP de la PC con `BACKEND_BIND=0.0.0.0` (solo funciona con el build debug).
   - Un contacto con código de país, por ejemplo +593...
   - "Register my contacts with the server".
4. **Rescatista.** Sin un rescatista emparejado, la pantalla muestra "No rescuer paired".
5. **Qué no decir.** No digas que la familia recibe un SMS del servidor, porque solo se escribe en el log, ni que el dashboard verifica al rescatista.
6. **Una toma que queda bien en cámara:**
   1. Apagar Kafka.
   2. Mandar un SOS. "Events waiting for Kafka" sube a 1.
   3. Encender Kafka. El contador vuelve solo a 0.

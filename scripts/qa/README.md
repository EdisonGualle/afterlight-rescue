# Pruebas de QA

Estos son los scripts de verificación escritos durante la revisión del 30/11 al 02/12/2026, junto con sus resultados. Complementan los tests del proyecto (`./gradlew test` y los demás), no los reemplazan.

- Commit probado: `84a84e8` (`main`).
- Lo que quedó pendiente después de estas pruebas está en [`docs/PENDIENTES_QA.md`](../../docs/PENDIENTES_QA.md).

## Requisitos

- Windows con PowerShell 7 (`pwsh`). Los scripts usan `Invoke-WebRequest -SkipHttpErrorCheck`, que no existe en Windows PowerShell 5.1.
- Docker Desktop con el stack levantado (`.\scripts\up.ps1`).
- JDK 21 en `JAVA_HOME`. El backend compila con `jvmToolchain(21)`, así que un JDK 11 o 17 no alcanza.
- Android SDK en `ANDROID_HOME` (por defecto `%LOCALAPPDATA%\Android\Sdk`). Gradle descarga solo la plataforma 37.1.
- Para los scripts de la app, un emulador encendido. Se probó en un Pixel 3a con API 34 (Android 14).

## Tests del proyecto

Desde la raíz del repo:

```powershell
$env:JAVA_HOME = "C:\ruta\a\jdk-21"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat test                          # unitarios y de propiedades
.\gradlew.bat :backend:integrationTest      # PostgreSQL y Kafka reales con Testcontainers
.\gradlew.bat :backend:liveTest             # contra el stack de Docker levantado
.\gradlew.bat :app:connectedDebugAndroidTest --no-configuration-cache   # emulador o teléfono
```

En PowerShell, las propiedades que tienen un punto van entre comillas. Sin comillas, PowerShell corta el argumento en el punto y Gradle busca una tarea llamada `.testRelease`.

```powershell
.\gradlew.bat '-Pafterlight.testRelease=true' :app:connectedAndroidTest --no-configuration-cache
```

## Scripts

Ejecutalos desde la raíz del repo con `pwsh -File .\scripts\qa\<script>.ps1`. Las capturas de pantalla quedan en `%TEMP%\afterlight-qa`.

| Script | Qué hace | Efectos secundarios |
|---|---|---|
| `api-checks.ps1` | 41 chequeos de caja negra contra la API: validación, autenticación del dashboard, cabeceras, CORS, límites y datos personales en los logs. | Manda un body de 10 MB y 300 requests en paralelo. Deja líneas WARN en el log del backend. Escribe `%TEMP%\afterlight-api-checks.json`. |
| `db-outage.ps1` | Apaga PostgreSQL unos 45 s y mide cómo responde el backend y cómo se recupera. | **Detiene el contenedor `db`** y lo vuelve a encender. |
| `kafka-outage.ps1` | Apaga Kafka, sube un SOS con `liveTest`, enciende Kafka y espera que el outbox se vacíe. | **Detiene el contenedor `kafka`** y deja un SOS de prueba en la base. |
| `app-e2e.ps1` | Flujo del demo en el emulador. Elige el rol de persona y el servidor `http://10.0.2.2:8180`, registra un contacto, manda un SOS y espera la subida y la fila en el dashboard. | Reinstala el APK debug y **borra los datos de la app**. Registra un usuario con un número ficticio (+1 555-555-0123) y deja un SOS en el dashboard. |
| `release-smoke.ps1` | Instala la app minificada con R8, solo con las reglas del repo, y recorre por la UI la simulación, el SOS y el relay. | Firma con la clave debug local (`~\.android\debug.keystore`) y al final reinstala el APK debug con datos limpios. Antes hay que correr `.\gradlew.bat '-Pafterlight.minify=true' :app:assembleRelease`. |
| `ui-lib.ps1` | Funciones de adb y uiautomator que usan los dos scripts anteriores. | Ninguno. |
| `run-gradle.ps1` | Corre Gradle y guarda la salida en `%TEMP%\afterlight-<nombre>.log`. Por ejemplo: `.\scripts\qa\run-gradle.ps1 -Name unit -TaskLine "test"`. | Ninguno. |
| `r8-extra-keep.pro`, `r8-extra-keep.init.gradle` | Reglas que solo se aplican en los tests y hacen pasar los tests instrumentados con R8. Uso: `.\gradlew.bat '-Pafterlight.testRelease=true' --init-script scripts/qa/r8-extra-keep.init.gradle :app:connectedAndroidTest --no-configuration-cache` | Ninguno. |

Los scripts se copiaron al repo reemplazando las rutas absolutas de la PC de prueba por rutas relativas al repo. Se revisó su sintaxis, pero no se volvieron a ejecutar desde la nueva ubicación.

## Resultados (02/12/2026)

| Prueba | Resultado |
|---|---|
| `test` | 127/127: protocol 36, mesh 25, lifesignal 24, backend 20, app 13, crypto 9. |
| `:backend:integrationTest` | 11/11. |
| `:backend:liveTest` | 1/1. También pasa después de reiniciar la PC y con Kafka apagado. |
| `:app:connectedDebugAndroidTest` | 15/15. |
| Tests instrumentados con R8 (`-Pafterlight.testRelease=true`) | Con las reglas del repo fallan los 6 tests de UI de `AppFlowTest`, con `NoClassDefFoundError`. R8 elimina de la app clases que solo usa el arnés de tests de Compose: `HandlerCompat`, `MonotonicFrameClock$DefaultImpls` e `intSetOf`. Con `r8-extra-keep.pro` pasan 13 tests y se omiten 2, que solo corren en debug. |
| App minificada real (`release-smoke.ps1`) | 6/6, sin crashes. El APK pesa 2,19 MB, frente a 17,77 MB del debug. |
| Flujo del demo (`app-e2e.ps1`) | Registro `REGISTERED`. El SOS se guarda unos 10 s después del toque, contando la cuenta regresiva de 5 s. El servidor lo recibe 0,5 s después de crearse y aparece en el dashboard con la notificación `SENT`, que hoy solo se escribe en el log. |
| API (`api-checks.ps1`, 41 chequeos) | 32 PASS, 6 RISK, 2 FAIL, 1 INFO. El detalle está en la tabla siguiente. |
| Caída de PostgreSQL (`db-outage.ps1`) | Se recupera sola 11 ms después de que la base vuelve. Durante la caída, `/actuator/health` da 503 pero `readiness` sigue en 200, el dashboard tarda 14 s en responder 504 y Docker sigue mostrando el backend como sano. |
| Caída de Kafka (`kafka-outage.ps1`) | Las subidas y `liveTest` siguen funcionando con Kafka apagado. El evento esperó 8,9 s en el outbox y se publicó solo cuando Kafka volvió, según `outbox_events` en la base. |
| Reinicio del backend | Vuelve a estar sano en 12 s, con los datos intactos. |
| Guardrails (`scripts/check-guardrails.ps1`) | OK en app y core. El script no revisa `backend/`. Con las mismas reglas sobre el backend salieron 3 falsos positivos, porque esas líneas registran cantidades y no datos. |
| Lint de Android (`:app:lintDebug`) | **Falla** con 2 errores y 48 warnings. Los errores son `MissingPermission` en `app/.../notify/Receivers.kt:67` y `:83`. |

### Hallazgos de `api-checks.ps1`

| Id | Estado | Hallazgo |
|---|---|---|
| G1 | FAIL | El log del backend guarda el nombre y el teléfono rechazados de un registro inválido. Los escribe `DefaultHandlerExceptionResolver` de Spring en nivel WARN. |
| G2 | FAIL | Un `encryptedPayload` demasiado grande se copia entero al log, en una línea de 23.098 caracteres. |
| B11 | RISK | No hay límite de tamaño de body: el backend procesa 10 MB antes de contestar 400. |
| D5 | RISK | La API del dashboard también responde en el puerto 8180, sin pasar por nginx. |
| D8 | RISK | 50 tokens incorrectos seguidos dan 401 y nunca bloqueo ni 429. |
| E4 | RISK | Faltan `Permissions-Policy` y HSTS. HSTS requiere TLS primero. |
| F1 | RISK | 300 subidas en paralelo, sin un solo 429. |
| F2 | RISK | 100 challenges seguidos, sin un solo 429. |
| D4 | INFO | El token del dashboard se acepta sin el prefijo `Bearer `. |

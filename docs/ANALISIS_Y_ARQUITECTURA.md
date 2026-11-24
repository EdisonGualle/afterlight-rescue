# AFTERLIGHT RESCUE — Análisis completo y arquitectura técnica

Versión 1.0 · Base: propuesta del 17-nov-2026 + plan de implementación del 23-nov-2026.
Idioma del documento: español. README, UI de la app y Devpost: inglés.

> Convención: **[DECISIÓN]** = ya tomada. **[VERIFICAR]** = dato que debe confirmarse en la documentación oficial o en hardware real antes de depender de él. **[SUPUESTO]** = asumido por falta de información.

---

## 0. Estado real del entorno (comprobado el 23-nov)

| Elemento | Estado | Consecuencia |
|---|---|---|
| Workspace `kiro/` | Vacío (sin git, sin `.kiro/`) | Hay que crear repo, specs, steering y hooks desde cero |
| Docker 29.9.3 + Compose 5.7.0 | Funciona | Se usa para backend opcional, CI local y herramientas. **No** sirve para probar Nearby/Bluetooth |
| PHP 8.2.12, Composer 2.8.10, Node 22.18 | Instalados | Suficiente para Laravel (dentro de Docker conviene PHP 8.3/8.4) y React |
| Android SDK | Existe en `%LOCALAPPDATA%\Android\Sdk` | Android Studio ya instalado o SDK presente |
| `java` en PATH | **No** | Usar el JDK incluido en Android Studio (JBR) vía `JAVA_HOME`, ver sección 14 |
| `adb` en PATH | **No** | Añadir `platform-tools` al PATH |
| Teléfonos físicos | **[VERIFICAR]** cuántos hay (se necesitan 3) | Sin 3 equipos reales no hay prueba decisiva |

Qué puede y qué no puede hacer Docker en este proyecto:

- Puede: backend Laravel, PostgreSQL/PostGIS, Redis, Reverb, panel React, y compilar el APK en CI/local con una imagen de Android.
- No puede: emular Nearby Connections, BLE ni Wi-Fi Direct. Eso solo se prueba en teléfonos reales con Google Play Services.
- Conclusión: Docker es útil para la fase P2 (sincronización a servidor) y para builds reproducibles. No reduce el riesgo principal del proyecto.

---

## 1. Objetivo, alcance y no-objetivos

### 1.1 Objetivo
Transportar una solicitud de auxilio entre teléfonos Android cercanos sin Internet, almacenándola y reenviándola (store-carry-forward) hasta que llegue a un nodo rescatista, con confirmación de recepción y señales de bienestar no concluyentes.

### 1.2 Prueba decisiva (criterio de éxito del MVP)
1. Tres teléfonos Android, sin datos móviles ni Wi-Fi a Internet.
2. A crea un SOS. Estado en A: `GUARDADA`.
3. B entra en alcance de A, lo recibe y lo guarda. Estado en A: `RECIBIDA_POR_NODO`.
4. A sale de alcance. Más tarde B entra en alcance de C (rescatista).
5. C muestra el SOS y emite un ACK firmado. El ACK viaja de vuelta (C→B→A cuando coincidan).
6. Estado en A: `RECIBIDA_POR_RESCATISTA`.
7. Segunda demostración: usuario sin respuesta + pasos posteriores = "actividad detectada; bienestar aún sin confirmar".

### 1.3 No-objetivos (no se prometen)
- No sustituye llamadas de emergencia ni el SOS nativo del sistema. No se intercepta el botón físico.
- No garantiza entrega ni cobertura bajo escombros.
- No diagnostica. Pasos o inmovilidad nunca implican "a salvo", "herido" o "fallecido".
- iOS, watchOS, anillos, Fitbit, LoRa y servidor central: fuera del MVP.

---

## 2. Requisitos

### 2.1 Funcionales (resumen, el detalle va en `.kiro/specs/*/requirements.md`)

| ID | Requisito | Prioridad |
|---|---|---|
| RF-01 | Crear SOS desde un botón de la app, guardado local inmediato aunque no haya red | P0 |
| RF-02 | Descubrir y conectar con nodos cercanos automáticamente en segundo plano | P0 |
| RF-03 | Intercambiar inventario de mensajes y transferir solo los faltantes | P0 |
| RF-04 | Deduplicar por ID, respetar caducidad y límite de saltos | P0 |
| RF-05 | Cifrar el contenido para el rescatista; los intermediarios no lo leen | P0 |
| RF-06 | Firmar mensajes y verificar firma antes de retransmitir | P0 |
| RF-07 | Modo rescatista: listar SOS, ver última ubicación, confirmar recepción | P0 |
| RF-08 | Estados de entrega: guardada, recibida por nodo, recibida por rescatista | P0 |
| RF-09 | Persistir todo tras cerrar la app y tras reinicio del teléfono | P0 |
| RF-10 | Emparejar rescatista y ciudadano por QR sin servidor | P0 |
| RF-11 | LifeSignal: "Estoy bien" / "Necesito ayuda" / "Después", con reglas deterministas | P1 |
| RF-12 | Leer pasos de Health Connect con consentimiento, guardando hora de medición y hora de llegada | P1 |
| RF-13 | Sincronizar alertas a servidor cuando vuelva Internet | P2 |
| RF-14 | Resumen de incidente con IA (solo con conectividad) | P2 |

### 2.2 No funcionales

| ID | Requisito | Medida |
|---|---|---|
| RNF-01 | Offline-first | Ninguna función P0 depende de red ni de servidor |
| RNF-02 | Privacidad | Intermediarios solo ven metadatos mínimos del sobre |
| RNF-03 | Batería | Duty cycle de descubrimiento, no escaneo continuo agresivo |
| RNF-04 | Robustez | Sobrevive a desconexiones, reinicio de proceso y reinicio del dispositivo |
| RNF-05 | Accesibilidad | Contraste alto, objetivos táctiles ≥ 48 dp, TalkBack, no depender solo del color |
| RNF-06 | Honestidad | La UI siempre muestra incertidumbre ("sin confirmar", "datos de hace X") |
| RNF-07 | Testeabilidad | El motor mesh se prueba en JVM sin hardware usando un transporte simulado |
| RNF-08 | Licencia | Open source visible (Apache-2.0 recomendada) |

---

## 3. Registro de decisiones de arquitectura (ADR resumido)

| # | Decisión | Alternativas | Razón | Riesgo / coste |
|---|---|---|---|---|
| ADR-01 | Android nativo (Kotlin + Compose) | Flutter, React Native | Acceso directo a Nearby, servicios, permisos, Health Connect | Solo Android |
| ADR-02 | Una sola app con roles | Tres apps | Menos código; cualquier nodo retransmite | Roles dentro de la misma UI |
| ADR-03 | Nearby Connections como transporte inicial | BLE propio, Wi-Fi Aware, Wi-Fi Direct | Abstrae BT/WiFi, rápido de integrar | Depende de Google Play Services; fiabilidad en segundo plano por medir |
| ADR-04 | Transporte detrás de una interfaz `MeshTransport` | Llamar a Nearby desde el motor | Permite fake en tests y LoRa futuro | Una capa más |
| ADR-05 | Store-carry-forward con intercambio de inventario (epidémico controlado) | Flooding ciego | Evita duplicados y tráfico inútil | Más lógica |
| ADR-06 | Cifrado híbrido HPKE al rescatista + firma Ed25519 | Cifrado simétrico compartido | El nodo intermedio no lee; autenticidad | Distribución de claves por QR |
| ADR-07 | Room (SQLite) como fuente de verdad local | DataStore, archivos | Consultas, índices, transacciones | Migraciones |
| ADR-08 | Reglas LifeSignal deterministas, sin IA en el camino crítico | Modelo ML | Predecible, auditable, offline | Menos "wow" |
| ADR-09 | Backend Laravel solo P2, en Docker | Backend desde el día 1 | Reduce riesgo; ya dominan Laravel | No cuenta para la demo mínima |
| ADR-10 | Monolito modular Gradle, no microservicios | Multi-repo | Simple para 11 días | Disciplina de dependencias |
| ADR-11 | Un único contrato de protocolo versionado, con vectores de prueba compartidos | Definir tipos en cada lado | Mismo formato en Android y backend | Mantener los vectores |
| ADR-12 | Serialización compacta para el sobre (CBOR o JSON) | JSON simple | **[VERIFICAR]** tamaño; JSON basta si cabe en el límite de payload | Ver 5.7 |

Nota sobre ADR-12: el documento propone JSON. Para firmar de forma estable hace falta una **forma canónica** (orden de campos y bytes fijos). Recomendación: firmar sobre los bytes exactos del bloque inmutable (ver 5.2), no sobre una re-serialización de JSON.

---

## 4. Arquitectura de la app Android

### 4.1 Capas

```
┌──────────────────────────────────────────────────────────────┐
│ PRESENTACIÓN  feature/*   (Compose + ViewModel + UiState)    │
├──────────────────────────────────────────────────────────────┤
│ DOMINIO       core/domain (modelos puros, casos de uso,      │
│               interfaces de repositorio y de transporte)    │
├──────────────────────────────────────────────────────────────┤
│ DATOS         core/database (Room)   core/security (Tink)    │
│               core/location  core/health                     │
├──────────────────────────────────────────────────────────────┤
│ TRANSPORTE    core/mesh (motor)  core/network (Nearby impl.) │
├──────────────────────────────────────────────────────────────┤
│ PLATAFORMA    app/ (Application, Hilt, Foreground Service,   │
│               permisos, manifest)                            │
└──────────────────────────────────────────────────────────────┘
```

Regla de dependencias: las capas superiores dependen de las inferiores a través de interfaces de `core/domain`. `core/domain` y `core/mesh` (el motor) son **Kotlin puro (JVM)** sin imports de Android, para poder probarlos con JUnit/Kotest sin dispositivo.

### 4.2 Módulos Gradle

```
afterlight-rescue/
├── app/                      # ensamblado, Hilt, manifest, servicio, navegación
├── core/
│   ├── domain/               # [JVM] modelos, casos de uso, puertos (interfaces)
│   ├── protocol/             # [JVM] sobre, tipos de mensaje, codec, vectores de prueba
│   ├── mesh/                 # [JVM] motor: inventario, deduplicación, TTL, cola, estados
│   ├── security/             # Tink HPKE/Ed25519, Android Keystore, emparejamiento QR
│   ├── database/             # Room, DAOs, entidades, migraciones
│   ├── network/              # NearbyMeshTransport (implementa MeshTransport)
│   ├── location/             # FusedLocation / LocationManager sin Internet
│   ├── health/               # Health Connect (Android)
│   └── designsystem/         # tema, componentes, accesibilidad
├── feature/
│   ├── onboarding/           # permisos, rol, emparejamiento QR
│   ├── sos/                  # botón SOS, estado de entrega
│   ├── lifesignal/           # chequeos de bienestar
│   ├── wearable/             # estado de datos de actividad
│   ├── rescue/               # panel rescatista
│   └── settings/             # rol, claves, limpieza de datos, modo demo
├── backend/                  # P2: Laravel (Docker), se crea solo si el mesh funciona
├── web/                      # P2: panel React
├── docker/                   # compose y Dockerfiles
├── docs/
├── .kiro/{specs,steering,hooks}
├── .github/workflows/
├── README.md  LICENSE
```

Diferencia respecto al plan: se añade `core/protocol` separado de `core/mesh`. Así el formato de mensajes se versiona y se prueba solo, y el backend puede reutilizar los mismos vectores de prueba.

### 4.3 Stack concreto
Todas las versiones se fijan en `gradle/libs.versions.toml` al crear el proyecto. **[VERIFICAR]** la última versión estable de cada una ese día; no copiar números de este documento.

| Área | Elección | Nota |
|---|---|---|
| Lenguaje | Kotlin (K2), JVM target 17 | |
| UI | Jetpack Compose + Material 3 | tema oscuro de alto contraste |
| Navegación | Navigation Compose | tipado con Kotlin Serialization |
| DI | Hilt | **[SUPUESTO]** se mantiene; si el tiempo aprieta, Koin o DI manual reduce fricción con KSP |
| Asincronía | Coroutines + Flow | `StateFlow` para UI |
| Persistencia | Room + KSP | exportar esquemas para migraciones |
| Transporte | Play Services Nearby (`play-services-nearby`) | |
| Cripto | Tink Android | HPKE y Ed25519 |
| Claves | Android Keystore | envolver el keyset de Tink |
| Serialización | kotlinx.serialization (JSON) | CBOR opcional |
| Ubicación | `play-services-location` (Fused) con respaldo `LocationManager` | **[VERIFICAR]** que Fused funcione sin Internet |
| Salud | `androidx.health.connect:connect-client` | |
| QR | ML Kit barcode scanning (o ZXing) + generador de QR | **[VERIFICAR]** que el escaneo no requiera descarga de modelo en línea; ZXing es 100 % offline |
| Tests | JUnit5/JUnit4, Kotest (property), Turbine, MockK, Robolectric | |
| Calidad | ktlint o Spotless, detekt, Android Lint | |
| minSdk / targetSdk | **[DECISIÓN pendiente]** minSdk 26 sugerido (Android 8); targetSdk el vigente exigido por Play | Health Connect y permisos Bluetooth modernos cambian por versión |

### 4.4 Patrón de presentación
MVVM con flujo unidireccional: `Intent/Event → ViewModel → UiState (StateFlow) → Composable`. Los ViewModels llaman casos de uso de `core/domain`. Ningún composable toca Room ni Nearby.

---

## 5. Protocolo y motor mesh (núcleo del proyecto)

### 5.1 Principios
1. Todo mensaje se **guarda primero** y se intenta enviar después.
2. El transporte es poco fiable: cualquier envío puede fallar a mitad.
3. Las operaciones son **idempotentes**: recibir dos veces el mismo mensaje no cambia nada.
4. Un nodo solo retransmite lo que verificó (firma válida, no caducado, no excedido).
5. El tamaño de lo que viaja es mínimo.

### 5.2 Sobre del mensaje (envelope)
Se separa en **bloque inmutable firmado** y **metadatos mutables no firmados**.

```
Envelope
├── header (inmutable, FIRMADO por el emisor)
│   ├── version        : 1
│   ├── id             : UUID v4 (o 128 bits aleatorios)
│   ├── type           : SOS | ACK | CHECKIN_REQUEST | CHECKIN_RESPONSE | ...
│   ├── originPseudonym: identificador efímero del emisor (rota)
│   ├── recipientKeyId : huella de la clave pública del destinatario (rescatista o grupo)
│   ├── createdAt      : epoch ms (reloj del emisor; ver 5.9)
│   ├── expiresAt      : epoch ms
│   ├── priority       : HIGH | NORMAL | LOW (declarada, no confiable)
│   ├── maxHops        : tope absoluto
│   ├── ackFor         : id del mensaje confirmado (solo en ACK)
│   └── senderSigKey   : clave pública de firma (o referencia) para verificar
├── encryptedPayload   : HPKE al destinatario (contiene ubicación, texto, datos personales)
├── signature          : Ed25519 sobre (header || encryptedPayload)
└── transit (mutable, NO firmado)
    └── hopCount       : se incrementa en cada salto
```

Correcciones al ejemplo del plan:
- `hopCount` no puede ir dentro de lo firmado (cambia en cada salto y rompería la firma). Vive en `transit`.
- `senderId` fijo es rastreable. Se sustituye por `originPseudonym` que rota (p. ej. derivado de una clave efímera por sesión o por hora).
- `maxHops` sí va firmado. Un nodo malicioso puede alterar `hopCount`, pero no ampliar `maxHops`. La caducidad (`expiresAt`) es la protección principal.
- La prioridad es declarativa: no se debe dar prioridad de red sin límites de tasa (ver 6.6).

Qué ve un nodo intermediario: `id`, `type`, `recipientKeyId`, tiempos, tamaño, `hopCount`. No ve ubicación, nombre ni mensaje.

### 5.3 Tipos de mensaje

| Tipo | Origen | Destino | Contenido cifrado |
|---|---|---|---|
| `SOS` | ciudadano | rescatista(s) | ubicación, nota, contacto, estado de batería |
| `ACK` | rescatista | emisor del SOS | `ackFor`, hora de recepción; firmado por el rescatista |
| `CHECKIN_REQUEST` | contacto autorizado | persona | pregunta de bienestar |
| `CHECKIN_RESPONSE` | persona | solicitante | `OK` / `HELP` / `LATER` + evidencia opcional |

El ACK es un mensaje normal que viaja por el mesh. Así se resuelve el estado `RECIBIDA_POR_RESCATISTA`. Un ACK se dirige a la clave del emisor del SOS (el SOS incluye una clave pública efímera de respuesta dentro del bloque cifrado, así el rescatista puede cifrar la respuesta).

### 5.4 Máquina de estados de un mensaje propio

```
CREADA ─► GUARDADA ─► RECIBIDA_POR_NODO ─► RECIBIDA_POR_RESCATISTA
              │              │
              └──────────────┴──► CADUCADA
```

- `GUARDADA`: persistida en Room.
- `RECIBIDA_POR_NODO`: otro dispositivo confirmó (a nivel de enlace) haber almacenado el mensaje. Es un acuse **local de salto**, no una garantía de entrega final.
- `RECIBIDA_POR_RESCATISTA`: llegó un ACK firmado por una clave de rescatista emparejada.
- `CADUCADA`: pasó `expiresAt`.

Nunca se muestra "entregada" sin ACK de rescatista.

### 5.5 Sincronización entre dos nodos al encontrarse

```
A (iniciador)                               B
   │── HELLO {versión, rol, capacidades} ──►│
   │◄── HELLO ─────────────────────────────│
   │── INVENTORY {lista de IDs + expiresAt}►│   (resumen: IDs no caducados, acotado)
   │◄── INVENTORY ─────────────────────────│
   │   cada lado calcula: lo que el otro no tiene
   │── WANT {ids} ─────────────────────────►│
   │◄── MESSAGES {envelopes} ──────────────│
   │── RECEIPT {ids almacenados} ──────────►│   (acuse de salto → RECIBIDA_POR_NODO)
```

Reglas:
- El inventario se limita (p. ej. los N mensajes no caducados de mayor prioridad y más recientes) para no exceder el tamaño de payload.
- Se transfieren primero ACK y SOS de prioridad alta, luego el resto.
- Un nodo no reenvía un mensaje a quien ya lo tiene ni al nodo del que lo recibió.
- Sesiones cortas: sincronizar, cerrar, esperar un intervalo (ver 5.8).
- Cada paso con timeout. Si la conexión cae, se reintenta en el siguiente encuentro; no hay estado a medias porque todo es idempotente.

### 5.6 Reglas de aceptación de un mensaje recibido (en orden)

1. Versión soportada y estructura válida.
2. Tamaño dentro del límite.
3. `expiresAt` en el futuro y `expiresAt - createdAt` ≤ TTL máximo permitido.
4. `hopCount` < `maxHops`.
5. No duplicado (ID ya visto, incluso si ya caducó, mientras esté en la tabla de "vistos").
6. Firma válida.
7. Límite de tasa por origen (6.6).
8. Se guarda. Si `recipientKeyId` coincide con una clave local, se descifra y se entrega a la app; en cualquier caso, se programa para retransmisión.
9. Retransmisión: se incrementa `hopCount`.

Cualquier fallo descarta el mensaje y registra el motivo (sin guardar contenido).

### 5.7 Límites del transporte
- Nearby `Payload.fromBytes` tiene un tamaño máximo: `ConnectionsClient.MAX_BYTES_DATA_SIZE` = 1 047 552 bytes (verificado en la [referencia oficial](https://developers.google.com/android/reference/com/google/android/gms/nearby/connection/ConnectionsClient)). Un SOS cabe de sobra. El límite real es el tamaño del inventario y la política de lotes, no el payload. `P2P_CLUSTER` tiene un rango de unos 100 m y menor ancho de banda que las otras estrategias ([estrategias](https://developers.google.com/nearby/connections/strategies)); ese rango es en condiciones ideales y debe medirse.
- Mensajes grandes (fotos, audio) quedan **fuera del MVP**. Si se quisiera adjuntar algo, usar `Payload.fromFile`/stream y otro mensaje de referencia.
- Si JSON no cabe o infla, pasar a CBOR (ADR-12).

### 5.8 Descubrimiento y ciclo de vida de conexión
- Estrategia `P2P_CLUSTER` (M-a-N): todos anuncian y descubren a la vez con el mismo `serviceId` (p. ej. `app.afterlight.rescue.v1`).
- Nombre de endpoint: pseudónimo corto efímero, no identidad real.
- Ciclo propuesto (duty cycle): descubrir/anunciar X s → conectar a los nuevos → sincronizar → desconectar → pausa Y s. **[VERIFICAR]** valores con medición real en batería.
- Límite de conexiones simultáneas (**[VERIFICAR]** límites reales de Nearby; planificar 2-3 y cola de turnos).
- Evitar conexión doble (ambos lados inician): desempate por comparación de pseudónimos.
- Nearby exige confirmar la conexión. Se acepta automáticamente si el `serviceId` coincide y el HELLO es válido; la autenticidad real la dan las firmas, no el enlace.
- Backoff exponencial ante fallos repetidos con un mismo endpoint.

### 5.9 Tiempo y relojes
- Los teléfonos sin red pueden tener relojes desajustados. `createdAt` no es fiable en términos absolutos.
- Decisión: la caducidad se evalúa con el reloj local del receptor, con una tolerancia (p. ej. ±5 min) para `createdAt` en el futuro.
- El rescatista registra su **hora de recepción local**; esa es la que se muestra como "recibida".
- Se guarda en la base la hora de llegada de cada mensaje (`receivedAt`) además de `createdAt`.

### 5.10 Cola de retransmisión
- Tabla `outbox`/`stored_messages` con: estado, intentos, última vez enviado a cada peer (para no repetir).
- Política de evicción cuando se llena el almacenamiento (p. ej. máximo N mensajes o X MB): borrar primero caducados, luego los de menor prioridad y más antiguos. Nunca borrar mensajes propios no caducados.
- Un `Worker` periódico (WorkManager) limpia caducados.

---

## 6. Seguridad y privacidad

### 6.1 Modelo de amenazas

| Amenaza | Impacto | Mitigación |
|---|---|---|
| Nodo intermedio curioso lee el SOS | Fuga de ubicación/datos | Payload cifrado con HPKE al rescatista |
| Nodo malicioso modifica un mensaje | Datos falsos | Firma Ed25519 sobre header + payload |
| Suplantación de rescatista (ACK falso) | El usuario cree que lo atienden | ACK firmado por clave de rescatista emparejada; la app solo acepta ACK de claves conocidas |
| Spam/DoS de SOS falsos | Satura almacenamiento y batería | Límites de tasa, tamaño máximo, TTL máximo, evicción por prioridad |
| Replay de mensajes viejos | Reaparición de alertas | ID único + tabla de vistos + caducidad |
| Rastreo del usuario por identificador fijo | Pérdida de privacidad | Pseudónimos rotatorios; dirección Bluetooth ya aleatoria por el SO |
| Robo del teléfono | Acceso a claves y datos | Keystore, claves no exportables, borrado de datos desde ajustes |
| Alerta falsa legítima del usuario | Recursos mal usados | Confirmación en pantalla (cuenta atrás cancelable) y reglas de escalamiento humano |
| Metadatos del sobre (tiempos, tamaño) | Correlación | Aceptado en MVP; documentar como limitación |

### 6.2 Claves
- **Identidad de firma por dispositivo**: par Ed25519 generado en el primer arranque. Privada protegida con Android Keystore (envolviendo el keyset de Tink).
- **Clave del rescatista**: par HPKE (X25519) + par Ed25519. La pública se comparte por QR.
- **Clave efímera de respuesta** incluida en cada SOS, para que el ACK pueda cifrarse de vuelta.
- **Rotación**: pseudónimos rotan; las claves de identidad no rotan en el MVP (limitación declarada).

### 6.3 Emparejamiento sin servidor (RF-10)
1. El rescatista abre "Mostrar mi clave" → QR con `{keyId, publicKeyHpke, publicKeySig, nombre, versión}`.
2. El ciudadano escanea y guarda el rescatista en su lista de confianza local.
3. A partir de ahí, sus SOS se cifran para esa clave.
- Para una demo con 3 teléfonos basta un QR. Para varios rescatistas: cifrar una vez por destinatario (el sobre crece) o usar una clave de grupo (más simple, menos seguro). **[DECISIÓN pendiente]**: MVP con un solo destinatario.

### 6.4 Datos en reposo
- Room sin cifrado de base en el MVP, pero el **contenido sensible ya está cifrado** (payload). Datos del propio usuario (contacto, perfil) en `EncryptedSharedPreferences`/DataStore cifrado con Tink.
- `android:allowBackup="false"` y reglas de extracción para que las claves no salgan por backup.
- Sin logs con coordenadas ni contenido. Log de desarrollo solo en builds debug.

### 6.5 Privacidad y consentimiento
- Pantalla de consentimiento antes de activar el nodo intermediario (usa batería y almacena datos cifrados de terceros).
- Permiso de ubicación solicitado con explicación; funciona sin él (se envía el SOS sin coordenadas).
- Health Connect: consentimiento explícito, solo lectura de pasos.
- Ajuste para borrar todos los datos y claves.

### 6.6 Prevención de abuso
- Límite de mensajes aceptados por `originPseudonym` y por peer por ventana de tiempo.
- Límite total de almacenamiento y de mensajes por tipo.
- TTL máximo (p. ej. 24 h para SOS, menor para ACK de chequeo).
- Un SOS nuevo del mismo usuario reemplaza al anterior (misma "conversación") en lugar de acumular.

---

## 7. Persistencia (Room)

Esquema inicial (nombres orientativos):

| Tabla | Campos clave | Notas |
|---|---|---|
| `messages` | `id` PK, `type`, `headerBytes`, `encryptedPayload`, `signature`, `hopCount`, `createdAt`, `expiresAt`, `receivedAt`, `priority`, `isOwn`, `deliveryState` | Fuente de verdad |
| `seen_ids` | `id` PK, `seenAt`, `expiresAt` | Deduplicación incluso tras borrar el mensaje |
| `peer_sync_log` | `peerPseudonym`, `messageId`, `sentAt` | Evitar reenviar lo mismo al mismo peer |
| `trusted_keys` | `keyId` PK, `name`, `pubHpke`, `pubSig`, `role`, `addedAt` | Rescatistas emparejados |
| `delivery_events` | `messageId`, `state`, `at`, `viaPeer` | Línea de tiempo para la UI y evidencia |
| `received_sos` | `messageId` PK, `decryptedPayload` (cifrado local), `ackedAt`, `status` | Modo rescatista |
| `checkins` | `id`, `status`, `requestedAt`, `respondedAt`, `evidenceId` | LifeSignal |
| `activity_samples` | `id`, `source`, `steps`, `measuredStart`, `measuredEnd`, `ingestedAt` | Pasos con hora de medición y de llegada |
| `settings` | clave/valor | Rol, modo demo |

Notas:
- Índices por `expiresAt`, `deliveryState`, `type`.
- Exportar esquema (`room.schemaLocation`) y escribir migraciones; en el MVP puede usarse `fallbackToDestructiveMigration` **solo en debug**.
- Todas las escrituras de recepción en una transacción (verificar → guardar → registrar visto).

---

## 8. Ejecución en segundo plano y permisos Android

Es el mayor riesgo técnico (coincide con la sección 13 del plan). **[VERIFICAR]** todo lo siguiente contra la documentación vigente y en hardware.

### 8.1 Foreground Service
- Servicio en primer plano con notificación persistente ("Nodo AFTERLIGHT activo").
- Tipo de servicio declarado en manifest y permiso correspondiente (en Android 14+ es obligatorio declarar el tipo; candidatos: `connectedDevice`, y `location` si se obtiene ubicación en segundo plano).
- Android 12+ restringe iniciar servicios en primer plano desde segundo plano: el nodo se inicia desde una acción visible del usuario o desde excepciones permitidas.
- Reinicio tras boot: `BOOT_COMPLETED` solo reanuda si el usuario lo activó; puede estar limitado por el SO. Documentarlo.

### 8.2 Permisos (según versión de Android)

| Función | Permisos (a verificar por API level) |
|---|---|
| Nearby / Bluetooth | `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT` (API 31+); `BLUETOOTH`/`BLUETOOTH_ADMIN` heredados (API ≤ 30) |
| Wi-Fi para Nearby | `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `NEARBY_WIFI_DEVICES` (API 33+) |
| Ubicación | `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`; `ACCESS_BACKGROUND_LOCATION` solo si es imprescindible |
| Servicio | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` (y `_LOCATION` si aplica) |
| Notificaciones | `POST_NOTIFICATIONS` (API 33+) |
| Health Connect | `android.permission.health.READ_STEPS` + declaración de uso en manifest |
| Arranque | `RECEIVE_BOOT_COMPLETED` (opcional) |
| Cámara | `CAMERA` para escanear QR |

- Pantalla de onboarding que guía permiso por permiso con motivo, y detecta denegaciones.
- Nearby en dispositivos con Bluetooth o ubicación del sistema apagados: detectar y pedir activarlos.

### 8.3 Batería y fabricantes
- Pedir exclusión de optimización de batería (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) con explicación. **[VERIFICAR]** política de Play Store (para el hackathon basta APK directo).
- Probar en modelos reales con ahorro agresivo (Samsung, Xiaomi, etc.) y documentar resultados en `docs/pruebas-bateria.md`.
- Wake lock parcial solo durante sincronizaciones cortas.

### 8.4 Matriz de pruebas mínima
Pantalla encendida / bloqueada · app en primer plano / segundo plano / cerrada de recientes · Doze · ahorro de batería activado · Bluetooth y ubicación apagados · reinicio del teléfono. Resultado esperado y real para cada combinación.

---

## 9. Motor LifeSignal (reglas deterministas)

Entradas: respuestas del usuario, tiempo, muestras de actividad. Salida: un estado de bienestar **con evidencia y antigüedad**, nunca un diagnóstico.

### 9.1 Estados

| Estado | Significado |
|---|---|
| `CONFIRMADO_POR_USUARIO` | Pulsó "Estoy bien" (con hora) |
| `AYUDA_SOLICITADA` | Pulsó "Necesito ayuda" → genera SOS |
| `SIN_CONFIRMAR` | No respondió |
| `ACTIVIDAD_DETECTADA_SIN_CONFIRMAR` | Pasos medidos tras el incidente, sin respuesta |
| `SIN_DATOS` | No hay información; mostrar "sin datos desde…" |
| `DESPUES` | Pospuso; reintentar |

### 9.2 Reglas (de la propuesta)
- "Necesito ayuda" → SOS inmediato (solicitud explícita).
- "Estoy bien" → cierra el chequeo, se comparte solo con autorizados.
- Sin respuesta → "desconocido"; reintento proporcional y aviso a contacto autorizado.
- Pasos después del incidente → mostrar evidencia, **mantener sin confirmar**.
- 60 min sin pasos → solo informar; **no** generar SOS por inmovilidad.
- Sin datos → "sin datos desde…", nunca asumir inmovilidad.

### 9.3 Reglas adicionales recomendadas
- Una muestra solo cuenta como "posterior al incidente" si `measuredStart >= incidentTime`. La hora de llegada (`ingestedAt`) **no** se usa para eso.
- Una muestra con medición vieja y llegada reciente se etiqueta como "sincronización tardía".
- Mostrar siempre fuente (`dataOrigin` de Health Connect) y antigüedad.
- Implementar como función pura `evaluate(checkin, samples, now): WellbeingState` con tabla de pruebas por cada fila de la tabla de la propuesta.

### 9.4 Guardarraíles de IA (si se añade en P2)
- La IA solo resume evidencias para rescatistas, con conectividad.
- Prohibido que produzca estados de vida, muerte, lesión o "a salvo".
- Un filtro de salida y una prueba que verifique que el resumen no contiene esas afirmaciones. Va en steering (sección 16).

---

## 10. Wearables y Health Connect (P1)

- MVP: pasos vía Health Connect (`StepsRecord`). **[VERIFICAR]** disponibilidad por versión de Android (integrado en Android 14+, app aparte en versiones anteriores) y `HealthConnectClient.getSdkStatus`.
- Necesita que otra app (Samsung Health, Google Fit, Fitbit, etc.) escriba pasos. Sin una fuente, no hay datos: prever **modo demo** que inserte muestras simuladas, claramente marcado como simulado en la UI.
- Se guardan: `steps`, `startTime`, `endTime` (medición), `metadata.dataOrigin`, `metadata.lastModifiedTime`, y `ingestedAt` (cuando la app lo leyó).
- Lectura bajo demanda y con sincronización periódica ligera; no hay garantía de datos en tiempo real.
- Relojes (Wear OS), Apple Watch, anillos: **no** se implementan; solo documentados en `docs/limitaciones.md`.

---

## 11. Ubicación

- Se toma la última ubicación conocida y, si hay permiso, una lectura nueva con timeout corto.
- GPS funciona sin Internet; el tiempo de primer fijo puede ser alto en interiores o sin A-GPS. Siempre se guarda la **precisión y la antigüedad** de la coordenada.
- Si no hay ubicación, el SOS se envía igual con "ubicación no disponible".
- Mapa en el panel del rescatista: sin Internet no hay teselas. MVP: coordenadas, precisión, antigüedad y enlace de apertura en app de mapas si hay datos. Mapa sin conexión es P2 (MapLibre con teselas locales).

---

## 12. Diseño de la interfaz

### 12.1 Pantallas (MVP)

| Pantalla | Contenido | Prioridad |
|---|---|---|
| Onboarding | Permisos paso a paso, elección de rol, emparejamiento QR | P0 |
| Inicio ciudadano | Botón SOS grande, estado del nodo (activo/buscando/vecinos), último mensaje | P0 |
| Confirmación SOS | Cuenta atrás cancelable, nota opcional | P0 |
| Estado de entrega | Línea de tiempo: guardada → recibida por nodo → recibida por rescatista | P0 |
| Panel rescatista | Lista de SOS con prioridad, antigüedad, ubicación, botón "Confirmar recepción" | P0 |
| Detalle SOS | Datos descifrados, precisión y hora de ubicación, historial | P0 |
| Mostrar/escanear QR | Emparejamiento | P0 |
| LifeSignal | "¿Estás bien?" con tres opciones | P1 |
| Actividad | Pasos, fuente, hora de medición, hora de sincronización | P1 |
| Ajustes y depuración | Rol, borrar datos, vista de vecinos y cola, modo demo | P0 (útil para la demo) |

### 12.2 Accesibilidad y diseño
- Tema oscuro, alto contraste, tipografía grande en la acción principal.
- Estados con **texto + icono + color** (no solo color).
- Descripciones de contenido para TalkBack; objetivos táctiles ≥ 48 dp.
- Cuenta atrás con vibración y anuncio accesible; cancelación clara.
- Texto de incertidumbre siempre visible ("Sin confirmar · último dato hace 12 min").
- Pantalla "Debug mesh" (vecinos, cola, últimos eventos): esencial para depurar y para el video.

El diseño visual se puede prototipar con Pencil (herramienta ya disponible) antes de implementarlo en Compose, solo si sobra tiempo.

---

## 13. Backend opcional (P2) con Docker

Se construye **solo después** de que la prueba decisiva offline funcione.

### 13.1 Servicios en `docker/compose.yml`

| Servicio | Imagen/base | Función |
|---|---|---|
| `app` | PHP 8.3+ FPM + Laravel | API REST, auth por token |
| `nginx` | nginx | Reverse proxy |
| `db` | `postgis/postgis` | Incidentes y consultas geoespaciales |
| `redis` | `redis` | Colas y caché |
| `reverb` | Laravel Reverb | Tiempo real al panel |
| `queue` | misma imagen que `app` | Workers |
| `web` | Node 22 + Vite | Panel React 19 + TypeScript + Tailwind + MapLibre |

### 13.2 API mínima (idempotente)
- `POST /api/v1/sync/messages` — lista de envelopes; el servidor valida firma y deduplica por `id`; responde por mensaje `accepted | duplicate | rejected(reason)`.
- `GET /api/v1/incidents` — para el panel.
- `POST /api/v1/incidents/{id}/ack` — confirmación humana desde el panel.
- Autenticación de rescatistas: tokens (Sanctum). Cifrado: el servidor solo descifra si posee la clave de rescatista; si no, solo ve metadatos.
- Reutilizar los **vectores de prueba** de `core/protocol` para verificar el mismo formato en PHP.

### 13.3 Uso de Docker para el build Android
- Imagen con JDK 17 + Android SDK + Gradle para `./gradlew test assembleDebug` reproducible en CI/local.
- Instrumentation tests con dispositivos: no en Docker.

---

## 14. Entorno de desarrollo en Windows

Acciones de preparación (no se han ejecutado, requieren confirmación):

1. `JAVA_HOME` apuntando al JBR de Android Studio (típicamente `C:\Program Files\Android\Android Studio\jbr`). **[VERIFICAR]** ruta.
2. `ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk` y añadir `platform-tools` al PATH para `adb`.
3. Activar **Opciones de desarrollador + Depuración USB** en los 3 teléfonos; `adb devices` debe listar los tres.
4. Instalar el mismo APK en los 3 con `adb -s <serial> install -r app-debug.apk`.
5. Para pruebas inalámbricas con `adb`, usar depuración por Wi-Fi solo para instalar; **desactivarla en las pruebas sin red** (el objetivo es no tener Wi-Fi ni datos). Usar cable USB para ver logs o `adb logcat` guardado en el teléfono.
6. Git: inicializar repo, `.gitignore` de Android/Gradle **sin ignorar `.kiro/`**, licencia Apache-2.0.
7. Fijar `gradle.properties`: `org.gradle.jvmargs`, caché de Gradle, `android.useAndroidX=true`.

Observaciones:
- Para probar sin Internet de verdad, activar modo avión y luego **encender solo Bluetooth y Wi-Fi** (Nearby los usa sin que haya Internet).
- Guardar logs en archivo local (modo demo/debug) para evidenciar entregas en el video.

---

## 15. Estrategia de pruebas

### 15.1 Pirámide

| Nivel | Qué | Herramienta | Hardware |
|---|---|---|---|
| Unitarias | Reglas LifeSignal, validación de sobre, TTL, deduplicación | JUnit + Kotest | No |
| Propiedades | "Un mensaje nunca se entrega dos veces", "hopCount nunca supera maxHops", "inventario ⊆ no caducados", "sync es idempotente y converge" | Kotest property | No |
| Simulación de red | N nodos con `FakeMeshTransport` y encuentros aleatorios; verificar convergencia y entrega A→B→C | JUnit | No |
| Seguridad | Firma inválida rechazada, payload alterado rechazado, ACK de clave desconocida ignorado, replay rechazado | JUnit | No |
| Room | DAOs y migraciones | Instrumentation/Robolectric | Opcional |
| UI | Estados de pantallas principales | Compose test | Emulador |
| E2E físico | Matriz de la sección 8.4 y prueba decisiva | Manual guiada + logs | **3 teléfonos** |

Punto clave: el **simulador de red** permite demostrar el multisalto y las reglas sin hardware, y es evidencia sólida para Kiro (pruebas de propiedades).

### 15.2 Criterios de aceptación medibles (ejemplos)
- A→B→C con A fuera de alcance de C: C muestra el SOS y A pasa a `RECIBIDA_POR_RESCATISTA` en el siguiente encuentro con B.
- Mensaje caducado: no se retransmite y desaparece de la cola.
- Matar la app y reabrir: la cola se conserva y se reanuda.
- Mensaje alterado: rechazado y contado en estadísticas.
- Sin pasos 60 min: estado `SIN_CONFIRMAR`/informativo, **sin** SOS automático.

---

## 16. Uso de Kiro (evidencia exigida por las reglas)

### 16.1 Specs (`.kiro/specs/`)
Reducidas a las que importan; cada una con `requirements.md` (criterios EARS), `design.md`, `tasks.md`.

| Spec | Contenido | Prioridad |
|---|---|---|
| `mesh-network` | Transporte, descubrimiento, sync, cola, deduplicación, TTL, protocolo del sobre | P0 |
| `sos-management` | Ciclo de vida, estados, ACK, UI de SOS y rescatista | P0 |
| `security-privacy` | Claves, emparejamiento, cifrado, firmas, abuso | P0 |
| `lifesignal-engine` | Reglas de bienestar y actividad (incluye Health Connect) | P1 |
| `cloud-sync` (opcional) | Backend Docker | P2 |

### 16.2 Steering (`.kiro/steering/`)
- `product.md` — qué es y qué no es el proyecto; declaración de alcance y límites.
- `tech.md` — stack, versiones, reglas de módulos (domain/mesh en JVM puro).
- `structure.md` — estructura del repo y convenciones de nombres.
- `security.md` — nunca loguear contenido/coordenadas, nada de secretos en código, firmas obligatorias antes de retransmitir.
- `privacy-and-clinical-safety.md` — jamás inferir estado de salud, vida o muerte; mostrar incertidumbre y antigüedad.
- `accessibility.md` — contraste, tamaños, TalkBack, texto + icono.
- `testing.md` — pruebas obligatorias por cambio en mesh/protocolo/LifeSignal.

### 16.3 Hooks (`.kiro/hooks/`)
- Al guardar archivos en `core/protocol` o `core/mesh`: ejecutar tests de esos módulos.
- Al guardar `core/protocol`: validar los vectores de prueba del sobre.
- Al guardar en `core/security`: ejecutar pruebas de firma/cifrado y revisar que no haya claves en el código.
- Al guardar `feature/lifesignal` o reglas: ejecutar la tabla de casos de bienestar.
- Antes de commit: lint + tests rápidos.
Los hooks deben ser rápidos (módulos JVM puros) para que sean útiles.

### 16.4 Cómo demostrar el uso de Kiro (para Devpost)
- Mantener commits que muestren: spec → tareas → implementación → pruebas.
- Documento `docs/kiro-workflow.md` con capturas de specs, hooks ejecutándose y un caso donde un hook detectó una regresión.
- Directorio `.kiro/` completo en la raíz del repo público.

---

## 17. CI/CD (GitHub Actions)

- `ci.yml`: en cada push/PR → `./gradlew ktlintCheck detekt test assembleDebug` y subir el APK como artefacto.
- `release.yml`: en tag → compilar `assembleRelease` firmado con keystore en **secrets** (solo si se publica APK firmado) y adjuntar a GitHub Releases.
- Cachear Gradle. No requiere dispositivos.
- Opcional: job de backend (`composer test`, `npm test`) cuando exista P2.

---

## 18. Cronograma realista (desde el 23-nov, entrega el 4-dic 17:00 Ecuador)

Hay ~11 días y la propuesta ya iba ~3 días atrasada. Regla: **no pasar a la siguiente fase sin su puerta de salida cumplida**.

| Fechas | Fase | Puerta de salida |
|---|---|---|
| 23–24 nov | Preparación: repo, git, licencia, `.kiro` (steering + specs base), proyecto Android, JAVA_HOME/adb, verificar 3 teléfonos | `adb devices` lista 3; app vacía instala en los 3 |
| 24–25 nov | **Spike de transporte**: Nearby entre 2 teléfonos, mensaje de texto, con servicio en primer plano | A envía un texto a B sin Internet y B lo muestra |
| 25–27 nov | Motor mesh + Room + simulador: inventario, dedupe, TTL, hops, outbox, estados | Pruebas de propiedades verdes; A→B→C en simulador |
| 26–28 nov | Seguridad: claves, QR, HPKE, firmas, ACK | Mensaje alterado rechazado; ACK vuelve a A (simulador) |
| 27–29 nov | UI ciudadano + rescatista + onboarding | Prueba decisiva en 3 teléfonos físicos |
| 29 nov–1 dic | LifeSignal + Health Connect (o modo demo) | Segunda demostración funcionando |
| 1–2 dic | Matriz de batería/segundo plano, pulido, accesibilidad | `docs/pruebas-bateria.md` completo |
| 2–3 dic | README (inglés), docs, video < 3 min, APK, evidencias de Kiro | Todo en el repo público |
| 4 dic (antes de 14:00 Ecuador) | Envío en Devpost con margen de 3 h | Entregado |

Puntos de decisión (corte de alcance):
- Si el 27-nov el A→B→C real no funciona en 3 teléfonos: congelar todo lo demás.
- Si Health Connect no devuelve datos reales: usar modo demo etiquetado y documentarlo.
- Backend P2: solo si sobra tiempo después del 1-dic; si no, queda como roadmap con el compose preparado.

---

## 19. Registro de riesgos

| # | Riesgo | Prob. | Impacto | Mitigación |
|---|---|---|---|---|
| R1 | Nearby poco fiable en segundo plano / pantalla bloqueada | Alta | Crítico | Spike el día 1; foreground service; pruebas por matriz; plan B: ventana de intercambio con la app en primer plano para la demo |
| R2 | Menos de 3 teléfonos o sin Play Services | Media | Crítico | Confirmar hoy; un emulador **no** sirve |
| R3 | Límite de conexiones o de tamaño de payload | Media | Alto | Sesiones cortas, sobre pequeño, turnos |
| R4 | Relojes desajustados rompen la caducidad | Media | Medio | Caducidad con reloj local y tolerancia |
| R5 | Distribución de claves compleja | Media | Alto | QR de un único rescatista en MVP |
| R6 | Permisos distintos por versión de Android | Alta | Medio | Onboarding por versión, probar API 31, 33, 34+ |
| R7 | Health Connect sin datos | Alta | Bajo | Modo demo etiquetado |
| R8 | Retraso del cronograma | Alta | Alto | Puertas de salida y corte de P1/P2 |
| R9 | Falsas alertas / exposición de datos | Media | Alto | Cifrado, cuenta atrás, límites, escalamiento humano |
| R10 | Mala percepción por prometer demasiado | Media | Medio | Sección de limitaciones honesta en README y video |

---

## 20. Entregables Devpost (lista de control)

- [ ] Repositorio público con licencia visible
- [ ] Directorio `.kiro/` en la raíz (specs, steering, hooks)
- [ ] README en inglés: qué es, cómo compilar, cómo probar con 3 teléfonos
- [ ] APK descargable (Release de GitHub)
- [ ] Video público < 3 min con teléfonos reales, modo avión y entrega A→B→C
- [ ] `docs/limitaciones.md` con límites técnicos reales
- [ ] `docs/pruebas-bateria.md` con la matriz
- [ ] `docs/kiro-workflow.md` con evidencia del uso de Kiro
- [ ] Descripción en Devpost (categoría Frankenstein) y envío antes de las 14:00 Ecuador del 4-dic
- [ ] Verificar la hora exacta del plazo en las reglas oficiales (la propuesta dice 17:00 Ecuador = 14:00 PT; **[VERIFICAR]** consistencia de zonas horarias)

---

## 21. Guion sugerido del video (< 3 min)

1. (0:00–0:15) Problema: "Cuando Internet desaparece…".
2. (0:15–0:30) Los tres teléfonos en modo avión; se ve que no hay datos.
3. (0:30–1:10) A crea el SOS; estado `GUARDADA`.
4. (1:10–1:50) B se acerca a A, recibe; A pasa a `RECIBIDA_POR_NODO`. A se aleja.
5. (1:50–2:20) B se acerca a C (rescatista), C muestra el SOS y confirma; vuelve el ACK; A queda `RECIBIDA_POR_RESCATISTA`.
6. (2:20–2:40) LifeSignal: sin respuesta + pasos → "actividad detectada; bienestar aún sin confirmar".
7. (2:40–3:00) Kiro (specs, hooks) y mensaje de cierre con limitaciones honestas.

---

## 22. Preguntas abiertas para el equipo

1. ¿Cuántos teléfonos Android físicos hay, qué marcas y qué versiones de Android? (determina permisos y pruebas)
2. ¿Hay algún reloj o fuente que escriba pasos en Health Connect?
3. ¿El equipo es de una persona o varias? (reparto de módulos)
4. ¿Se acepta mantener un solo rescatista/destinatario en el MVP?
5. ¿Se mantiene Hilt o se prefiere algo más ligero para ir más rápido?
6. ¿Licencia: Apache-2.0 (recomendada por cláusula de patentes) o MIT?
7. ¿Se desea publicar en Play Store o basta APK en GitHub Releases?
8. ¿Se quiere intentar el backend P2 si hay tiempo, o dejarlo como roadmap?

---

## 23. Siguientes pasos inmediatos (orden recomendado)

1. Responder las preguntas abiertas (sobre todo 1 y 2).
2. Crear estructura base: `git init`, `LICENSE`, `README.md`, `.gitignore`, `.kiro/steering/*`.
3. Generar los specs de Kiro (`requirements.md` → `design.md` → `tasks.md`) para `mesh-network`, `sos-management`, `security-privacy`, `lifesignal-engine`.
4. Configurar entorno (JAVA_HOME, adb) y crear el proyecto Android multimódulo.
5. Spike de Nearby entre 2 teléfonos antes de seguir con cualquier otra cosa.

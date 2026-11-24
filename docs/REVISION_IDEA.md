# Revisión crítica de la idea y mejoras propuestas

Fecha: 23-nov-2026. Estado: propuesta, nada de esto está aprobado ni reflejado en los specs.

## 1. Estado real: qué está listo y qué no

| Área | Estado |
|---|---|
| Steering (7), hooks (3), scripts, agente `safety-reviewer`, 4 `requirements.md` | Escrito. Sin verificar desde el IDE |
| `design.md` y `tasks.md` de cualquier spec | **No existen** |
| `.kiroignore` | **No existe** (Kiro bloquea que el agente lo cree) |
| Repositorio git, `LICENSE`, `README`, `.gitignore` | **No existen** |
| Proyecto Android, Gradle, módulos | **No existe** |
| Entorno: `JAVA_HOME`, `adb`, Android CLI | **No configurado** |
| Spike de transporte con teléfonos reales | **No hecho** (es el mayor riesgo) |
| Reglas y criterios de evaluación de Devpost 2026 | **No leídos** (HTTP 403) |
| Número de teléfonos, equipo, licencia | **Sin decidir** |
| Diseño de pantallas | **No hecho** |

La primera línea de código de la app todavía no existe. La preparación evita retrabajo, pero no avanza el producto.

## 2. Debilidades de la idea actual

1. **Emparejamiento previo.** El ciudadano solo puede cifrar para un rescatista si escaneó su QR *antes* del desastre. En un desastre real casi nadie lo habrá hecho. Es el hueco más serio del producto y hay que decirlo o resolverlo.
2. **Todo depende de un solo transporte.** Si Nearby falla en segundo plano o con pantalla bloqueada, no hay demo.
3. **El módulo de bienestar es el más débil.** Health Connect solo devuelve datos si otra app los escribe, y el valor para el rescatista es bajo. Consume tiempo y aporta poco a la demo.
4. **El rescatista sin mapa.** Sin Internet no hay teselas, así que "ver la ubicación" se reduce a unas coordenadas. Es una pantalla poco memorable.
5. **Propagación sin control de copias.** El plan es reenvío epidémico con TTL. Funciona, pero sigue difundiendo un SOS ya atendido.
6. **Falta de una historia visual.** El video necesita algo que se vea y se entienda sin explicación.

## 3. Mejoras propuestas

Ordenadas por relación valor/costo. Cada una indica prioridad y riesgo.

### M1. Vista de radar para el rescatista (P0, bajo costo, alto impacto visual)
El rescatista conoce su posición por GPS, que funciona sin Internet. Con la coordenada de cada SOS se calcula distancia y rumbo, y se dibuja un radar: el rescatista al centro, cada SOS como un punto con su antigüedad. El **círculo de incertidumbre crece** con la antigüedad y la precisión declarada.
- No necesita mapas ni teselas.
- Cumple la regla de honestidad: muestra "dato de hace 14 min, precisión 30 m".
- Es la imagen principal del video y de la portada.
- Riesgo: la brújula del teléfono es poco precisa. Mostrar rumbo respecto al norte y no prometer exactitud.

### M2. Mensaje de último aliento (P0 o P1, bajo costo)
Cuando la batería baja de un umbral (por ejemplo 5 %) o el usuario apaga con una alerta activa, la app envía una última actualización con la última ubicación y la hora. Los rescatistas ven "última señal hace X".
- Es estado del dispositivo, no inferencia clínica. Cumple `clinical-safety.md`.
- Da sentido al nombre **AFTERLIGHT**: la luz que queda cuando el teléfono se apaga.
- **[VERIFICAR]** que Android permita enviar con la batería baja desde un servicio en primer plano. Si no, enviar el aviso al cruzar el umbral y no al apagar.

### M3. ACK como "vacuna" (P0, bajo costo, mejora técnica)
Cuando un nodo recibe un ACK firmado de un SOS, deja de reenviar ese SOS y reenvía el ACK. Es una técnica estándar de redes tolerantes a interrupciones (paquetes de cura) y reduce tráfico y batería.
- Requisito nuevo en `mesh-network` y una propiedad de correctness: "después de recibir un ACK válido, un nodo no reenvía el SOS correspondiente".
- Opcional en P1: limitar copias con *spray and wait* (cada SOS nace con L copias que se reparten) para que no inunde la red.

### M4. Salto por QR sin radio (P1, costo medio, gran valor para la demo)
Si los radios fallan, el sobre firmado y cifrado puede mostrarse como QR en la pantalla de un teléfono y escanearse con otro, que lo almacena y lo reenvía como cualquier mensaje. Un SOS pesa del orden de cientos de bytes y un QR admite unos 2,9 KB (**[VERIFICAR]** midiendo el sobre real).
- Es un plan B que funciona sin Bluetooth ni Wi-Fi, y se puede grabar.
- Es una pieza más de la costura Frankenstein (redes DTN + códigos visuales).
- Los QR de emparejamiento ya exigen cámara, así que reutiliza el escáner.
- Riesgo: más superficie de pruebas. Hacerlo solo después de que A→B→C por Nearby funcione.

### M5. Resolver el emparejamiento previo (P0 de documentación, P1 de producto)
Opciones, de menor a mayor esfuerzo:
1. **Documentarlo como limitación** y diseñar la demo como "equipo de respuesta ya emparejado".
2. **Clave de equipo precargada:** el APK incluye una clave pública de un "equipo de respuesta de demostración". Cualquier ciudadano puede enviar sin escanear. Es honesto si se etiqueta como demo.
3. **Pegar el QR en carteles o en un sitio público** antes de la emergencia: la clave se escanea en cualquier momento previo. Es la solución realista; la app solo tiene que guardar varias claves.
- Recomendación: 1 y 2 en el MVP, 3 en la narrativa de "qué sigue".

### M6. Alcance y rol del módulo de bienestar (decisión)
Opciones:
- A. Mantener LifeSignal tal como está.
- B. **Reducirlo a un modo "¿Estás bien?" con tres botones y la regla de honestidad**, y usar el contador de pasos del propio teléfono (sensor `TYPE_STEP_COUNTER`, funciona sin Internet y sin otra app; **[VERIFICAR]** permiso `ACTIVITY_RECOGNITION`) en lugar de depender de Health Connect.
- Recomendación: B. Conserva el mensaje "actividad detectada; bienestar sin confirmar" con una fuente que sí produce datos. Health Connect queda como extensión.
- Advertencia ya incluida en steering: los pasos del teléfono demuestran movimiento del teléfono, no de la persona.

### M7. Panel de "qué pasó con mi mensaje" (P0, bajo costo)
Línea de tiempo con horas y saltos, y la frase fija "no hay garantía de entrega" mientras no exista ACK. Ya está en los requisitos. Añadir una animación de pulso entre nodos, que da la identidad visual del proyecto.

### M8. Medición como producto (P0 para la entrega)
Un modo "Informe de prueba" que exporta un CSV local con eventos (encuentro, sincronización, mensaje recibido, ACK) para generar los benchmarks sin trabajo manual. Ya hay un `delivery_events` en el diseño; solo falta la exportación.

## 4. Ideas descartadas (y por qué)

| Idea | Motivo |
|---|---|
| Servidor Laravel, panel React, PostGIS | Fuera del flujo offline. Suma riesgo y no puntúa más que un flujo pulido |
| IA para resumir incidentes | Dependencia innecesaria y riesgo clínico |
| Apple Watch, anillos, Fitbit | Sin acceso offline garantizado. Solo documentar |
| Fotos o audio en el SOS | Más peso, más batería, más complejidad de seguridad |
| Mapa con teselas offline | Pesado. El radar (M1) lo reemplaza con menos esfuerzo |
| Varios rescatistas por mensaje | Duplica el sobre. Un destinatario basta en el MVP |
| Rotar claves de identidad | No cabe en 11 días. Declararlo |

## 5. Propuesta de alcance revisado

**P0 (imprescindible):** motor mesh con inventario, deduplicación, TTL, límite de saltos y persistencia; SOS con cuenta atrás; cifrado y firmas; ACK como vacuna (M3); vista de rescatista con radar (M1); línea de tiempo de entrega (M7); modo simulación; informe de pruebas (M8); onboarding con permisos y emparejamiento por QR.

**P1 (si el P0 está probado en teléfonos):** mensaje de último aliento (M2); LifeSignal reducido con contador de pasos del teléfono (M6); salto por QR (M4).

**P2:** Health Connect real, spray and wait, backend, todo lo del punto 4.

## 6. Impacto en lo ya escrito (no aplicado)

Si apruebas las mejoras, habría que actualizar:
- `mesh-network/requirements.md`: ACK como vacuna (M3).
- `sos-management/requirements.md`: radar (M1), último aliento (M2), informe de pruebas (M8).
- `lifesignal-engine/requirements.md`: contador de pasos del teléfono y Health Connect como extensión (M6).
- `security-privacy/requirements.md`: clave de equipo de demostración y salto por QR (M4, M5).
- `product.md` y `docs/ANALISIS_Y_ARQUITECTURA.md`: prioridades y limitación del emparejamiento previo.

## 7. Decisiones que necesito

1. ¿Apruebas M1 (radar), M3 (ACK como vacuna) y M7 como P0?
2. ¿Incluimos M2 (último aliento) y M4 (salto por QR) como P1?
3. ¿Reducimos LifeSignal como en M6?
4. ¿Qué solución para el emparejamiento previo: opciones 1 y 2 de M5?
5. ¿Cuántos teléfonos y personas? Define si el P1 es realista.

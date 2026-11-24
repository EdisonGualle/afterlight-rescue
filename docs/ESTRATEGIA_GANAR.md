# Estrategia para competir: qué falta

Ningún premio puede garantizarse. Este documento lista lo que separa un buen prototipo de uno que gana, ordenado por impacto.

> **Actualización:** las reglas oficiales 2026 ya fueron leídas. Este documento se escribió antes. Donde haya diferencia, manda `docs/REGLAS_OFICIALES.md`. En particular, los criterios de evaluación son cinco (no tres), con el mismo peso de 20 %: impacto, implementación tecnológica con Kiro, diseño, innovación y presentación.

---

## 1. Evaluación honesta

| Criterio oficial (20 % cada uno) | Punto fuerte | Punto débil actual |
|---|---|---|
| Impacto potencial | Problema real, audiencia clara, enfoque honesto con la incertidumbre | Ya existen apps de mensajería sin conexión. Hay que explicar por qué esta es distinta |
| Implementación tecnológica (Kiro) | Specs, steering, hooks, agente revisor, pruebas de propiedades | Todavía es configuración. Falta ejecutarlo, dejar evidencia y hacer experimentos |
| Diseño | Tema oscuro y de emergencias | Sin diseño hecho. Se evalúa si es una experiencia completa y no solo una prueba de concepto |
| Innovación / idea | DTN, ACK como vacuna, radar sin mapa, incertidumbre honesta | La "costura" Frankenstein no está contada como historia |
| Presentación | Demo clara A→B→C | Solo hay 2 teléfonos; el video exige mostrar el dispositivo real funcionando |

El mayor riesgo no es la idea, es que **la demo no funcione o que los jueces no puedan verla**.

---

## 2. Lo que falta, por prioridad

### 2.1 Demo fiable (decide todo)
- El spike de Nearby con dos teléfonos reales debe estar hecho antes del **25-nov**. Si no funciona con la pantalla bloqueada, hay que saberlo ya.
- **Plan B escrito de antemano:** si el segundo plano resulta poco fiable, la demo usa la app en primer plano con un botón "Sync now" visible. Es honesto y sigue demostrando A→B→C. Mejor un plan B ensayado que un plan A que falla en el video.
- Ensayar la demo completa **al menos 5 veces** seguidas antes de grabar. Registrar cuántas salen bien: ese dato va al README.
- Llevar los 3 teléfonos cargados, con las mismas versiones de la app y con Bluetooth, Wi-Fi y ubicación activados.

### 2.2 Que los jueces puedan verlo sin tres teléfonos
Los jueces casi seguro no tendrán tres Android. Si solo puede probarse con hardware, muchos solo verán el video.
- **Modo simulación dentro de la app:** tres nodos virtuales en una sola pantalla que ejecutan el mismo motor mesh con el `FakeMeshTransport`. Se ve el SOS saltar de A a B y a C, con estados y tiempos. Aprovecha código que ya hay que escribir para las pruebas, así que cuesta poco.
- APK descargable desde GitHub Releases y pasos de instalación de 5 líneas.
- Video como evidencia principal, con la simulación como prueba que cualquiera puede repetir.
- Requisito añadido a `sos-management` (R6.3).

### 2.3 Diferenciación frente a lo que ya existe
Los jueces conocen estas alternativas ([comparativas](https://www.cloudspress.com/12-android-offline-messaging-apps-that-work-without-internet-2026-guide/)): Bridgefy, Briar, bitchat y Meshtastic (esta última con radio LoRa).

| | Mensajería offline genérica | AFTERLIGHT RESCUE |
|---|---|---|
| Destinatario | Cualquier contacto | Rescatista emparejado por clave |
| Confirmación | Normalmente ninguna extremo a extremo | ACK firmado que vuelve por el mesh, con tres estados |
| Contenido | Mensajes de chat | SOS con ubicación, antigüedad y precisión |
| Bienestar | No aplica | Reglas que nunca afirman "a salvo", con fuente y antigüedad |
| Proceso | Cerrado o sin especificar | Specs EARS, pruebas de propiedades, steering de seguridad clínica, todo público |

Reglas para no perder credibilidad:
- No decir "primera app de…". No lo sabemos.
- No criticar a otras apps con datos que no hayamos comprobado.
- Incluir en el README una sección "Alternativas y por qué existe esto" con tono respetuoso.
- **[VERIFICAR]** cada afirmación sobre otras apps antes de publicarla.

### 2.4 Contar la "costura" Frankenstein
La categoría premia unir piezas que no parecen encajar. Hay que decirlo explícitamente, en una imagen y en una frase.

Piezas:
1. Redes tolerantes a interrupciones (store-carry-forward, idea de redes espaciales).
2. Nearby Connections de Google (Bluetooth y Wi-Fi local).
3. Criptografía moderna (HPKE y Ed25519 con Tink).
4. Señales de bienestar de wearables (Health Connect) tratadas con incertidumbre.
5. Desarrollo guiado por especificaciones con Kiro y pruebas basadas en propiedades.
6. Opcional P2: Laravel y Docker para sincronizar cuando vuelve Internet.

Tagline sugerido: **"When the network dies, the signal doesn't."** (Cuando la red muere, la señal no.) Conecta con el tema de Kiroween sin trivializar el problema.

### 2.5 Calidad y diseño
- Identidad: tema oscuro, un color de acento cálido ("afterlight") sobre fondo casi negro, y una animación de pulso fantasmal que viaja de nodo a nodo cuando un mensaje salta. Es el detalle memorable del video.
- Las pantallas de emergencia deben ser sobrias y claras. El estilo temático va en el mapa de nodos y la pantalla de inicio, no en el botón SOS.
- Diseñar las 5 pantallas P0 con **Pencil** antes de programar. Sirve como evidencia de uso de MCP y evita rehacer la interfaz.
- Accesibilidad visible: TalkBack, tamaños, contraste. Es un diferenciador y está en el steering.

### 2.6 Datos medidos
Un prototipo con números convence más que uno con adjetivos. Crear `docs/benchmarks.md` y medir:

| Métrica | Cómo | Entregable |
|---|---|---|
| Alcance A→B | Distancia máxima con entrega en espacio abierto y en interior | Tabla con metros y modelo de teléfono |
| Latencia por salto | Tiempo desde encuentro hasta mensaje almacenado | Segundos, media de N pruebas |
| Fiabilidad | Entregas correctas en N intentos (A→B→C) | "17 de 20" |
| Batería | % por hora con el nodo activo, pantalla bloqueada | Por modelo |
| Tamaño | Bytes de un SOS | Número |
| Segundo plano | Resultados de la matriz de la sección 8.4 del análisis | Tabla |

Reportar también los fallos. Un resultado honesto de "15 de 20" es más creíble que "funciona siempre".

### 2.7 Profundidad de Kiro (criterio "Implementación")
Ya cubierto en `KIRO_SETUP.md`. Lo que falta es **ejecutarlo** y capturar evidencia en cada fase. Prioridades:
1. Analyze Requirements con preguntas reales resueltas.
2. Un hook que atrape un problema real.
3. Un Bugfix Spec de un fallo genuino del transporte.
4. Informe del `safety-reviewer`.
5. Pruebas de propiedades de Kiro ejecutadas, con un contraejemplo si aparece.

### 2.8 Paquete de entrega
Redactar el borrador de Devpost el **1-dic**, no el 4. Estructura:
- Título y tagline.
- Problema (3 frases) y para quién.
- Qué hace, con las capturas y el GIF de la demo.
- Cómo se construyó con Kiro (por función, con enlaces a archivos del repo).
- Retos técnicos reales (segundo plano, relojes, claves sin servidor).
- Limitaciones honestas.
- Qué sigue.
- Enlaces: repo, APK, video, modo simulación.
- Categoría elegida y por qué.

### 2.9 Video (menos de 3 minutos)
- Los primeros 10 segundos deben mostrar el problema y la promesa. Los jueces ven muchos videos.
- Mostrar el modo avión y los teléfonos reales en pantalla. Es la prueba de que no hay trucos.
- Subtítulos siempre: muchos lo verán sin sonido.
- Voz clara, sin música alta, resolución 1080p, subido como público a YouTube o similar.
- Grabar dos tomas completas y conservar la mejor. Reservar el **2-dic** para grabar y el **3-dic** para repetir si falla.
- Guion en la sección 21 de `ANALISIS_Y_ARQUITECTURA.md`.

### 2.10 Repositorio como producto
- README en inglés con: tagline, GIF, diagrama de arquitectura, instalación en 5 líneas, resultados medidos, limitaciones, alternativas.
- `LICENSE` (Apache-2.0 o MIT, a decidir), `SECURITY.md`, `docs/limitations.md`.
- CI con insignia verde (compila y pasa pruebas).
- Historial de commits limpio y progresivo, para respaldar que el proyecto se construyó en el periodo válido.
- Sin secretos ni archivos grandes.

### 2.11 Ética y seguridad
Un proyecto de emergencias se juzga también por su responsabilidad:
- Aviso visible de que no sustituye llamadas de emergencia.
- Cuenta atrás y cancelación para evitar falsas alertas.
- Privacidad: cifrado, consentimiento del rol relé, borrar datos.
- Descripción honesta de lo que el sistema no garantiza.
- Declaración de datos de salud: solo pasos, solo con permiso, nunca diagnóstico.

### 2.12 Equipo
Si son hasta tres personas **[VERIFICAR]**, repartir en tres frentes con interfaces claras:
1. Transporte y motor mesh.
2. Seguridad, protocolo y LifeSignal.
3. Interfaz, diseño, video y documentación.
Si estás solo, cortar alcance (sección 3).

### 2.13 Extras con bajo coste
- Un post breve en dev.to etiquetado para Kiroween. Varios participantes lo hacen y obliga a ordenar la narrativa. **[VERIFICAR]** si hay incentivo en las reglas.
- Revisar categorías con premio especial en las reglas 2026 (en 2025 hubo 12 categorías) y ver si alguna encaja, por ejemplo por uso de Kiro o por impacto social. **[VERIFICAR]**

---

## 3. Qué recortar

Con unos 11 días, esto debe quedar **fuera** salvo que sobre tiempo:
- Backend Laravel, panel React, Reverb, PostGIS.
- IA de resúmenes.
- Wearables reales (usar Health Connect con modo demo etiquetado).
- iOS, watchOS, LoRa, fotos o audio.
- Varios rescatistas por mensaje (un solo destinatario en el MVP).
- Rotación de claves de identidad.

Recortar esto no baja la nota: los criterios premian valor real, uso de Kiro y calidad. Un flujo A→B→C pulido gana a diez funciones a medias.

---

## 4. Calendario con puertas de decisión

| Fecha | Meta | Si no se cumple |
|---|---|---|
| 24-25 nov | Spike: dos teléfonos intercambian un mensaje sin Internet | Replantear transporte (BLE directo) o activar plan B |
| 27 nov | A→B→C real con persistencia | Congelar todo lo demás hasta lograrlo |
| 28-29 nov | Cifrado, firmas, ACK y vista de rescatista | Usar versión mínima del ACK |
| 29 nov-1 dic | Simulación, LifeSignal y diseño final | Cortar Health Connect real, dejar modo demo |
| 30 nov | Borrador de benchmarks y README | |
| 1 dic | Borrador completo de Devpost | |
| 2 dic | Grabar video | |
| 3 dic | Rehacer lo necesario, subir APK y video, verificar enlaces | |
| 4 dic | Enviar con margen, nunca en la última hora. Plazo según la propuesta: 17:00 de Ecuador (14:00 PT) **[VERIFICAR]** | |

---

## 5. Lista final de verificación antes de enviar

- [ ] Primer commit posterior al 30-oct y sin código reutilizado
- [ ] Repositorio público, licencia OSI visible, `/.kiro` presente y no ignorado
- [ ] APK en Releases, instalable en un teléfono limpio (probar)
- [ ] Modo simulación funciona sin hardware
- [ ] Video público de menos de 3 minutos, con subtítulos, enlace probado en ventana privada
- [ ] Texto del uso de Kiro con enlaces a archivos concretos
- [ ] README en inglés con instrucciones probadas por otra persona
- [ ] Limitaciones y alternativas redactadas con honestidad
- [ ] Benchmarks con números reales
- [ ] Categoría seleccionada y formulario completo
- [ ] Envío realizado al menos 3 horas antes del cierre

---

## 6. Qué decidir ya

1. ¿Cuántas personas trabajan y cuántos teléfonos Android hay?
2. ¿Licencia Apache-2.0 o MIT?
3. ¿Se acepta el plan B (primer plano con botón "Sync now") si el segundo plano falla?
4. ¿Se incluye el modo simulación en el MVP? (recomendado)
5. ¿Se escribe el post de dev.to?

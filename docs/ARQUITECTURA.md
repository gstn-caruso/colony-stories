# Modelo de dominio y arquitectura

Este documento describe los límites del código actual y el diseño de las
funciones previstas. Los comandos y el alcance de la entrega están en el
[README](../README.md).

En el MVP, cada colono forma sus propias intenciones a partir de sus deseos,
necesidades y oportunidades. El jugador influye con cupos, zonas y designaciones.
Los animales actúan por instinto. Los colonos ya aplican las dos tópicas
freudianas a la comida, el trabajo y el descanso. Sus conversaciones y cesiones
de comida cambian la confianza y dejan un registro en la crónica. El director
narrativo y el LLM quedan para una iteración posterior.

## Límites y dependencias

El juego es un monolito modular. El dominio avanza por ticks y puede ejecutar la
misma partida en escritorio y en consola.

```text
application ──> desktop, headless, persistence, usecases
desktop ──────> usecases
headless ─────> usecases
persistence ──> usecases
usecases ─────> simulation
simulation
```

Las flechas muestran dependencias directas de producción. Los adaptadores
reciben los tipos públicos de simulación a través de `usecases`.

| Módulo | Responsabilidad | Paquetes principales |
| --- | --- | --- |
| `simulation` | Reglas, estado y evolución de la partida. Usa Kotlin y tipos de la biblioteca del JDK. | `world`, `map`, `navigation`, `colony`, `colonists`, `construction`, `economy`, `animals`, `content` |
| `usecases` | Coordina operaciones y define los contratos de guardado y contenido inicial. | `colonies`, `construction`, `colonists`, `economy`, `inspection`, `playback`, `scenarios`, `saves`, `content` |
| `persistence` | Implementa los contratos con H2. Controla transacciones, versiones y traducción entre filas e instantáneas. | `h2`, `h2.world`, `h2.colony`, `h2.content`, `h2.jdbc` |
| `desktop` | Traduce la interacción de libGDX a operaciones y dibuja vistas de lectura. | `game`, `window`, `map`, `hud`, `inspection`, `ui`, `art`, `saves` |
| `headless` | Interpreta argumentos, ejecuta escenarios técnicos y presenta diagnósticos. | `headless`, `headless.benchmark`, `headless.scenarios` |
| `application` | Ensambla las implementaciones concretas y los puntos de entrada ejecutables. | `application.desktop`, `application.headless` |

`DesktopMain.kt` registra los casos de uso de escritorio y entrega el registro
al lanzador de libGDX. `HeadlessMain.kt` inyecta las mismas implementaciones de
`SaveRepository` e `InitialContent` en la consola. Cada punto de entrada tiene
su propia distribución. La de consola se compila desde `src/headlessLauncher`
de `application` y su classpath incluye persistencia y los casos de uso sin libGDX.

Las operaciones de escritorio declaran sus entradas y resultados en el paquete
de la funcionalidad. `UseCases` distingue las órdenes de las consultas al
registrarlas. En escritorio, `ColonySession` posee el mundo activo y aplica las
órdenes en el hilo de juego. Al aplicar una orden refresca la vista y decide
cuándo ofrecer el nuevo estado al escritor. `ColonyMenus` presenta la fundación,
la recuperación y la pausa. El escritor recibe la instantánea y devuelve el
resultado al hilo de juego.
El panel de habitantes prepara las listas, los cupos de oficio y la crónica
a partir de una instantánea de la partida.
`ColonyHeader` presenta los indicadores y emite las acciones de la barra superior.
`MapSelectionDetails` prepara las descripciones de entidades y casillas.
`TradeInspector` administra los controles y la reserva propuesta del trueque.

## Estado del mundo

`WorldState` coordina el avance por ticks, las órdenes programadas y la captura
de una partida. Delega las reglas que comparten varios habitantes o estructuras
en `Colony`.

| Objeto | Responsabilidad |
| --- | --- |
| `WorldMap` | Terreno y desgaste de las casillas |
| `Colony` | Designaciones, obras, habitantes y orden de ejecución de sus acciones |
| `ColonyBuildings` | Edificios y pisos, índices de ocupación, puertas y habitaciones |
| `ConstructionPlanning` | Valida la ocupación y el acceso para edificios, cuartos y trazados |
| `Economy` | Recursos físicos, producción, pilas y espacio de acopio |
| `ColonyTrade` | Votación comercial, carga y llegada del envío, y reacciones de los colonos |
| `ProfessionAssignments` | Cupos de oficio y asignación de vacantes |
| `WorkReservations` | Reservas que corresponden a los trabajos activos |
| `WorkSelection` | Puntuación de trabajos disponibles, desempate y razones de la elección |
| `ColonyNavigation` | Búsquedas por colono y caché de costos de viaje |
| `ColonySocial` | Confianza, conversaciones y crónica acotada |
| `Flock` | Instintos, movimiento y producción de las gallinas |
| `HenNavigation` | Costos y consultas de rutas para las gallinas |
| `WorldSnapshot` | Estado necesario para reconstruir la partida, incluida la colonia y su catálogo |

La instantánea conserva los próximos IDs, las tareas activas y suspendidas, las
búsquedas en curso y el estado del generador aleatorio. Las búsquedas ya iniciadas
se reanudan al cargar. Los índices y cachés derivados se reconstruyen.

Los IDs son estables, únicos durante la partida y no se reutilizan. Una entidad
que pierde su destino debe resolver esa ausencia explícitamente. Destruir un
edificio cancela o invalida sus trabajos y reservas mediante una operación del dominio.

## Definiciones e instancias

`ContentCatalog` agrupa definiciones inmutables de terreno, edificios, recursos
naturales, cultivos, materiales, oficios, gallinas y escenarios. Los IDs del
catálogo corresponden a los nombres de los tipos del dominio.

Una pila registra su identidad, su material y su cantidad. El límite de apilado
se consulta en la definición del material.

`H2InitialContent` carga el SQL empaquetado para iniciar partidas. Al reabrir
un guardado, H2 lee las definiciones de la propia partida.
`ContentCatalog` valida las definiciones al construirlas.

## Agentes y composición

```text
AgentState (estado común)
 ├── AgentId
 ├── Position
 ├── Needs
 ├── Health
 └── ActionPlan

Citizen
 ├── AgentState
 ├── Inventory
 ├── RoleId
 ├── Preferencias y experiencia de oficio
 ├── Intención activa
 └── CitizenController

Animal
 ├── AgentState
 ├── SpeciesId
 ├── InstinctState
 └── AnimalController
```

Los objetos encapsulan invariantes locales. `Inventory` verifica capacidad y
cantidades; `Health` aplica lesiones; `Needs` mantiene sus valores dentro del
rango elegido. Los sistemas coordinan cambios que involucran varias entidades.

Los oficios influyen en los trabajos que cada colono considera. Las preferencias
y la experiencia ayudan a elegir entre las oportunidades disponibles.
El primer diseño puede usar campos tipados; un registro dinámico de componentes
o un ECS completo solo se incorpora si existe una necesidad demostrada.

`CitizenController` y `AnimalController` comparten la ejecución de acciones y
la navegación. El primero forma intenciones y el segundo actúa por instinto.

## Deseos, intenciones, trabajos y acciones

Un deseo motiva al colono, como las ganas de trabajar en el oficio que le gusta.
Una intención es el objetivo concreto que el colono decide perseguir, como
llevar madera a una obra o comer una ración disponible. Un trabajo es una
oportunidad compartida de la colonia. Una acción es un paso para lograr el
objetivo, como desplazarse, recoger, entregar o consumir.

La elección de un objetivo sigue reglas reproducibles.

1. Si una necesidad se vuelve crítica, el colono puede pausar su trabajo para
   buscar comida o descanso. Después revalida la intención anterior.
2. Si tiene una intención viable, la conserva hasta completarla.
3. Cuando necesita otra, considera los trabajos alcanzables según sus deseos,
   oficio, experiencia y oportunidades en la colonia. El ideal del oficio
   y la presión por conseguir comida ajustan el puntaje de interés.
4. Si carece de un objetivo viable, espera y expone el motivo en el inspector.

Un cambio de oficio hace que el colono revalide su trabajo. Al abandonar un
objetivo, libera las reservas que ya no necesita. El inspector muestra qué desea,
qué objetivo eligió y por qué.

La disputa por la última ración, la elección de trabajo y el inicio del descanso
usan ambas tópicas de Freud como reglas de simulación. La primera distingue
la percepción consciente, las representaciones preconscientes que pueden evocarse
y los factores que actúan de forma inconsciente. La segunda describe el conflicto
entre la exigencia de satisfacción del ello y la exigencia del ideal del yo,
y cómo el yo evalúa las posibilidades del mundo bajo el principio de realidad.
[Freud, *El yo y el ello*](https://www.loc.gov/exhibits/freud/ex/73a.html) ·
[Freud, *Formulations on the Two Principles of Mental Functioning*](https://web.english.upenn.edu/~cavitch/pdf-library/Freud_Two_Principles.pdf#page=4)

`MindState` conserva hasta cuatro fuentes de comida observadas, el ideal
del oficio, los compromisos de trabajo y la última evaluación por tipo. El
ideal de compartir reutiliza el historial de escasez. Recibir y consumir
dos cesiones de una misma figura puede producir una identificación con su
rasgo de compartir. El juego registra la figura e incorpora el rasgo al ideal
del receptor. La identificación se aplica una vez por colono.
[Freud, *Psicología de las masas y análisis del yo*, «La identificación»](https://www.freudedition.net/werke/vii-la-identificacion/druckschrift)

Si el colono cede sin alternativa y el deseo de reservar la comida para sí
entra en conflicto con su ideal, el yo puede reprimir esa representación.
En una decisión posterior, con una ración accesible como máximo, el retorno
de lo reprimido favorece la recolección ordinaria como salida sustitutiva.
La representación sigue activa si se cancela la recolección y se tramita
cuando la tarea produce comida. Los valores y los umbrales pertenecen a la
simulación. H2 guarda ambos procesos junto con los trabajos y sus rutas.
[Freud, *Repression*](https://www.loc.gov/exhibits/freud/ex/70.html)

`ActionPlan` coordina pasos con estados `RUNNING`, `SUCCEEDED` y `FAILED`, y una
operación explícita de cancelación. Las razones de fallo son datos del modelo.

```text
Intención de contribuir a una obra: construir cama
  → reclamar trabajo
  → reservar madera y destino
  → ir al almacén
  → recoger madera
  → ir a la obra
  → entregar material
  → aportar trabajo
  → terminar y liberar reservas
```

Una ruta imposible, una herida incapacitante o un destino destruido pueden
interrumpir el plan. El trabajo conserva el material ya entregado y el progreso
válido; cancelar una acción no revierte hechos que ya ocurrieron.

## Animales e instinto

`SpeciesDefinition` establece alimento admitido, umbrales de necesidades, radio
de percepción y reglas de deambulación. `AnimalController` aplica una máquina de
estados con prioridades fijas: peligro cercano → huir; hambre → buscar alimento;
cansancio → descansar; en otro caso → deambular o esperar.

Las transiciones dependen de estímulos y condiciones comprobables. Si no hay
alimento accesible, el estado informa el bloqueo y programa un reintento acotado.
El alimento se consume mediante las mismas reglas de cantidad y reservas del mundo.
El inspector expone el instinto activo. El primer alcance cubre una especie;
caza compleja, domesticación y entrenamiento quedan para una ampliación futura.

## Reservas e invariantes de recursos

`WorkReservations` asocia una reserva activa al ID de cada colono. La economía
consulta las reservas para calcular las cantidades retirables y el espacio
disponible. La colonia actualiza la reserva cuando cambia el trabajo del colono.
Los accesos a camas y puestos de trabajo se validan al elegir o reanudar la tarea.

- Cantidad disponible = cantidad existente menos reservas activas compatibles.
- La adquisición de un conjunto necesario para una operación es atómica respecto
  de esa operación; si falla, no quedan adquisiciones parciales sin gestionar.
- Reservar material no lo consume. Recogerlo transfiere la cantidad entre ubicaciones.
- Consumir o transformar material valida y confirma el cambio una sola vez.
- Transferir exige validar capacidad, origen, destino y propiedad de la reserva.
- Cancelar, morir o perder el destino libera o invalida las reservas afectadas.
- Una partida cargada debe mantener estas mismas invariantes.

Invariantes centrales: cantidades no negativas, ausencia de doble consumo,
capacidad respetada y un único agente asignado a un trabajo exclusivo.

## Espacio y navegación

El mapa es 2D cenital, finito y de un solo nivel. Usa coordenadas enteras `(x, y)`
y capas separadas para terreno, pisos, estructuras u obstáculos, pilas, agentes,
zonas y planos. Las capas frecuentes se indexan mediante `y * width + x`.
Las entidades de varias casillas mantienen una huella y un único ID.

La navegación usa A* en cuatro direcciones con distancia Manhattan. A igual costo
estimado, prioriza la menor distancia restante y luego el orden de descubrimiento.
Cada colono explora hasta 256 casillas por tick hacia su destino. La búsqueda por
origen se reutiliza para comprobar accesibilidad y comparar tiempos de viaje.
Terreno, paredes y puertas determinan el acceso según el agente. Los ciudadanos
pueden abrir puertas. Un agente sin esa capacidad solo cruza las abiertas.
Cada paso se revalida antes de cruzar.

Los objetos tienen ubicación única en el suelo, inventario de ciudadano u obra.
Las zonas de acopio organizan las pilas físicas. Construir requiere validar una
huella, entregar materiales y completar trabajo; terminar o desmontar actualiza
ocupación, navegación y habitaciones. Los agentes pueden compartir casillas de
paso, mientras los puntos de trabajo y uso se reservan.

Las reglas detalladas y el escenario de aceptación están en
[Mapa 2D, objetos y construcción](MAPA_Y_CONSTRUCCION.md).

Los gráficos pueden interpolar entre posiciones lógicas. La visibilidad de una
entidad no determina si sus necesidades, trabajos o consecuencias siguen avanzando.

## Tiempo y orden de ejecución

El reloj avanza en ticks enteros. La velocidad de reproducción controla cuántos
ticks se ejecutan por tiempo real, sin alterar sus reglas.

Orden inicial de fases:

1. Aplicar los comandos técnicos pendientes en su secuencia validada.
2. Actualizar necesidades y procesos cuyo próximo vencimiento corresponda.
3. Evaluar deseos, intenciones e instintos que deban actualizarse.
4. Reclamar trabajos y adquirir reservas.
5. Ejecutar movimiento y acciones.
6. Resolver sus consecuencias y cerrar los hechos del tick.
7. Publicar cambios y diagnósticos operativos para los inspectores.

Los sistemas tienen frecuencias independientes. Los cambios estructurales se
aplican en límites definidos, sin modificar colecciones que se están recorriendo.
Los nuevos comandos entran en una fase definida de la cola para evitar ejecución
recursiva imprevisible. La fase narrativa se incorpora únicamente post-MVP.

La reproducción bajo la misma versión requiere estado inicial, secuencia de
comandos, estados aleatorios, orden de iteración y reglas numéricas controlados.
Una semilla aislada no garantiza determinismo. La igualdad entre plataformas
distintas se verificará antes de prometerla.

## Eventos operativos del MVP

Un evento registra algo que ya ocurrió. `ItemTransferred` se emite después de
confirmar una transferencia válida. Otros ejemplos son `JobBlocked`,
`JobCompleted` y `AnimalStateChanged`.

El evento contiene tick, tipo, entidades involucradas, datos operativos y, cuando
corresponda, ID del trabajo. Sirve para inspección y diagnóstico.
El registro es acotado y no se interpreta como trama ni se convierte en crónica.

## Memoria social y relaciones — Segunda iteración post-MVP

Los siguientes elementos se agregan después de cerrar el MVP. La base narrativa
amplía los hechos relevantes con IDs y referencias a causas verificables para
conectar acontecimientos sin afirmar causalidades que no se registraron.

Un recuerdo contiene tipo, hecho de origen, protagonista relacionado, intensidad,
momento y vencimiento o regla de decaimiento. La personalidad modifica su efecto.
Los recuerdos tienen límites y reglas de agregación para evitar crecimiento indefinido.

Las relaciones son dirigidas y dispersas: Ana puede confiar en Bruno sin que
Bruno confíe en Ana. Solo se crean entradas cuando existe una relación significativa.
Los campos iniciales son confianza, afecto y resentimiento. Sus efectos participan
en decisiones concretas, como a quién ayudar.

El registro conserva hechos narrativos seleccionados. No registra cada paso de
movimiento ni necesita almacenar todos los eventos desde el inicio de la partida.
Los hechos referidos por recuerdos o crónicas vigentes deben conservarse o resumirse
sin dejar referencias rotas.

## Director y crónica — Segunda iteración post-MVP

El director observa métricas de reservas, salud, conflictos y presión reciente.
Un incidente define condiciones, peso de selección, costo o intensidad, efectos
y tiempo mínimo antes de repetirse. Primero se filtran los incidentes válidos;
después se elige entre ellos con el azar controlado.

El director propone órdenes futuras y no evita la validación del dominio.
La crónica presenta hechos confirmados y sus consecuencias registradas. Las
plantillas de texto y los vínculos entre protagonistas se incorporan en esta
segunda iteración como base y alternativa al texto generado por el LLM.

Cadena de referencia futura, fuera del alcance del MVP:

```text
Tormenta confirmada
  → daño real al almacén
  → pérdida real de comida
  → hambre y decisiones bajo escasez
  → Bruno comparte con Ana
  → recuerdo y confianza de Ana
  → cambio en la disposición a ayudar a Bruno en una situación posterior
```

## LLM — Segunda iteración post-MVP

La integración del LLM está planificada para después de completar y validar M6.
El MVP funciona mediante intenciones, oficios e instintos. La segunda iteración
incorpora la base social y narrativa antes de integrarla con el modelo.

Un adaptador `narrative-ai` recibe contexto seleccionado del mundo y devuelve
texto o propuestas estructuradas. Depende de contratos del núcleo; `simulation`
permanece independiente de SDKs, proveedores y llamadas de red o inferencia.

```text
Hechos y relaciones → contexto seleccionado → LLM
LLM → propuesta → validación contra el mundo actual → cambio programado
Cambio aplicado → hechos confirmados → crónica y continuación del arco
```

`StoryArc` conserva participantes, hechos de origen, conflicto, etapa actual,
escenas posibles, condiciones de avance, abandono y vencimiento. El modelo propone
oportunidades y continuaciones; los agentes, las reglas y el jugador determinan
lo que efectivamente ocurre. Cada propuesta se limita a mecánicas implementadas.
Los colonos responden según sus propias intenciones y los animales según sus instintos.

Las consultas son ocasionales y asíncronas, con presupuesto y vencimiento. Una
respuesta puede llegar con contexto desactualizado y debe revalidarse antes de
aplicarse. La ausencia del modelo conserva la ejecución mediante reglas y plantillas.
La crónica referencia hechos confirmados; los futuros diálogos reciben únicamente
el conocimiento disponible para su personaje. La validación de un esquema no
garantiza por sí sola la fidelidad semántica del texto generado.

El guardado post-MVP agrega arcos, propuestas aceptadas, textos y cambios
programados con su tick de incorporación e identidad para evitar duplicados.
La reproducción usa las salidas aceptadas registradas: una semilla no asegura
que una nueva consulta al modelo devuelva el mismo resultado.

La elección entre modelo local y API, proveedor y presupuestos se resuelve al
iniciar esta iteración. El primer experimento cubre crónicas y un arco de Ana y
Bruno; los diálogos se consideran una ampliación posterior dentro de la iteración.

## Persistencia

Al fundar, al llegar a un múltiplo del intervalo de autoguardado o al aplicar una
orden en pausa, `ColonySession` ofrece un estado consistente a `ColonySaveWriter`.
El intervalo predeterminado es de diez ticks y se puede configurar al iniciar
el escritorio. El escritor confirma cambios en segundo plano y conserva el
estado pendiente más reciente mientras escribe. El guardado manual y la salida
esperan que se confirme el estado actual, aunque esté entre dos múltiplos.
La copia que recibe el escritor aísla la transacción del mundo mutable.

Cada partida tiene su archivo H2 `.mv.db`. Al guardar se usa `WRITE_DELAY=0` y
se cierra la conexión al terminar la operación. Un fallo previo
al commit conserva el último estado confirmado; la copia y exportación del archivo
se realizan una vez cerrado. La base es persistencia: la simulación activa permanece
en memoria y no ejecuta consultas SQL por cada acción o tick.

`SaveRepository` define el contrato que implementa `H2SaveRepository`. El adaptador usa JDBC
directo con `com.h2database:h2:2.5.252`, que contiene el motor embebido. Las clases
de acceso a la base quedan dentro de `persistence`. El núcleo exporta y restaura
instantáneas explícitas y no depende de JDBC, H2 ni bibliotecas gráficas.

`WorldTables` guarda mapa, reloj, metadatos y órdenes programadas.
`CatalogTables` guarda las reglas de la partida. `ColonyTables` coordina
construcción, recursos, habitantes, inventario, trabajo, navegación,
relaciones, crónica y trueque. El adaptador compara filas por identidad y
aplica altas, cambios y bajas con sentencias preparadas en una transacción.
`item_stacks` conserva la identidad de cada pila y `stack_locations` registra
su ubicación. Antes de reasignar ubicaciones, la transacción libera las
reservas y posiciones afectadas. La navegación conserva la búsqueda A*,
el trayecto restante y el progreso del paso en curso.

El primer guardado crea las tablas antes de iniciar la transacción de datos,
porque H2 confirma DDL implícitamente. Al cargar se validan las referencias e
invariantes y se reconstruyen los índices derivados, las habitaciones y los
resultados de búsqueda por origen. El adaptador lee los esquemas 24 a 30 y
confirma la actualización a v30 junto con los datos del siguiente guardado.

## Rendimiento y evolución

Primero se busca claridad y corrección con ejecución secuencial. Después se miden
tiempo por sistema, rutas, asignaciones, memoria retenida y costo de guardado.

Las optimizaciones posibles incluyen índices, actualización escalonada, cachés
con invalidación, arrays para datos frecuentes y menor frecuencia de decisiones.
Las tareas paralelas futuras deben trabajar sobre entradas estables y devolver
resultados aplicados en un orden definido por el hilo de simulación.

La escala social final se decide según esas mediciones. Reducir el detalle de
parte de la población implica una decisión de diseño explícita; ocultar personajes
fuera de cámara por sí solo no justifica cambiar sus reglas de simulación.

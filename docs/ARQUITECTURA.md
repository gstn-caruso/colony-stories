# Modelo de dominio y arquitectura

Este documento describe la arquitectura objetivo. El circuito jugable usa los
módulos `desktop`, `application`, `simulation` y `persistence`. El escenario técnico de M0
también se puede ejecutar con `headless`. Para el alcance de la entrega y los
comandos de ejecución, ver el [README](../README.md).

El MVP usa reglas sencillas: los ciudadanos siguen órdenes explícitas o tareas
de su rol y los animales actúan por instinto. Personalidad, memoria social,
relaciones, director narrativo, crónicas y LLM pertenecen a la segunda iteración
post-MVP. El registro operativo del MVP permite inspeccionar acciones y errores,
sin generar historias ni relatos mediante plantillas.

## Límites y dependencias

La aplicación será un monolito modular. El núcleo puede avanzar una partida sin
abrir una ventana y sin consultar el reloj real.

```text
desktop ─────> application, simulation, persistence
headless ────> application
application ─> simulation, persistence
persistence ─> simulation
```

- `simulation`: mundo, catálogo de definiciones, ciudadanos, animales, trabajos,
  reglas, órdenes, eventos operativos e instantáneas. No importa clases de libGDX ni hace I/O.
- `application`: objetos que implementan la interfaz funcional
  `UseCase<Input, Output>` y concentran cada interacción para coordinar simulación y persistencia.
  Los paquetes siguen las funcionalidades de colonias, construcción, economía,
  roles, inspección, reproducción y escenarios técnicos. La interfaz común vive en `com.colonystories`.
- `headless`: interpreta argumentos, compone el repositorio y ejecuta los interactores
  de escenarios técnicos para mostrar diagnósticos sin gráficos.
- `desktop`: representación e interacción mediante libGDX; traduce entradas en llamadas a interactores.
- `persistence`: guarda/carga instantáneas en H2 embebido mediante
  `SaveRepository`; encapsula el acceso a la base y no decide reglas del juego.
  El cargador de contenido declarativo se incorpora en M4.

La presentación consulta una vista de lectura del estado y no modifica entidades
directamente. El hilo de simulación es el único que aplica cambios inicialmente.

Cada funcionalidad define sus claves tipadas, entradas y resultados, y registra
sus operaciones en `UseCases`. `desktop.Main` conecta el repositorio H2 con los
casos de uso e inyecta el registro en la UI. El registro ejecuta la operación
asociada a cada clave. Las decisiones pertenecen al paquete de la funcionalidad.
Para conectar nuevas operaciones, agregá el paquete, registralas en `Main` y
usá sus claves tipadas desde la UI.

Economía publica casos de uso para designar tareas y consultar su estado. El
mapa, el inspector y el paisaje del menú consumen el resultado de `ReadEconomy`.
La vista de lectura usa la instantánea inmutable ya capturada para consultar
los recursos, cultivos y acopios.

## Estado del mundo

`WorldState` contiene:

| Parte | Estado principal |
| --- | --- |
| `SimulationClock` | Tick actual y frecuencias programadas |
| `WorldMap` | Dimensiones, terreno, pisos, ocupación, regiones y habitaciones |
| `AgentStore` | Ciudadanos y animales con sus estados y controladores respectivos |
| `StructureStore` | Paredes, puertas, muebles, huellas y estado |
| `NaturalResourceStore` | Árboles, rocas y plantas con cantidades finitas |
| `ConstructionStore` | Planos, materiales entregados y progreso de obra |
| `ZoneStore` | Áreas de acopio con filtros y prioridad |
| `ItemStore` | Pilas de objetos y ubicaciones |
| `JobBoard` | Trabajos disponibles, asignación y progreso |
| `ReservationLedger` | Recursos, cantidades, lugares y propietarios de reservas |
| `CommandQueue` | Órdenes pendientes con orden estable |
| `RandomState` | Estado de los generadores aleatorios utilizados |

También conserva el próximo ID, las asignaciones de rol, las órdenes activas,
las pausas por necesidades y el estado de ejecución necesario para continuar.
Los índices y cachés derivados se reconstruyen cuando sea posible.

Los IDs son estables, únicos durante la partida y no se reutilizan. Una entidad
que pierde su destino debe resolver esa ausencia explícitamente. Destruir un
edificio cancela o invalida sus trabajos y reservas mediante una operación del dominio.

## Definiciones e instancias

El catálogo mantiene definiciones inmutables por ID: `TerrainDefinition`,
`FloorDefinition`, `StructureDefinition`, `NaturalResourceDefinition`,
`ItemDefinition`, `RoleDefinition` y `SpeciesDefinition`.
Los rasgos sociales y los incidentes narrativos se agregan post-MVP.

Una instancia almacena el ID de su definición y sus propios valores variables.
Por ejemplo, una pila de pan tiene cantidad y ubicación; su nutrición
base y límite de apilado se consultan en la definición compartida.

El cargador valida IDs duplicados, referencias ausentes, cantidades y condiciones
inválidas antes de iniciar una partida. La versión de contenido acompaña al guardado.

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
 ├── OrderQueue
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

No hace falta una jerarquía de subclases para cada oficio o personalidad. Un
constructor, un transportista y un recolector se diferencian por su rol y los trabajos permitidos.
El primer diseño puede usar campos tipados; un registro dinámico de componentes
o un ECS completo solo se incorpora si existe una necesidad demostrada.

`CitizenController` y `AnimalController` comparten la ejecución de acciones y
la navegación, pero seleccionan sus acciones con reglas diferentes. Los animales
no tienen una cola de órdenes de ciudadano ni reclaman trabajos por rol.

## Objetivos, trabajos y acciones

Una orden del jugador solicita una tarea concreta. Un rol define qué trabajos
puede reclamar automáticamente un ciudadano y en qué prioridad. Un trabajo es
una solicitud compartida del mundo: transportar material o construir una cama.
Una acción es un paso ejecutable: desplazarse, recoger, entregar o consumir.

La selección de los ciudadanos sigue prioridades explícitas:

1. Si una necesidad cruza un umbral crítico, pausar la tarea y aplicar la regla
   de comer o descansar; después revalidar y reanudar la orden pendiente.
2. Ejecutar la siguiente orden explícita válida del jugador.
3. En ausencia de órdenes, reclamar un trabajo permitido por el rol.
4. Si no hay trabajo permitido, esperar.

Una orden dirigida puede asignar una tarea fuera del rol si el ciudadano tiene
la capacidad necesaria; el rol limita la selección automática. Una orden
bloqueada informa el motivo y se suspende, reintenta o cancela según su regla.
Los trabajos del rol se ordenan por prioridad fija y después por un ID estable.
No se utiliza selección por utilidad, personalidad ni interpretación narrativa.

El ciudadano conserva la tarea mientras siga siendo válida. Un cambio de rol
revalida el trabajo automático actual; una orden cancelada libera sus reservas.

`ActionPlan` coordina pasos con estados `RUNNING`, `SUCCEEDED` y `FAILED`, y una
operación explícita de cancelación. Las razones de fallo son datos del modelo.

```text
Orden o trabajo del rol: construir cama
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

`ReservationLedger` es la autoridad para reclamar una pila, una cantidad, una cama,
una posición de trabajo o un trabajo. Cada reserva tiene propietario y token.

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

La navegación inicial usa A* en cuatro direcciones. Terreno, paredes y puertas
determinan el acceso según el agente; los ciudadanos pueden abrir puertas y los
animales solo cruzan las abiertas. La búsqueda tiene presupuesto y reintentos
acotados. Cada paso se revalida; cambiar un obstáculo provoca recálculo o bloqueo.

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

1. Aplicar órdenes pendientes, ordenadas y validadas.
2. Actualizar necesidades y procesos cuyo próximo vencimiento corresponda.
3. Evaluar órdenes, tareas de rol e instintos que deban actualizarse.
4. Asignar trabajos y adquirir reservas.
5. Ejecutar movimiento y acciones.
6. Resolver sus consecuencias y cerrar los hechos del tick.
7. Publicar cambios y diagnósticos operativos para los inspectores.

Los sistemas tienen frecuencias independientes. Los cambios estructurales se
aplican en límites definidos, sin modificar colecciones que se están recorriendo.
Las nuevas órdenes entran en una fase definida de la cola para evitar ejecución
recursiva imprevisible. La fase narrativa se incorpora únicamente post-MVP.

La reproducción bajo la misma versión requiere estado inicial, secuencia de
órdenes, estados aleatorios, orden de iteración y reglas numéricas controlados.
Una semilla aislada no garantiza determinismo. La igualdad entre plataformas
distintas se verificará antes de prometerla.

## Eventos operativos del MVP

Una orden solicita algo; un evento registra algo que ya ocurrió. `ItemTransferred`
se emite después de confirmar una transferencia válida, nunca al proponerla.
Otros ejemplos son `OrderBlocked`, `JobCompleted` y `AnimalStateChanged`.

El evento contiene tick, tipo, entidades involucradas, datos operativos y, cuando
corresponda, ID de la orden o del trabajo. Sirve para inspección y diagnóstico.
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
El MVP funciona mediante órdenes, roles e instintos y no tiene director narrativo
ni crónica. La segunda iteración incorpora primero la base social y narrativa y
después su integración con el modelo.

Un adaptador `narrative-ai` recibe contexto seleccionado del mundo y devuelve
texto o propuestas estructuradas. Depende de contratos del núcleo; `simulation`
permanece independiente de SDKs, proveedores y llamadas de red o inferencia.

```text
Hechos y relaciones → contexto seleccionado → LLM
LLM → propuesta → validación contra el mundo actual → orden futura
Orden ejecutada → hechos confirmados → crónica y continuación del arco
```

`StoryArc` conserva participantes, hechos de origen, conflicto, etapa actual,
escenas posibles, condiciones de avance, abandono y vencimiento. El modelo propone
oportunidades y continuaciones; los agentes, las reglas y el jugador determinan
lo que efectivamente ocurre. Cada propuesta se limita a mecánicas implementadas
y respeta las prioridades de órdenes, roles y reglas de los animales.

Las consultas son ocasionales y asíncronas, con presupuesto y vencimiento. Una
respuesta puede llegar con contexto desactualizado y debe revalidarse antes de
aplicarse. La ausencia del modelo conserva la ejecución mediante reglas y plantillas.
La crónica referencia hechos confirmados; los futuros diálogos reciben únicamente
el conocimiento disponible para su personaje. La validación de un esquema no
garantiza por sí sola la fidelidad semántica del texto generado.

El guardado post-MVP agrega arcos, propuestas aceptadas, textos y órdenes
resultantes con su tick de incorporación e identidad para evitar duplicados.
La reproducción usa las salidas aceptadas registradas: una semilla no asegura
que una nueva consulta al modelo devuelva el mismo resultado.

La elección entre modelo local y API, proveedor y presupuestos se resuelve al
iniciar esta iteración. El primer experimento cubre crónicas y un arco de Ana y
Bruno; los diálogos se consideran una ampliación posterior dentro de la iteración.

## Persistencia

La simulación genera una instantánea en un límite consistente de tick, una vez
cerradas las consecuencias. La instantánea copia los datos mutables necesarios
para continuar, incluidos arrays del mapa y colecciones. Un único escritor de
`persistence` guarda esa copia completa en H2 mediante sentencias preparadas y una
transacción. El guardado se confirma después del commit. El adaptador inicial es
síncrono; su ejecución mediante una cola acotada en segundo plano queda para M4.

Cada partida tiene su archivo H2 `.mv.db`. Al guardar se usa `WRITE_DELAY=0` y
se cierra la conexión al terminar la operación. Un fallo previo
al commit conserva el último estado confirmado; la copia y exportación del archivo
se realizan una vez cerrado. La base es persistencia: la simulación activa permanece
en memoria y no ejecuta consultas SQL por cada acción o tick.

`SaveRepository` encapsula el esquema y el controlador. El adaptador usa JDBC
directo con `com.h2database:h2:2.5.252`, que contiene el motor embebido. Las clases
de acceso a la base quedan dentro de `persistence`. El núcleo exporta y restaura
instantáneas explícitas y no depende de JDBC, H2 ni bibliotecas gráficas.

El esquema inicial usa `world_metadata`, `map_cells` y `pending_commands`.
La versión 2 agrega `colony`, `colony_tiles`, `buildings` y `colonists`. Las
reservas de origen, cantidad, destino y puesto se guardan con el trabajo de su
propietario. Las rutas se recalculan desde la posición guardada. Los escenarios
de versión 1 se pueden leer y pasan a versión 2 en su siguiente guardado.
La creación de tablas ocurre antes de la transacción de datos, porque H2 confirma
DDL implícitamente. La [sección de persistencia del plan](../PLAN.md#persistencia-con-h2)
fija el flujo y el alcance implementado.

En el MVP se incluyen versión, contenido, reloj, próximo ID, estados aleatorios,
entidades, roles, colas de órdenes, pausas por necesidades, planes, trabajos,
reservas y estados de instinto. Se guarda el mapa modificado con terreno, pisos,
estructuras, puertas, recursos, pilas, zonas y obras; la semilla sola no lo sustituye.
Los índices derivados, habitaciones y cachés de rutas se reconstruyen y validan
al cargar. La segunda iteración amplía el esquema con recuerdos, relaciones,
arcos, director e incidentes narrativos.

Antes de publicar el mundo cargado se verifican todas sus referencias e invariantes.
El formato debe distinguir una versión incompatible de un archivo dañado y definir
qué versiones anteriores pueden migrarse. La primera implementación puede rechazar
versiones incompatibles con una explicación clara.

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

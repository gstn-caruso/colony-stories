# Plan de desarrollo

Esta hoja de ruta conserva los hitos del diseño inicial. La primera entrega
jugable ya incluye el mapa de 64 × 64, dos colonos, tala, transporte, cabaña,
depósito, reparaciones y guardado H2 desde el escritorio. El alcance entregado,
los controles y las pruebas se describen en el [README](README.md).

## Punto de cierre de M0

- Implementados `simulation`, `persistence` y `headless` con Gradle Wrapper.
- La demo de M0 se sigue ejecutando con las versiones indicadas en el README.
- Se guarda terreno, dimensiones, nombre, reloj, IDs, semilla, estado del azar
  y órdenes técnicas pendientes, conservando su secuencia de aplicación.
- El esquema inicial H2 versión 1 usa `world_metadata`, `map_cells` y `pending_commands`.
- Se verificaron instantáneas independientes, reproducción, continuidad después
  de cargar, reemplazo completo, rollback y rechazo de partidas inconsistentes.
- En M0, la escritura era síncrona y la captura ya producía una copia
  independiente del mundo. El escritor de escritorio se incorporó en M4.
- Los comandos para ejecutar y probar están en el [README](README.md#verificación-y-módulos).

## Objetivo del producto

Construir un juego de gestión de ciudades 2D que empieza con un asentamiento y
crece hasta una red de ciudades que compiten por recursos, mercados y rutas
entre regiones. En el primer asentamiento, cada colono decide qué hacer a partir
de sus deseos, necesidades y oportunidades. El jugador organiza la colonia
mediante cupos de oficio, designaciones, zonas y planos. Los animales actúan por
instinto.

La prioridad inicial será un circuito sencillo y controlable en una colonia
pequeña. La cantidad máxima de habitantes se decidirá con mediciones; todavía
no hay una promesa de rendimiento ni una meta de miles de personajes detallados.

### Progresión territorial y guerra comercial

- **Ciudad.** Organizar trabajadores, construir barrios y sostener cadenas de
  producción, almacenamiento y consumo. El excedente permite comerciar.
- **Varias ciudades.** Fundar nuevas ciudades y especializarlas según sus
  recursos y su demanda. Las mercancías viajan entre ellas por rutas con
  tiempos, costos y capacidad. Cada ciudad conserva su propio inventario.
- **Regiones.** Administrar una red cada vez mayor, con mercados regionales,
  rutas alternativas y puntos de paso disputados. La vista regional permite
  identificar dependencias y volver a una ciudad para corregirlas.
- **Guerra comercial.** Competir por el acceso a mercancías y compradores con
  aranceles, embargos, acuerdos preferenciales y control de los pasos comerciales.
  Los rivales pueden responder con represalias o buscar otros proveedores y
  rutas. Los efectos se ven en precios, existencias y producción de cada ciudad.

El primer episodio comercial enfrenta a Valle del Sauce y Paso del Junco. Cada
socio tiene existencias propias, consume raciones para producir madera y ofrece
un trato con un plazo de entrega distinto. Una vez despachado el primer trueque
al valle, el temor a que cierre su ruta puede aumentar la reserva que exigen los
colonos más cautelosos para aprobar un envío a Paso del Junco.

La primera aprobación a Paso del Junco tras ese despacho inicia un embargo de
diez días. El envío aprobado sigue las reglas de carga, reserva y entrega. La
Crónica registra la primera entrega de Paso del Junco o la primera obra
terminada con madera local dentro del plazo. Si coinciden, registra la obra.
Si ninguna se completa antes de la reapertura, registra la espera. Las obras
que ya estaban en marcha cuentan y el jugador conserva el control de la colonia.
En una colonia que depende del valle, la menor cantidad de madera que llega de
Paso del Junco puede dejar obras sin terminar aun después del desenlace.

## Iteraciones

- **Iteración 1 — MVP (M0–M6)**. Colonos que forman sus propias intenciones y
  animales que actúan por instinto.
- **Post-MVP:** ampliar la economía urbana al comercio entre ciudades y regiones,
  y sumar competencia comercial a partir de esos flujos.

Los colonos ya usan representaciones de fuentes de comida e ideales de compartir
y cumplir con el oficio. La identificación y el retorno de lo reprimido pueden
modificar esos ideales y la elección de tareas.
La memoria social general, las relaciones y la generación de crónicas quedan
como ampliaciones narrativas posteriores al MVP.

## Alcance del MVP

- Un mapa local 2D cenital, finito, en grilla cuadrada y con un solo nivel;
  tamaño inicial propuesto de 128 × 128 casillas y aproximadamente 10–20 ciudadanos.
- Terreno, agua, pisos, árboles, rocas, plantas comestibles y pilas de objetos.
- Calendario austral con ciclo día y noche, clima diario, huertas, frutales y gallineros.
- Paredes, puertas, camas, planos de construcción y habitaciones identificables.
- Almacenes como zonas de acopio con filtros y prioridad.
- Deseos, intenciones y oficios que orientan la elección de trabajos.
- Hambre, cansancio y estado de salud básico, con reglas por umbrales.
- Movimiento en cuatro direcciones, recolección, transporte, comida, descanso,
  construcción y desmontaje.
- Inventarios y reservas de recursos y lugares.
- Una especie animal con reglas de instinto: alimentarse, huir, descansar y deambular.
- Pausa, controles de velocidad, inspección de deseos, intenciones, roles y estados,
  y guardado/carga.

Quedan para futuras iteraciones el combate complejo, el mundo regional,
multijugador, sociedades de miles de habitantes, modding ejecutable y gráficos 3D.
También quedan para ampliaciones posteriores los efectos de los techos, niveles verticales,
fluidos y crecimiento de la vegetación silvestre.
También quedan fuera del MVP la ampliación de la personalidad, los recuerdos sociales, las relaciones,
director narrativo, incidentes con fines de trama, crónicas y generación de
historias, incluso mediante plantillas. El registro operativo de trabajos,
errores y acciones sirve para inspección y diagnóstico.

## Mapa y mundo del MVP

El mapa separa terreno, pisos, estructuras u obstáculos, objetos sueltos, agentes,
zonas y designaciones. Una casilla admite elementos compatibles de varias capas.
Las paredes bloquean; las puertas condicionan el acceso; los recursos se recogen,
transportan y consumen físicamente. Los planos crean trabajos y solo se convierten
en estructuras cuando llegan los materiales y se completa el trabajo necesario.

La especificación de capas, entidades, reglas, interfaz y escenario de aceptación
está en [Mapa 2D, objetos y construcción](docs/MAPA_Y_CONSTRUCCION.md).

## Decisiones de base

1. Kotlin/JVM 2.5.0, JDK 25 y Gradle 9.7.1 fijados. El cliente de escritorio usa
   libGDX desde M3.
2. Simulación independiente de gráficos, audio, reloj real y sistema de archivos.
3. POO con composición. Introducir estructuras orientadas a datos donde el perfil
   de ejecución muestre un costo relevante.
4. Un orden explícito de actualización y un único hilo que modifica el mundo al inicio.
5. Guardados H2 embebidos por instantánea completa, con un archivo por partida y una
   transacción por guardado. El mundo activo permanece en memoria; el MVP conserva
   solo el diagnóstico operativo necesario y no se reconstruye reproduciendo eventos.
6. Contenido definido como datos; validación de referencias al cargarlo.
7. Cada colono elige una intención según lo que quiere o necesita y lo que puede
   hacer. El oficio influye en qué trabajos considera. Las necesidades críticas
   pueden interrumpir el trabajo y los animales siguen reglas de su especie.

## Persistencia con H2

H2 2.5.252 queda elegido para las partidas del MVP, mediante su controlador JDBC
embebido. Cada partida o ranura usa un archivo, por ejemplo
`saves/partida-001.mv.db`. La simulación opera sobre las estructuras de
Kotlin en memoria. La base almacena entidades y sus vínculos por identidad.

El escritorio usa el mismo flujo para el guardado manual y el automático.

1. Capturar el estado al fundar, cada diez ticks por defecto y al aplicar una
   orden que modifica la partida en pausa.
2. Entregarlo a un único escritor en segundo plano. Mientras escribe, conserva
   el estado pendiente más reciente.
3. Aplicar las diferencias en una transacción con sentencias preparadas y
   operaciones por lotes. Confirmar el guardado después de `COMMIT`.
4. Ante fallo previo a la confirmación, revertir la transacción y conservar el
   último estado confirmado. Los guardados iniciales fallidos no se ofrecen como válidos.

Cerrar la ventana o elegir **Salir del juego** guarda en el archivo de la colonia
activa y cierra al recibir la confirmación del último cambio. Si falla, la
colonia queda en pausa y se puede reintentar. **Volver al inicio** también espera
esa confirmación. **Recuperar partida** muestra un registro por archivo con la fecha y hora
local del último guardado, con segundos. **Continuar** abre el más reciente en pausa.

El adaptador abre conexiones con `WRITE_DELAY=0` al guardar y las cierra al
terminar cada operación. H2 confirma las instrucciones DDL por separado. El
primer guardado crea las tablas y después confirma la versión, el catálogo y
la instantánea en una sola transacción.

| Tablas de H2 v30 | Contenido |
| --- | --- |
| `world_metadata`, `map_cells`, `pending_commands` | Versiones, reloj, contadores, semilla, casillas y órdenes técnicas |
| `catalog_*` | Definiciones que conserva la partida desde el primer guardado |
| `item_stacks`, `stack_locations`, `stockpile_cells` | Identidad, cantidades, procedencia, ubicación, filtros y prioridades |
| `work_assignments`, `action_plans`, `work_reservations` | Trabajos, pasos de ejecución y reservas activas |
| `buildings`, `colonists`, `food_plots` y tablas asociadas | Obras, habitantes, producción, rutas, comercio y animales |
| `trade_neighbor_inventory` | Existencias de ambos socios y registro del primer despacho a Valle del Sauce |
| `trade_pact`, `trade_votes`, `trade_ballots` | Destino, condiciones acordadas, votos por socio y temor al embargo |
| `trade_embargo` | Inicio, reapertura prevista y anticipada, primer desenlace y estado de la ruta |
| `trade_conflict`, `trade_conflict_history` | Tensión, antecedentes, tregua, oferta excepcional, plazos y hechos de la incursión |
| `trade_routes` | Socio y entregas completadas de cada puesto comercial |
| `trade_loaders`, `trade_reactions` | Personas que cargaron el envío en preparación al Junco y reacciones de los colonos |
| `raid_soldiers`, `raid_route` | Identidad, posición, próximo golpe, intercepciones y pasos pendientes de cada atacante |
| `settlement_population`, `households`, `resident_dates` | Llegadas, fechas, matrimonios, viviendas y escolaridad |
| `army_recruits`, `colony_milestones` | Instrucción, intercepciones y hechos de población y defensa |

Para el mapa inicial se usan filas por casilla. Los bloques binarios se evaluarán
solo si las mediciones justifican cambiar esa representación. El esquema usa
claves foráneas y restricciones `CHECK` de H2; esas reglas complementan la
validación del dominio al guardar y cargar.
El repositorio lista y abre partidas v24 a v32. Al cargar v24 o v25, atribuye el comercio
previo a Valle del Sauce, registra la relación si consta un despacho e incorpora
Paso del Junco con sus existencias iniciales. Conserva el inventario del valle
en v25. En v24 reconstruye sus existencias iniciales y aplica el envío
despachado que siga pendiente según su tick de llegada. En v26 recupera el
plazo original de cinco días para los embargos ya iniciados y en v27 conserva
la fecha guardada. Las partidas v24 a v27 empiezan con tensión cero. Las
partidas anteriores a v30 empiezan a registrar quién carga a partir de la
próxima entrega de raciones al puesto. En v28 a v30, los antecedentes comerciales
se reconstruyen con la crónica del conflicto y la tensión guardada. Las partidas
previas a v32 conservan sus residentes como adultos y comienzan con un ejército
vacío. El siguiente guardado exitoso confirma v32 junto con la instantánea. Si falla la
transacción, la partida anterior se puede recuperar con su versión confirmada.

**Acceso mediante JDBC:** `com.h2database:h2:2.5.252` es la dependencia de producción
del adaptador y contiene el motor embebido y su controlador JDBC. El acceso queda
encapsulado tras `SaveRepository` y `H2SaveRepository` en `persistence`;
`simulation` solo produce o restaura instantáneas y no importa JDBC ni H2.
Se usa JDBC directo; no se incorporan servidor, Spring ni ORM.

Referencias: [H2 embebido](https://www.h2database.com/html/features.html#database_url),
[JDBC DriverManager](https://docs.oracle.com/en/java/javase/21/docs/api/java.sql/java/sql/DriverManager.html)
y [configuración H2](https://www.h2database.com/html/commands.html#set_write_delay).

## M0 — Base ejecutable sin ventana

- [x] Crear Gradle Wrapper y fijar las versiones del JDK y del build.
- [x] Crear los módulos `simulation` y `headless`.
- [x] Definir IDs, reloj lógico, catálogo inicial de terrenos y estado del mundo.
- [x] Incorporar `WorldMap` con dimensiones, coordenadas y terreno; crear un mapa
      pequeño de prueba definido a mano, sin depender del renderizado.
- [x] Incorporar un generador aleatorio con estado explícito y guardable.
- [x] Crear órdenes técnicas con validación y una secuencia estable de ejecución.
- [x] Ejecutar un escenario pequeño durante una cantidad configurable de ticks.

Aceptación: el proyecto compila, ejecuta un escenario sin entorno gráfico y dos
ejecuciones con el mismo estado inicial, versión, semilla y órdenes producen
el mismo estado lógico final. Documentar los comandos reales de build y ejecución.

## M1 — Deseos, intenciones y oficios

El juego ya permite abrir puestos de Recolección, Tala, Agricultura, Transporte
y Construcción. Los colonos cubren las vacantes según sus preferencias, su
experiencia y la distancia al trabajo. Las partidas conservan los cupos y la
experiencia por oficio.

- [x] Crear dos ciudadanos con posición, carga y oficio.
- [x] Incorporar cupos de oficio que los colonos cubren según sus preferencias y experiencia.
- [x] Elegir entre tareas alcanzables por interés, experiencia, distancia por
      ruta y orden estable de los oficios. Las condiciones de cada tarea, como
      la madurez de una cosecha, definen cuándo aparece entre las opciones.
- [x] Cada colono comienza con una osadía de 1 a 3 según la semilla y su ID. La
      escala va de 0 a 4. Si tiene trabajo de su oficio, exige a otro 3 niveles
      más de interés con osadía de 0–1, 2 niveles con osadía de 2 y 1 nivel con
      osadía de 3–4. Si su oficio se queda sin trabajo, puede ayudar en otro.
- [x] Un éxito fuera del oficio suma 1 de osadía y abandonar por pérdida de ruta
      resta 1. Cada tarea cuenta una vez, incluido el transporte completo.
      Las cancelaciones y las interrupciones por hambre conservan la osadía.
- [x] Con hambre crítica, reservar una ración accesible, pausar el trabajo y
      revalidarlo después de comer. Si el trabajo dejó de ser viable, elegir
      otro alcanzable o esperar.
- [x] Introducir un trabajo de transporte, una pila de recursos y reservas por cantidad.
- [x] Ejecutar acciones con finalización, fallo e interrupción explícitos.
- [x] Liberar las reservas al abandonar un trabajo y revalidarlo si cambia el oficio.
      La reasignación manual libera el trabajo anterior. Cerrar un cupo deja
      continuar el trabajo vigente mientras siga siendo viable.
- [x] Mostrar la actividad, su motivo y la osadía en el inspector.
- [x] Guardar el ajuste de osadía y los motivos activo y pausado en H2.

El escenario de elección usa dos colonos con el mismo oficio, los mismos
intereses y las mismas oportunidades. El cauto tala y el osado elige cosechar
cuando hay una huerta madura. El transporte conserva la cantidad total incluso
al perder una ruta. El escenario de hambre compara la partida continua y la
recuperada cuando el trabajo anterior sigue disponible o se cancela durante la pausa.

## M2 — Mapa, recursos y construcción

### M2.1 — Terreno, ocupación y rutas

- [x] Completar el mapa por capas con terreno, pisos, estructuras, objetos, zonas y planos.
- [x] Definir suelo edificable, costos de terreno y agua no transitable.
- [x] Generar un mapa sencillo por semilla con zona inicial y recursos accesibles.
- [x] Implementar A* en cuatro direcciones con hasta 256 casillas exploradas por
      colono y tick. La búsqueda queda pendiente, encuentra una ruta o determina
      que el destino es inaccesible.
- [x] Revalidar pasos y actualizar rutas al cambiar el terreno, construir,
      desmontar o cambiar el estado efectivo de una puerta.
- [x] Aplicar la capacidad de abrir puertas al calcular el paso. Los colonos pueden
      abrirlas y los agentes sin esa capacidad solo cruzan puertas abiertas.
      Los animales individuales siguen en M5.
- [x] Guardar la búsqueda pendiente, la ruta restante y el progreso del paso en H2.

### M2.2 — Objetos, extracción y acopios

- [x] Modelar pilas por tipo, cantidad, límite y ubicación única; dividir y combinar sin pérdidas.
- [x] Completar el transporte con reservas de origen y capacidad en destino.
- [x] Definir zonas de acopio por área, con filtros y prioridad; sin duplicar objetos en otro inventario.
- [x] Crear trabajos de recolección de árboles, rocas y plantas para el rol recolector.
- [x] Confirmar extracción y devolución solo cuando exista lugar para sus productos.

### M2.3 — Obras, estructuras y habitaciones

- [x] Separar asignación del trabajo, reservas y plan de acciones del agente.
- [x] Colocar planos validados por terreno, límites, huella y orientación.
- [x] Construir paredes, puertas, pisos y camas con entrega de materiales y trabajo.
- [x] Reservar puntos de interacción alcanzables; verificar que el cierre de obra no ocupe agentes ni objetos.
- [x] Cancelar obras y desmontar estructuras conservando los materiales correspondientes.
- [x] Identificar habitaciones delimitadas por paredes y puertas y distinguir el exterior.

### M2.4 — Necesidades básicas

- [x] Añadir hambre, cansancio y salud básica con reglas sencillas de estado.
- [x] Comer y descansar por umbrales, pausando y revalidando la intención previa
      y usando comida o una cama reservada.

Aceptación: se puede extraer madera y piedra, acopiarlas y construir un recinto
con puerta, piso y cama. La obra consume una sola vez los materiales y no crea
solapamientos inválidos. Las paredes, el agua y las puertas afectan correctamente
las rutas. Bloqueos, cancelaciones y desmontajes conservan recursos y liberan
reservas. El escenario completo está en la especificación del mapa.

## M3 — Primera interacción gráfica

- [ ] Crear el módulo `desktop` con libGDX.
- [ ] Dibujar por capas terreno, pisos, estructuras, pilas, planos, zonas y agentes
      con recursos gráficos provisionales y grilla opcional.
- [ ] Añadir cámara con desplazamiento y zoom, selección de casillas y entidades.
- [ ] Previsualizar huellas, rotar muebles y explicar las ubicaciones inválidas.
- [ ] Trazar paredes y pintar pisos, recolección y zonas de acopio por área.
- [ ] Gestionar obras, desmontajes y puertas desde el mapa.
- [x] Gestionar cupos de oficio desde el panel de habitantes.
- [ ] Implementar pausa y velocidades sin cambiar las reglas del mundo.
- [ ] Inspeccionar necesidades, deseos, intención, oficio, tarea y acción actual.
- [ ] Inspeccionar capas de casilla, cantidades, filtros, materiales entregados y progreso de obra.
- [ ] Mostrar el motivo de una decisión y sus bloqueos.
- [x] Mostrar en el inspector **Aparato psíquico** los cálculos de la última ración,
      la elección de trabajo y el descanso, con sus alternativas y consecuencias.

El jugador puede organizar y observar la colonia desde una ventana. Al aplicar
la misma secuencia de designaciones y comandos, la simulación con ventana y sin
ventana alcanza el mismo estado lógico al llegar al mismo tick.

## M4 — Contenido y persistencia

- [x] Crear el módulo `persistence`, dependiente de `simulation`.
- [x] Definir `SaveRepository` y el adaptador H2 embebido, con versión fijada.
- [x] Definir instantáneas inmutables iniciales y metadatos de esquema y contenido.
- [x] Verificar los paquetes finales en las plataformas de escritorio objetivo.
  - [x] Linux x64. Fundar una colonia, cerrar la ventana y recuperarla en pausa.
  - [x] Ejecutar el lanzador de Windows x64 con Temurin para Windows bajo Wine 10.0
        y completar el mismo recorrido.
  - [x] Windows x64 nativo con Temurin 25 y Mesa llvmpipe. Verificar el bloqueo
        entre dos instancias y recuperar en pausa el último tick tras `WM_CLOSE`.
        [Ejecución de Windows](https://github.com/gstn-caruso/colony-stories/actions/runs/47678669560/job/146174316909)
- [x] Capturar copias independientes en un límite de tick y guardarlas mediante
      un único escritor en segundo plano, sin consultar el mundo mutable durante la escritura.
- [x] Guardar automáticamente desde la fundación, en un intervalo configurable y
      al aplicar órdenes en pausa. Verificar el cierre con cambios pendientes y el reintento tras un fallo.
- [x] Ordenar las partidas por la fecha de su último guardado y restaurarlas en pausa.
- [x] Guardar reloj, IDs, entidades, roles, intenciones, trabajos, reservas, planes,
      necesidades y todos los estados aleatorios.
- [x] Guardar mapa modificado, dimensiones, semilla, pisos, estructuras, puertas,
      pilas, zonas y obras en curso; reconstruir y validar índices derivados.
- [x] Guardar las órdenes técnicas pendientes y su secuencia.
- [x] Verificar que las intenciones y tareas de M1–M2 se retomen al cargar.
- [x] Cargar el catálogo versionado mediante SQL y señalar la tabla y el ID de las definiciones inválidas.
- [x] Crear el esquema H2 inicial con claves foráneas y restricciones de terreno y metadatos.
- [x] Agregar restricciones de cantidades, ubicación y referencias de las nuevas entidades.
- [x] Confirmar el estado inicial en una transacción y aplicar después solo
      las altas, modificaciones y bajas de cada guardado.
- [x] Verificar que un fallo durante la escritura conserva el último guardado confirmado y su fecha.
- [x] Rechazar versiones de esquema o contenido incompatibles antes de reemplazar datos.
- [x] Comprobar que los archivos con versiones anteriores se omiten de la lista
      de partidas y conservan su contenido si se intenta guardar en ellos.

Aceptación: avanzar hasta T, guardar/cargar y continuar hasta T+N equivale a
avanzar sin interrupción hasta T+N. Verificar también una partida guardada durante
un transporte o una construcción. Forzar un fallo antes del commit conserva el
último estado confirmado. Una referencia inválida impide cargar con un diagnóstico
útil y sin modificar una partida activa. El guardado no mezcla entidades de ticks
distintos y no accede a las estructuras mutables del mundo desde el escritor.

## M5 — Animales por instinto

Cada gallinero terminado aloja dos ponedoras con forrajeo local y estado individual.

- [x] Definir el alimento, las necesidades y un radio de percepción de cuatro casillas.
- [x] Incorporar un controlador animal separado del controlador de colonos.
- [x] Resolver los instintos en orden de prioridad. Primero huir, luego buscar
      alimento, descansar, ir al nido y por último deambular o esperar.
- [x] Reutilizar la navegación ponderada con objetivos alcanzables y reintentos
      en un máximo de seis ticks.
- [x] Respetar paredes, agua y puertas cerradas. Esperar antes de cerrar una obra
      ocupada y adoptar gallinas sin hogar que puedan llegar a un gallinero nuevo.
- [x] Consumir y reponer forraje por casilla. Calcular la puesta por gallina y
      recoger y transportar los huevos mediante el circuito de Agricultura.
- [x] Mostrar instinto, motivo y necesidades en el inspector. Revisar en
      escritorio la selección, el manejo manual de la puerta y el retorno al anochecer.
- [x] Guardar las gallinas y el forraje en H2 y verificar la continuidad de sus
      instintos, sus rutas y la puesta.

Un animal actúa según los estímulos y umbrales de su especie. Al detectar
peligro, la huida tiene precedencia sobre alimentarse. Un destino inaccesible no bloquea su estado
indefinidamente. Guardar y cargar conserva la continuidad de su comportamiento.

## M6 — Cierre del MVP y medición

- [x] Integrar deseos, intenciones, oficios, comida, transporte, construcción,
      descanso y animales.
- [x] Completar el escenario del mapa: extraer, acopiar, construir un recinto,
      atravesar su puerta, bloquear un paso y continuar después de guardar/cargar.
- [x] Ofrecer una colonia de 12 habitantes en un mapa de 128 × 128 junto al claro inicial.
- [x] Crear escenarios de carga con 2, 12, 20 y 32 habitantes.
- [x] Medir tiempo por sistema, costo de rutas, asignaciones de memoria y tamaño de guardado.
- [x] Comparar las mediciones con el presupuesto de 6,25 ms por tick para 32× en el hardware de referencia.
- [x] Optimizar las búsquedas de ruta y repetir las mediciones.
- [x] Empaquetar una distribución de escritorio y verificar el lanzador en Linux.

Los comandos, el equipo de referencia y los resultados están en la
[medición de M6](README.md#medición-de-m6).

En una sesión de validación, el jugador abre cupos, coloca planos y designa
zonas. Los colonos deciden qué trabajos tomar y cómo cubrir sus necesidades.
Los animales actúan por instinto. El informe de rendimiento indica hardware, escenario,
población, duración y métricas, sin extrapolar resultados a escalas que no se probaron.

## Ampliación narrativa con LLM (post-MVP)

Dependencia de entrada: M0–M6 completados y MVP validado. Esta iteración incorpora
el LLM como escritor y director narrativo; la simulación conserva la autoridad
sobre hechos, recursos, decisiones de los agentes y consecuencias.

Alcance previsto:

- [ ] Incorporar primero la base social y narrativa: hechos relevantes, recuerdos
      con duración, relaciones dirigidas y condiciones de escena. Estos sistemas
      se implementan aquí y no son requisitos de los hitos del MVP.
  - [x] Decidir quién come la última ración según las cesiones recibidas y los
        recuerdos de hambre máxima. Guardar el historial y mostrar la decisión
        y sus motivos en el inspector.
- [ ] Incorporar un adaptador `narrative-ai` independiente del núcleo y del proveedor.
- [ ] Seleccionar contexto acotado: hechos confirmados, participantes, relaciones,
      recuerdos relevantes y asuntos pendientes.
- [ ] Generar crónicas basadas en los hechos y conservar sus referencias de origen.
- [ ] Incorporar `StoryArc` con participantes, hechos de origen, conflicto, etapa,
      escenas posibles, condiciones de avance, abandono y vencimiento.
- [ ] Solicitar propuestas estructuradas de escenas y continuaciones que utilicen
      mecánicas implementadas, con desenlaces abiertos a agentes y jugador.
- [ ] Validar propuestas y volver a comprobar sus condiciones contra el mundo
      actual antes de programar cambios en la colonia.
- [ ] Ejecutar consultas ocasionales y asíncronas, con límites de tiempo, frecuencia
      y consumo; mantener reglas y plantillas disponibles ante fallo o desconexión.
- [ ] Guardar el estado de los arcos, las propuestas aceptadas y los cambios
      programados con su tick de aplicación, evitando duplicarlos al cargar.
- [ ] Comparar el mismo escenario con y sin LLM: coherencia, variedad, influencia
      real de las decisiones, latencia y costo o consumo de recursos.

Los diálogos, cartas y pensamientos contextualizados podrán ampliar esta iteración
después de validar crónicas y tramas. Deben respetar el conocimiento de cada
personaje y distinguir hechos de sospechas. No se prevé consultar al LLM por
ciudadano y por tick. Los colonos responden a las oportunidades narrativas según
sus propias intenciones, y los animales siguen las reglas de su especie.

Aceptación: el escenario de Ana y Bruno produce una crónica consistente y un arco
personal que admite distintas resoluciones según las acciones del mundo. Las
propuestas inválidas o desactualizadas se descartan sin alterar el estado. Una
respuesta tardía, un fallo o la ausencia del LLM no bloquean la partida. Guardar,
cargar y reproducir una secuencia ya aceptada conserva sus efectos sin volver
a generar las mismas propuestas. La revisión de la prosa verifica fidelidad a
los hechos; el formato estructurado por sí solo no garantiza esa fidelidad.

## Estrategia de verificación

Las pruebas deben verificar reglas y resultados, con énfasis en:

- Conservación de recursos y exclusión de reservas incompatibles.
- Liberación de reservas ante fallo, cancelación, muerte o destrucción del destino.
- Ausencia de estados imposibles, como inventarios negativos o trabajos con dos propietarios.
- Reproducción de escenarios bajo la misma versión y orden de ejecución.
- Continuidad al guardar y cargar acciones en curso.
- Elección de intenciones según deseos, necesidades y oportunidades alcanzables.
- Pausa y reanudación por necesidades críticas según reglas explícitas.
- Prioridades de instinto y continuidad de estados de los animales.
- Compatibilidad de capas y huellas de varias casillas dentro de los límites del mapa.
- Rutas y acceso distintos para ciudadanos y animales ante paredes y puertas.
- Conservación de recursos al extraer, apilar, entregar, cancelar y desmontar.
- Continuidad de mapa, obras y puertas al guardar y cargar.
- Guardados H2 consistentes, reversión ante fallo y carga de versiones compatibles.

La revisión manual del MVP cubre cámara, legibilidad, selección, cupos de oficio
y motivos de las decisiones y bloqueos. Para el episodio comercial se comprueban
el temor en las votaciones, el agotamiento de existencias, los tres desenlaces,
el atraso de obras por falta de madera, la reapertura en su tick y la continuidad al recuperar antes de votar, en
tránsito y después del desenlace. La ampliación narrativa agrega pruebas de
recuerdos, relaciones y propuestas, además de la revisión de la crónica.

## Decisiones por resolver durante el desarrollo

- Frecuencia base de ticks y frecuencias de cada sistema: medir en M0–M2.
- Umbrales de hambre y cansancio, prioridades de roles e instintos: ajustar en M1–M5.
- Validación de paquetes por plataforma: M4.
- Tamaño de mapa, costos de terreno y presupuestos de búsqueda: medir en M2 y M6.
- Estilo visual e interfaz definitiva: después de validar el circuito de M3.
- Escala final y nivel de detalle social por habitante: después de M6.
- Modelo local o API, proveedor, límites de contexto y presupuesto del LLM:
  decidir al iniciar la ampliación narrativa, con mediciones sobre escenarios del MVP.
- Personalidad, relaciones, efectos y decaimiento de recuerdos: ampliación narrativa.

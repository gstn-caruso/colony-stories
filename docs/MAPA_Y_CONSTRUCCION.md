# Mapa 2D, objetos y construcción del MVP

Este documento conserva el diseño general de la primera iteración. La entrega
jugable implementa el claro de 64 × 64, la tala, las pilas físicas, el acopio,
la cabaña, el depósito, las huertas, los manzanos y el gallinero. El [README](../README.md)
describe sus reglas y controles.
La referencia es un mapa de colonia visto desde arriba, organizado en casillas,
con representación y contenido propios.

## Forma del mundo

- Un mapa local finito, rectangular, de casillas cuadradas `(x, y)` y un solo nivel.
- Vista 2D cenital con cámara ortográfica, desplazamiento y zoom.
- Tamaño inicial propuesto de 128 × 128 casillas, configurable y sujeto a medición.
- Escenarios de verificación más pequeños, definidos a mano y reproducibles.
- Generación inicial sencilla por semilla: terreno, obstáculos, recursos y puntos
  de aparición. Debe garantizar una zona inicial transitable y suministros accesibles.
- Movimiento lógico entre las cuatro casillas vecinas, sin diagonales en el MVP.
- El tamaño de los sprites en píxeles y la interpolación visual no cambian las
  coordenadas, distancias ni reglas del mundo.

Otros mapas, niveles verticales, terreno deformable, simulación de fluidos y
generación de historias quedan para etapas posteriores.

## Capas de una casilla

Una casilla puede contener varios elementos compatibles. El terreno no se
reemplaza por un personaje o una pila de madera que pasa por encima.

| Capa | Datos | Regla inicial |
| --- | --- | --- |
| Terreno | Tierra, césped, arena, piedra o agua | Define paso, costo de movimiento y posibilidad de construir |
| Piso construido | Madera o piedra, opcional | Modifica superficie y costo; conserva el terreno debajo |
| Estructura u obstáculo | Pared, puerta, cama, árbol o roca | Ocupa una huella y determina bloqueo e interacción |
| Objetos sueltos | Pila de comida, madera o piedra | Una pila por casilla, con cantidad y límite de apilado |
| Agentes | Ciudadanos y animales | Posición y acción; pueden compartir paso sin colisión física compleja |
| Zonas | Área de acopio con filtros y prioridad | Superposición lógica, sin bloquear el movimiento |
| Planos y designaciones | Construir, desmontar, recolectar o transportar | Solicitudes pendientes, distintas del objeto terminado |

Un árbol o una roca usan la capa de obstáculos; un piso puede coexistir con una
pared encima. Una pila puede estar sobre una superficie transitable y dentro de
una zona de acopio. Los planos pueden coexistir temporalmente con objetos que
deban retirarse, pero no permiten terminar una estructura sobre esos objetos.

## Datos y entidades

```text
WorldMap
 ├── width, height, generationSeed
 ├── terrainByCell[]
 ├── floorByCell[]
 ├── structureIdByCell[]
 ├── groundStackIdByCell[]
 ├── navigationRevision
 └── índices derivados de agentes, zonas y habitaciones

Entidades referenciadas por ID
 ├── Structure              Pared, puerta o mueble colocado
 ├── NaturalResource        Árbol, roca o planta recolectable
 ├── ItemStack              Tipo, cantidad y ubicación única
 ├── ConstructionSite       Plano, materiales entregados y trabajo pendiente
 └── StockpileZone          Casillas, filtros y prioridad
```

Las capas frecuentes se almacenan en arrays indexados por `y * width + x`.
`structureIdByCell` referencia estructuras u obstáculos naturales mediante IDs
del mundo. Un objeto de varias casillas ocupa todas las celdas de su huella,
pero sigue siendo una sola entidad. No hace falta un objeto gráfico por casilla.

Las definiciones inmutables incluyen `TerrainDefinition`, `FloorDefinition`,
`StructureDefinition`, `NaturalResourceDefinition`, `ItemDefinition` y
`StockpileFilter`. Una definición de estructura contiene huella, orientaciones,
materiales, trabajo necesario, reglas de paso y puntos de interacción.
Las instancias guardan posición, orientación y estado propio.

## Terreno, pisos y recursos naturales

La tierra, el césped, la arena y la piedra son transitables con costos definidos.
El agua bloquea el paso en el MVP. Los pisos se construyen únicamente sobre suelo
compatible; no funcionan como puentes ni eliminan obstáculos por sí solos.

Los árboles y rocas son recursos finitos. Una orden de recolectar los convierte
en trabajos para el rol recolector y produce madera, piedra o comida según su
definición. El obstáculo solo se retira al completar el trabajo y confirmar dónde
quedan sus productos. Si falta espacio, el trabajo espera con un motivo visible.

El césped del terreno es una superficie. Las plantas comestibles, cuando se usen,
son recursos con cantidad consumible explícita. Consumirlas o recolectarlas
actualiza esa misma cantidad; el MVP no simula crecimiento ni reproducción vegetal.

## Objetos e inventarios

Cada `ItemStack` tiene ID, definición, cantidad positiva y una única ubicación:

- En una casilla del mapa.
- En el inventario de un ciudadano.
- Entregado como material de una obra.

Transportar transfiere cantidades entre esas ubicaciones. Dividir una pila crea
una nueva identidad; combinar pilas compatibles respeta su máximo y retira la
identidad que queda vacía. Las reservas afectadas se actualizan explícitamente.

La capacidad del ciudadano y el límite de apilado determinan cuánto puede llevar.
Una pila suelta no bloquea el paso, pero sí puede impedir colocar o finalizar
una estructura incompatible. Queda un espacio de interacción alcanzable para
recoger, entregar o usar cada objeto.

## Paredes, puertas, muebles y habitaciones

- **Pared:** ocupa una casilla, bloquea el paso y se construye con materiales.
- **Puerta:** ocupa una casilla y tiene estado abierto o cerrado. Un ciudadano
  puede abrirla o cerrarla mediante una acción; los animales solo cruzan si está
  abierta. Una ruta ciudadana puede incluir la acción de abrir una puerta cerrada.
- **Cama:** huella inicial propuesta de 1 × 2 casillas y orientación en cuartos
  de vuelta. Se usa desde un punto de acceso válido, mediante reserva; no es un
  corredor de paso general.
- **Piso:** mejora una superficie sin ocupar el espacio de muebles o personajes.
- **Habitación:** región derivada al encerrar espacio con paredes y puertas.
  Inicialmente permite inspeccionar el recinto, sin bonificaciones sociales o térmicas.

Las paredes y las casillas de puerta delimitan recintos para identificación
geométrica. Abrir una puerta conecta su tránsito, sin borrar la identidad de las
habitaciones a ambos lados. Una región conectada al borde del mapa se considera
exterior. Los muebles no crean recintos. Al cambiar los límites se recalculan las
regiones afectadas; sus índices son datos derivados.

Los techos y sus posibles efectos quedan para una ampliación posterior.

## Almacenes como zonas de acopio

El almacén inicial es una zona de casillas para depositar pilas; puede estar al
aire libre o dentro de una habitación. No crea un inventario abstracto adicional.

El jugador pinta un área, asigna categorías admitidas y una prioridad. Los
transportistas buscan recursos fuera de su destino válido y llevan cantidades
a casillas compatibles, reservando tanto el origen como la capacidad de llegada.

Cada casilla admite una pila; los tipos incompatibles necesitan casillas distintas.
Las zonas de acopio no se superponen entre sí en el MVP. Cambiar filtros o eliminar
una zona modifica trabajos y reservas, conservando los objetos físicos existentes.
Una pila ya ubicada en un destino válido no genera transporte repetitivo al mismo
lugar. Entre destinos equivalentes se aplica un desempate estable.

## Planificar, construir y desmontar

El jugador coloca planos de paredes, puertas, pisos y camas. Un plano valida
límites del mapa, suelo, orientación, huella y solapamientos antes de aceptarse.
Un plano puede ocupar el lugar de un colono, un árbol o un recurso aprovechable.
Las tareas de despeje incluyen talar, cosechar y trasladar pilas. Los colonos se
apartan de las futuras paredes antes del cierre.
El MVP admite una sola obra activa por casilla; un piso se termina antes de
planificar una pared o un mueble encima.

```text
Colocar plano
  → validar huella y crear ConstructionSite
  → crear trabajos de retiro de objetos incompatibles, si corresponde
  → reservar materiales y capacidad de entrega
  → transportista lleva materiales a la obra
  → constructor reserva un punto de trabajo alcanzable
  → acumular trabajo
  → comprobar que no quedan agentes u objetos en celdas que se bloquearán
  → consumir materiales entregados y reemplazar obra por estructura terminada
  → actualizar ocupación, navegación y habitaciones
```

La designación de construcción es una orden para la colonia: crea trabajos
asignables a roles. Una orden directa también puede asignar un trabajo a un
ciudadano capaz de ejecutarlo, respetando las prioridades del MVP.

El plano es transitable mientras la estructura no esté terminada. El constructor
trabaja desde un punto reservado válido y fuera de las celdas que la obra va a
bloquear. El cierre se revalida en el tick de finalización; si hay un ocupante,
la obra espera y explica el bloqueo, sin teletransportarlo ni eliminarlo.

Cancelar libera reservas y devuelve materiales entregados como objetos. Si no
hay dónde dejarlos, se conserva el material en una devolución pendiente identificable.
Desmontar una estructura crea un trabajo y recupera la cantidad definida para
ese tipo de objeto, después de validar el destino de los productos. Retirar una
pared o puerta actualiza el paso y los recintos.

## Navegación y ocupación

La transitabilidad depende del terreno, la estructura y las capacidades del agente.
Se consulta de la misma forma al mostrar un destino, planificar y ejecutar un paso.
Las rutas iniciales usan A* en cuatro direcciones, con costos de terreno y puertas.
La búsqueda tiene presupuesto por actualización y resultados de pendiente,
encontrada o inaccesible.

Los ciudadanos y animales no se consideran obstáculos estáticos permanentes;
el MVP permite compartir casillas de paso. Los puestos de trabajo, camas y
destinos de descarga sí se reservan para evitar usos incompatibles. La separación
física entre agentes y el tráfico detallado quedan para después.

Construir, desmontar, abrir o cerrar una puerta actualiza la revisión de navegación.
Antes de cada paso se revalida el siguiente destino. Una pared nueva provoca
recálculo de la ruta o bloqueo explícito, sin atravesarla ni abandonar reservas.
Cerrar una puerta sobre un ocupante espera hasta que su casilla quede libre.

Los puntos de aparición siempre son transitables y quedan dentro del mapa. Las
órdenes sobre destinos fuera de límites se rechazan antes de crear trabajos.

## Ciudadanos, roles y animales en el mapa

Los roles iniciales son transportista, constructor y recolector. Definen trabajos
permitidos y prioridades fijas; no generan intenciones sociales.

Los ciudadanos reciben órdenes de movimiento, transporte, recolección,
construcción, desmontaje y apertura o cierre de puertas. Las designaciones de
colonia generan trabajos para esos roles. Comer y descansar usan reglas por umbral.

La primera especie animal actúa por instinto: busca alimento compatible y accesible,
evita amenazas, descansa y deambula. Su percepción se limita al radio definido para la especie;
las entidades consideradas amenaza también se definen allí. Las paredes y las
puertas cerradas restringen sus recorridos. No recibe trabajos de ciudadano ni
órdenes narrativas. Consumir alimento respeta cantidades y reservas existentes.

## Representación e interacción

- Dibujar terreno, pisos, planos, estructuras, objetos y agentes en capas legibles.
- Permitir desplazamiento, zoom y superposición opcional de la grilla.
- Seleccionar casillas y entidades cuando varias capas comparten una posición.
- Mostrar terreno, ocupantes, cantidades, obra, zona y motivo de bloqueo en el inspector.
- Previsualizar huellas, rotar muebles y señalar por qué una ubicación es inválida.
- Trazar paredes por línea y pintar pisos, recolección y acopios por área.
- Mostrar progreso de obra, rutas seleccionadas y reservas como ayudas de inspección.
- Enviar comandos a la simulación; dibujar una vista previa no modifica el mundo.

Ejemplo esquemático de un mapa pequeño, mostrando la capa visible de cada casilla:

```text
............
..######....
..#b...#....
..#b.s.#....
..##D###....
....c....a..
..TT..R..~~.
............
```

`.` terreno; `#` pared; `D` puerta; `b` cama de dos casillas; `s` pila en acopio;
`c` ciudadano; `a` animal; `T` árbol; `R` roca; `~` agua.

## Guardado y escenarios de aceptación

El mapa se guarda como parte de una instantánea completa en el archivo H2 `.mv.db`
de la partida. La implementación inicial usa `map_cells` para terreno. Los pisos
y las tablas de estructuras, recursos, pilas, zonas y obras se incorporan con M2–M4.
Toda la instantánea se confirma en una única transacción; la captura se realiza
al terminar un tick. El escritor en segundo plano sigue pendiente para M4.

Se guardan dimensiones, semilla, terreno, pisos, entidades, huellas, estados de
puertas, pilas y ubicaciones, zonas, obras con materiales y progreso, órdenes y
reservas. La semilla sola no sustituye el estado modificado. Los índices espaciales,
habitaciones y cachés de rutas se reconstruyen y validan al cargar.

Escenario de aceptación del mapa para el MVP:

1. Iniciar un mapa con suelo, agua, árboles, rocas, comida, ciudadanos y animales.
2. Recolectar un árbol y una roca; llevar sus productos a una zona de acopio.
3. Designar un recinto con paredes y puerta, colocar piso y construir una cama.
4. Verificar materiales, puntos de trabajo y ausencia de solapamientos inválidos.
5. Ordenar al ciudadano entrar; comprobar que puede abrir la puerta y usar la cama.
6. Comprobar que un animal no atraviesa agua, paredes ni puertas cerradas.
7. Cerrar un paso durante un transporte; recalcular o informar bloqueo sin perder recursos.
8. Cancelar una obra y desmontar una pared, conservando las cantidades correspondientes.
9. Guardar a mitad de obra y transporte, cargar y continuar con el mismo estado lógico.

El escenario verifica reglas del mundo y ejecución de instrucciones; no requiere
recuerdos, relaciones, historias, crónicas ni LLM.

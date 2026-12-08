# Colony Stories

Juego de gestión de colonias en Kotlin/JVM y libGDX. Elegí un claro con dos
habitantes o fundá una colonia de doce. Marcá dónde levantar el primer refugio
y los colonos buscarán la madera que haga falta. Podés seguir la madera desde el árbol hasta la
pila, la carga de un colono y el edificio terminado.

## Jugar

Se necesita un JDK 25. El wrapper de Gradle descarga las dependencias de Maven
Central en la primera ejecución. Desde la raíz del proyecto:

```bash
./gradlew :application:run
```

1. En **Nueva partida**, elegí el nombre y la semilla. Pulsá el botón de
   escenario para alternar entre **Claro inicial** (2 habitantes, 64 × 64) y
   **Colonia ampliada** (12 habitantes, 128 × 128). La partida abre en pausa.
2. Usá **Recolectar → Bayas** para marcar arbustos. Desde **Plantar**, dibujá
   una huerta de lechuga o plantá manzanos injertados en suelo fértil libre.
   Elegí **Acopio → Comida** y pintá varias casillas cerca de la producción.
3. Desde **Construir**, colocá una cabaña o un gallinero. La entrada se indica
   en amarillo y **R** gira el plano. Dejá pasto libre cerca de la entrada del
   gallinero. Los colonos despejan la huella si hay árboles, cultivos o pilas,
   y esperan a que salgan los ocupantes antes de cerrar las paredes.
4. Dejá a ambos **Sin oficio fijo** y pulsá **Reanudar**. Se reparten la tala,
   el traslado de madera y la construcción. Si la madera disponible y la que
   viene en camino no alcanzan, talan árboles cercanos automáticamente. Cada
   entrega permite avanzar una parte de la obra. También podés marcar árboles
   con **Recolectar → Tala** para elegir cuáles cortar o juntar madera por
   adelantado. Usá **Recolectar → Piedra** para marcar rocas y **Acopio →
   Piedra** para guardar la extracción. Con esa piedra podés construir un piso.
5. Colocá un **Depósito**. Cuando esté terminado, los colonos prefieren guardar
   la madera y la comida en su interior. Pueden retirar madera para otra obra.
6. En **Habitantes → Oficios**, usá **+** y **-** para abrir o cerrar
   puestos de Recolección (bayas), Tala, Agricultura (huerta, frutales y huevos),
   Transporte y Construcción. La cifra muestra cuántos
   puestos están ocupados del total abierto. Los colonos libres eligen entre las
   vacantes según sus preferencias y experiencia. Si hay empate, pesa la cercanía
   al trabajo. Conservan su oficio mientras tengan un puesto.
7. En **Construir → Servicios**, colocá un **Taller de reparación**. Cuando
   esté terminado, seleccionalo con **Inspección** y usá **+** y **-** para
   elegir el cupo máximo. Los adultos libres que aceptan el oficio se postulan
   según sus preferencias, experiencia y acceso al taller. El inspector muestra
   cuántos puestos se ocuparon en ese taller.

Cuando el gallinero esté terminado, hacé clic en una pared con **Inspección** y
usá **Abrir puerta** o **Cerrar puerta**. Hacé clic en una gallina para ver su
instinto, motivo, hambre, cansancio y hogar. Si comparten una casilla, los clics
sucesivos permiten recorrer sus inspectores. El gallinero muestra sus ponedoras
y huevos. Seleccioná el suelo para ver cuántas porciones de forraje quedan.

Para hacer un dormitorio, elegí **Construir → Refugio → Cuarto** y arrastrá
entre dos esquinas. Un rectángulo de 4 × 4 deja lugar para una cama y para que
el colono se acerque. Hacé clic en un lado para ubicar la puerta. Luego elegí
**Construir → Refugio → Cama**, colocala adentro y usá **R** si querés girarla. Cada
pared cuesta 1 de madera, la puerta cuesta 2 y la cama cuesta 3.
Cuando la cama esté terminada, elegí a su dueño desde el inspector o dejala
**Sin dueño** para que cualquiera pueda reservarla cuando esté libre.

| Control | Acción |
|---|---|
| Flechas o WASD | Mover la cámara |
| Arrastre con botón central o derecho | Desplazar el mapa |
| Rueda | Cambiar el zoom |
| Clic o arrastre en el minimapa | Centrar la cámara en otro punto de la ciudad |
| 1 a 4 | Inspeccionar, marcar tala, dibujar acopio o construir |
| 5 | Quitar marcas de tala, recolección o acopio |
| 6 | Marcar arbustos para recolectar bayas |
| 7 | Plantar huertas y manzanos |
| 8 | Marcar rocas para extraer piedra |
| T o Techos | Mostrar u ocultar los techos en toda la colonia |
| Espacio | Pausar o reanudar |
| Botón de velocidad | Alternar entre 1×, 2×, 4×, 8×, 16× y 32× |
| F11 | Alternar entre ventana y pantalla completa |
| Esc o Menú | Abrir la pausa para guardar o salir |

También podés elegir el modo de pantalla desde el menú principal o el de pausa.
El panel derecho muestra la selección del mapa, la herramienta activa o los
habitantes. **Construir** agrupa los planos en **Refugio**, **Estructura** y
**Servicios**. El plano activo y su costo aparecen arriba del catálogo.
Arrastrá el encabezado del panel o del minimapa para moverlos. El minimapa
empieza en la esquina inferior izquierda y se pliega con **−**.
Mientras inspeccionás a un colono, la cámara lo sigue y podés ajustar el zoom.
Cerrá su inspector o seleccioná otra cosa para volver a desplazar el mapa.
Los edificios terminados se ven sin techo al iniciar o recuperar una partida.
Con **Techos** activado, **Ver interior** permite abrir un edificio desde su inspector.

Cada árbol da 6 unidades de madera. La cabaña cuesta 8 y tiene dos plazas. El
depósito cuesta 12 y ofrece seis casillas interiores de acopio. Un colono carga
hasta 4 unidades por viaje. El inspector muestra la actividad, los materiales y el avance.

En **Construir → Servicios → Puesto comercial**, colocá el puesto por 4 de
madera. Cuando esté terminado, inspeccionalo para elegir un socio, consultar
sus existencias y fijar cuántas raciones deben quedar en los depósitos conectados.

| Socio | Oferta | Viaje | Madera inicial y capacidad | Capacidad de raciones |
| --- | --- | --- | --- | --- |
| Valle del Sauce | 6 raciones por 8 de madera | 1 día | 16 | 12 |
| Paso del Junco | 4 raciones por 6 de madera | 2 días | 12 | 12 |

**Comercio**, en la barra superior, muestra las rutas y existencias de ambos
socios, el estado del envío y los puestos de la colonia. Desde el panel podés
abrir el inspector de un puesto o consultar la **Crónica**.
Si un embargo o un acuerdo de retirada suspende una ruta, el panel y el
puesto muestran el motivo y la fecha, hora y tiempo restante de la reapertura.

Cuando terminás un puesto, elegís a qué socio queda dedicado. Desde el
inspector podés elegir **Reducido** para intercambiar una ración por unidad de
madera, hasta cuatro unidades según las existencias y el espacio del socio.
Después de dos entregas por el mismo puesto se habilita **Ampliado**, que suma
dos raciones y dos unidades de madera a la oferta normal. La asamblea sigue
votando cada envío.

Ambos socios empiezan con 0 raciones. Cada día convierten hasta dos raciones en
madera, según sus existencias y el espacio libre. Al despachar, el socio aparta
la madera. Recibe las raciones al cumplirse el viaje, aunque la madera deba
esperar a que se libere el puesto local.

**Votar el envío** requiere mayoría estricta. Cada persona considera la comida,
las obras, sus recuerdos del trueque y el riesgo de un embargo. Los colonos más
cautelosos pueden pedir una reserva mayor para apoyar a Paso del Junco si la
colonia ya despachó un envío a Valle del Sauce. Los transportistas cargan por
lotes y esperan si falta comida para respetar la reserva. Hay un envío activo
por colonia y se puede cancelar antes de la salida para recuperar lo cargado.

Cuando el Valle protesta o escala el conflicto, los colonos que trabajaron con
los envíos al Junco pueden preocuparse. Prefieren otras tareas y piden más
reserva antes de apoyar otro despacho a ese socio mientras dure la tensión.
**Comercio**, el inspector del colono y la **Crónica** muestran su reacción.

Después del primer despacho a Valle del Sauce, la primera aprobación de un envío
a Paso del Junco abre un embargo de diez días. El valle teme quedarse sin
raciones para sus leñadores y suspende nuevas propuestas. El envío aprobado
sigue su curso, y el puesto muestra el motivo y el momento de reapertura.
La **Crónica** registra cuál ocurre primero, la llegada de la madera de Paso
del Junco o la finalización de una obra hecha íntegramente
con madera local, incluso si el plano es anterior al embargo. Si coinciden en
el mismo tick, registra la obra. Si el plazo vence antes de ambas, registra que
la colonia esperó la reapertura. Las obras y reparaciones que dependen de la
madera del valle pueden seguir paradas hasta que llegue suficiente madera
de Paso del Junco, se consiga madera local o se reanude el comercio con el valle.
Durante el embargo, el puesto muestra cuánta madera falta para cubrir todas
las obras y reparaciones con la madera reunida hasta ese momento.

Desde el puesto podés **Negociar la reapertura**. Si al valle le quedan como
máximo dos raciones, tiene al menos ocho de madera y falta más de un día para
la fecha prevista, ofrece ocho de madera por seis raciones. Desde el segundo
día también puede hacer la oferta por iniciativa propia. Si la asamblea la
aprueba y las raciones llegan antes del plazo, la ruta reabre en ese momento.

Desde el inicio del embargo, el primer despacho a Paso del Junco provoca una
protesta, el segundo una advertencia y el tercero moviliza a dos soldados. Cada
cinco días completos sin despachos baja un escalón de tensión mientras no haya
incursión. Los despachos anteriores siguen contando después de la reapertura,
la retirada o una tregua. **Comercio** y el puesto muestran los antecedentes y
avisan cuando un nuevo despacho puede provocar una incursión.
Desde la advertencia podés **Pactar 5 días sin envíos al Junco**. El valle
ordena la retirada y la tensión vuelve a cero. La carga que siga en el puesto
se devuelve y los envíos en tránsito terminan su viaje.

Los soldados entran por el borde del mapa un día después de la movilización.
El agua, las paredes y las puertas cerradas pueden cortarles el paso. Cada
edificio o pieza de estructura pierde un 10 % de su estado máximo la primera vez
que una tropa enemiga llega a su casilla o a una casilla contigua por borde
durante la incursión. Los golpes directos se suman a ese daño. Cada
soldado adyacente al puesto golpea cada 12 ticks. El tercer despacho fija el
daño en un 5 % del estado máximo del puesto. Cada despacho adicional aumenta
el daño un punto porcentual, incluso durante una incursión, hasta el 10 %.
Se retiran cuando el puesto queda fuera de servicio, cuando se desmonta, al
pactar la retirada o tras dos días en el mapa. Los constructores pueden
reparar el puesto con madera. Durante la reparación, el socio recibe sus
raciones al cumplirse el viaje y la madera espera para descargarse.

Un colono puede enojarse si queda con hambre y sin una ración accesible en los
tres días siguientes a la salida, o alegrarse cuando termina una obra que usó
madera importada. Su última reacción pesa en las votaciones durante doce días.
Durante tres días también pesa al elegir trabajo. El enojo favorece cosechar o
recolectar y desalienta cargar otro envío. La alegría favorece construir y llevar
madera a las obras. El efecto aparece en **Decisiones → Trabajo → Ver detalle técnico**.
El inspector de la persona muestra la reacción y la **Crónica** registra el
resultado de la asamblea, el voto de cada colono y sus motivos.

Cada colono elige entre los trabajos disponibles que puede alcanzar. A su
interés por una tarea se suma la exigencia de cumplir con su oficio y la urgencia
de recolectar comida cuando tiene hambre y no encuentra una ración. La
confianza suma un punto si alguien de confianza ejerce ese oficio o está
a dos pasos transitables o menos de la tarea. La desconfianza resta uno en las mismas
condiciones. Los dos efectos se compensan si coinciden. Si dos
opciones empatan, desempata por experiencia, tiempo de viaje y el orden
Recolección, Tala, Agricultura, Transporte y Construcción. Las condiciones de
cada trabajo, como la madurez de un cultivo, determinan cuándo está disponible.

Los colonos siguen la ruta que tarda menos ticks. Entrar en tierra o pasto
lleva 1 tick, y entrar en arena o piedra lleva 2. Abrir una puerta cerrada suma
1 tick. El agua bloquea el paso. Entre rutas de la misma duración, prefieren
la que pasa por más casillas marcadas.

Cada vez que un colono termina de entrar en una casilla de pasto o tierra
expuesta deja una pisada. Al cambiar el día, cada pisada suma un punto de
desgaste, hasta 24 por casilla. Las huellas aparecen con 12 puntos, se hacen más
visibles con 18 y quedan bien marcadas con 24. Las casillas marcadas que
comparten un borde forman senderos. Cada día sin pisadas resta 2 puntos.
Reemplazar el terreno, plantar un cultivo o terminar una construcción sobre la
casilla borra sus huellas. Las gallinas y los colonos quietos no dejan pisadas.

La osadía va de 0 a 4 y empieza entre 1 y 3 según la semilla y el ID del colono.
Mientras tenga trabajo de su oficio, el puntaje de otro trabajo debe superarlo
por 3 puntos si su osadía es 0 o 1, por 2 si es 2 y por 1 si es 3 o 4. Cuando
se queda sin trabajo de su oficio, puede ayudar en otro y conserva su puesto.
Completar un trabajo fuera de su oficio suma 1 de osadía. Abandonarlo por perder
la ruta resta 1. Llegar al hambre máxima también resta 1, una vez por episodio.
Identificarse con quien le cedió comida aumenta la osadía en 1. Recoger y
entregar una carga cuenta como un solo trabajo.

Seleccioná a un colono para ver su actividad, el motivo de su elección y sus
necesidades en **Estado**. En **Personalidad** se ven su osadía, su ideal de
compartir y su ideal de cumplir con el oficio. La pestaña **Oficio** muestra
sus preferencias y la experiencia que gana por trabajar. Sube un nivel cada 20 XP.

Al cambiar el día, las construcciones terminadas pierden un 1 % de su estado
máximo. La ocupación de edificios y las pisadas sobre pisos agregan desgaste
por uso. Por debajo del 75 %, una reparación de un edificio
requiere 2 unidades de madera. Cuando hay un taller terminado, sus reparadores
se encargan de esa tarea. En una colonia sin taller, la construcción también
atiende edificios dañados.

En **Construcción → Estructura** podés trazar pisos de tierra, madera o piedra
con la línea, el área o el balde. La tierra se compacta sin materiales. La
madera y la piedra tardan más en construirse. Una vez terminados, los colonos
recorren el piso de tierra en tres cuartos del tiempo que les toma cruzar
pasto, el de madera en la mitad y el de piedra en un cuarto.

Las pisadas siguen marcando senderos sobre tierra y pasto al descubierto.
Los reparadores mantienen esas marcas cuando pierden intensidad. Los pisos
construidos se desgastan con las pisadas y se reparan por debajo del 75 %.
Reparar madera o piedra requiere el material del piso.
En la barra superior, **Daños** muestra cuántas construcciones tienen desgaste,
cuántas necesitan reparación y cuántas casillas de sendero requieren
mantenimiento. La lista muestra el estado restante de menor a mayor. Usá
**Ver** para centrar la cámara y abrir el inspector de esa construcción.

Cada colono empieza con una ración en la pila del claro. Recolectar un arbusto
da cuatro raciones y lo agota. Con hambre crítica, un colono reserva una ración
en una pila accesible, pausa su tarea, come y retoma el trabajo si sigue siendo
posible. El inspector muestra su hambre, salud y si le falta comida accesible.
El hambre al máximo reduce la salud hasta que el colono consigue comer.

Cuando se agotan las raciones accesibles, un colono libre sale a recolectar de
la fuente alcanzable más cercana, incluso de un arbusto sin marcar. Un colono
con hambre crítica puede dejar otro trabajo para salir. Una cosecha o entrega
de comida en curso puede cubrir la necesidad.

Cuando ambos tienen hambre crítica y solo pueden alcanzar la misma ración libre,
se turnan para decidir quién come. Su ideal de compartir se combina con las
cesiones que recibió y la diferencia de hambre. A partir de 480 puntos de hambre
propia se reserva la ración. Los recuerdos de hambre máxima elevan el umbral para
ceder durante doce días de juego.

Si conoce otra fuente accesible, el colono puede ceder la ración e ir a
recolectar, incluso de un arbusto sin marcar. Percibe fuentes hasta seis
casillas de distancia Manhattan y recuerda hasta cuatro durante un día de juego.
La recolección usa la ruta y las reservas normales. Si quedarse con la
ración deja con hambre a quien estaba peor, puede sentir culpa al comer,
lo que favorece compartir en una disputa posterior.

El ideal de compartir va de 0 a 4 y empieza en 1 o 2 según la semilla y el ID del colono.
Quien comparte gana 1 punto cuando el otro come. Cada episodio nuevo de hambre
máxima le resta 1 punto al colono. El cambio persiste cuando vence el recuerdo.
Dos cesiones consumidas de la misma persona pueden provocar una **identificación**.
El receptor incorpora ese rasgo a su ideal del yo y gana un punto una vez.
En **Decisiones → Comida** se ve qué pasó con la última porción y qué influyó
en esa decisión. **Ver detalle técnico** muestra los valores al decidir y los actuales.

El cansancio sube 1 punto por tick despierto, hasta 120. El colono busca una
plaza desde 90. El ideal de cumplir con su oficio puede llevarlo a seguir trabajando
hasta 105, y terminar la tarea tras postergar el descanso refuerza ese ideal. Dormir con
el trabajo pendiente puede generar culpa. Una recolección de emergencia en
curso puede postergar el descanso hasta 120. Da prioridad a su cama
en un cuarto cerrado con puerta. Entre las plazas de descanso libres pesa el
tiempo de viaje. En un refugio compartido, la compañía de confianza equivale
a un tick menos de viaje y la compañía tensa a uno más. En cama recupera 6 puntos por tick
hasta llegar a cero. Si no encuentra una plaza alcanzable, sigue con su actividad. El hambre crítica
interrumpe el descanso cuando hay una ración alcanzable. El colono conserva
la carga y puede retomar la tarea original después de comer o dormir.

En el inspector de un colono, **Decisiones** cuenta qué hizo y qué pesó en su
elección en **Comida**, **Trabajo** y **Descanso**. **Ver detalle técnico** abre
el registro del aparato psíquico con la percepción consciente, la evocación
preconsciente, los factores inconscientes y el cálculo de la decisión.

Si el colono cede la ración en un conflicto intenso sin tener comida alternativa,
puede reprimir la representación de guardar comida para sí. Ante una reserva
escasa, esa representación puede reaparecer indirectamente y favorecer la
recolección para la colonia aunque el colono ya haya comido. Terminar la
recolección da salida a ese conflicto.

Los colonos conversan sobre compartir comida y cumplir con el oficio cuando
están a dos pasos transitables o menos y ambos están libres o ya llegaron al
lugar de su tarea. Entre varios interlocutores, prefieren el vínculo con más
confianza entre ambos.
Si los dos desconfían mucho el uno del otro, evitan conversar. En
**Habitantes → Colonos** se puede leer el tema y la postura de cada participante.
El inspector muestra en **Vínculos** la confianza hacia cada residente y el
último recuerdo de una cesión consumida o de un agravio presenciado.
La confianza puede influir al repartir la última ración. Su aporte aparece en
el cálculo de **Decisiones → Comida → Ver detalle técnico**.

**Habitantes → Crónica** muestra los últimos 32 hechos, con los más recientes
primero. Cada charla, cesión consumida o agravio presenciado lleva la fecha y
hora del juego y el cambio de confianza que produjo. Usá la rueda sobre la
lista para desplazarte y la pestaña **Colonos** para volver a la lista de habitantes.

## Calendario, producción y acopio

La colonia empieza el 1 de septiembre del año 1 a las 08:00. Un día de juego
dura 120 ticks, unos 24 segundos a velocidad 1×. El calendario gregoriano usa
estaciones australes. El mapa se oscurece al anochecer y el encabezado muestra
fecha, hora, estación, temperatura y precipitación del día. Las raciones se
destacan si quedan menos unidades en pilas que habitantes. El clima diario
combina la semilla de la partida con las normales de Tandil Aero. [SMN, 1991–2020](https://repositorio.smn.gob.ar/handle/20.500.12160/2506)

- **Lechuga.** Crece con humedad y temperaturas templadas. La sequía y el calor
  frenan el crecimiento y una helada fuerte lo retrasa. La huerta se vuelve a
  sembrar al cosechar. [Manual de cultivos del INTA](https://www.argentina.gob.ar/sites/default/files/2023/08/script-tmp-manual_de_cultivos_para_la_huerta_organica_familiar_-.pdf#page=69)
- **Manzanos.** Los injertos brotan en primavera, maduran durante el verano y
  pueden dar una cosecha en otoño. Las heladas tardías retrasan el desarrollo.
  En invierno pierden las hojas y entran en reposo. [Extensión de la Universidad de Minnesota](https://extension.umn.edu/garden-and-home/yard-and-garden/gardening-in-minnesota/growing-apples)
- **Gallinero.** Cuesta 6 de madera y aloja dos ponedoras. Si la puerta está
  abierta, salen a picotear pasto y escarbar tierra. El pasto despejado da hasta
  tres porciones y la tierra da una. Cada casilla libre recupera una porción al
  cambiar el día. Las gallinas huyen de la tala y del desmontaje en curso y
  buscan refugio al anochecer. Si no pueden volver, descansan en terreno
  accesible. El forraje del día, las horas de luz y la temperatura influyen en
  la puesta. Cada gallina deja su huevo en el nido, que admite seis.
  Al desmontar su refugio, las gallinas quedan libres para ocupar otro
  gallinero recién terminado cuya entrada puedan alcanzar.
  [Comportamiento de las gallinas de corral](https://poultry.extension.org/articles/poultry-behavior/normal-behaviors-of-chickens-in-small-and-backyard-poultry-flocks/)
  [Extensión de la Universidad de Minnesota](https://extension.umn.edu/agriculture/animals-and-livestock/poultry/raising-chickens-for-eggs)

Recoger la producción madura es trabajo de Agricultura y genera pilas físicas
de raciones. Quien elige transportarlas las retira en lotes de hasta cuatro y
las lleva a un acopio **Comida** o **Todo**, o a un depósito terminado. Si se
llena el acopio, las raciones esperan en el
suelo. El inspector permite distinguir la producción pendiente de las raciones
que ya están listas para retirar.

En **Acopio**, elegí un filtro y la prioridad **Baja**, **Normal** o **Alta**
antes de pintar. Podés repintar un área o seleccionar una casilla con
**Inspección** para editarla. El depósito tiene precedencia y los cambios de
prioridad se aplican a las próximas asignaciones. Cambiar un filtro o quitar
el acopio libera las reservas incompatibles y conserva los materiales. Cada
pila conserva su ID al trasladarse entera a un lugar vacío, incluida la carga
de un colono y el material entregado a una obra. Al dividirse, la porción
separada recibe un ID nuevo. Una fusión conserva el ID de la pila receptora.

## Edad, familias y escuela

Cada día dura 120 ticks. La edad cambia a medianoche en el cumpleaños. Quienes
nacieron el 29 de febrero cumplen el 28 en años comunes. Los fundadores tienen
entre 24 y 34 años.

| Edad cumplida | Etapa | Actividad |
| --- | --- | --- |
| 0 | Lactancia | Un adulto acerca las raciones al bebé. |
| 1–5 | Primera infancia | Puede buscar comida en una emergencia. |
| 6–12 | Niñez escolar | Puede asistir a la escuela. |
| 13–17 | Adolescencia | Continúa la escuela y puede recolectar comida de emergencia. |
| 18–64 | Adultez | Accede a los oficios, el ejército y el voto. Las clases cursadas se convierten en experiencia civil al cumplir 18. |
| Desde 65 | Vejez | Realiza tres de cada cuatro ticks de trabajo físico, incluidos el traslado de cargas y los entierros. Conserva la experiencia y el rendimiento por tarea. La docencia, el cuidado y las necesidades básicas conservan su ritmo. |

El mapa y los retratos muestran el crecimiento, las canas y la postura a los
0, 1, 3, 6, 10, 13, 16, 18, 35, 50, 65, 75 y 85 años. Quienes se alistan
llevan uniforme a partir de la adultez.

En **Habitantes → Colonos** podés recibir dos adultos por semana si hay
plazas de descanso accesibles y una ración de reserva por persona. Desde
el mismo panel podés casar a dos adultos sin parentesco cercano cuando
ambos tengan al menos 2 puntos de confianza mutua. Construí una **Vivienda
familiar** desde **Refugio** para darles cinco plazas privadas. Con la
vivienda, una plaza disponible, confianza y comida suficientes, el matrimonio
puede iniciar una gestación de nueve meses si ambos tienen entre 18 y 44 años.
Un adulto lleva las raciones del bebé durante su primer año. La **Crónica** registra las llegadas, los
nacimientos y el paso a la adultez al cumplir 18 años. Una gestación continúa
mientras viva al menos uno de los progenitores. Si faltan ambos, otro adulto
accesible puede alimentar al bebé. Si el bebé queda como único habitante,
puede buscar comida de emergencia. Quien enviuda puede volver a casarse.
Los menores a cargo tienen prioridad para las plazas familiares.

Construí una **Escuela** desde **Servicios** y seleccionala con **Inspección**
para elegir el cupo máximo de docentes con **+** y **-**. Los adultos libres se
postulan según sus preferencias, experiencia y acceso a la escuela. Un docente
por vez atiende hasta cinco estudiantes de 6 a 17 años de 08:00 a 17:00. Si el
docente a cargo no está disponible, otro del mismo plantel puede reemplazarlo.
**Habitantes** muestra la edad y el género de cada persona.
En el inspector de colonos, **Decisiones** muestra los motivos familiares,
escolares y militares en el aparato psíquico.

## Cementerio e historia personal

La semilla de la partida y el ID de cada persona determinan su edad de muerte
por vejez, entre los 75 y los 90 años inclusive. Al comenzar ese cumpleaños
se liberan su cama, sus reservas y sus puestos. Los materiales vuelven a la
colonia y los restos quedan donde falleció.

En **Construir → Servicios → Cementerio** podés colocar un recinto de 4 × 3
casillas y girarlo con **R**. Cada uno cuesta 12 de piedra, requiere 48
unidades de trabajo y tiene seis sepulturas junto a un pasillo. Los civiles
adultos disponibles atienden primero sus necesidades y el cuidado infantil.
Para cada entierro eligen el fallecimiento pendiente más antiguo que puedan
atender y reservan una sepultura accesible por el trayecto más corto. Si el
traslado se interrumpe, los restos quedan en su última ubicación y la plaza
se libera. Podés construir más cementerios y desmontar los que estén vacíos.

Seleccioná una lápida para ver el nombre, la edad y las fechas de muerte y
entierro. **Abrir biografía** muestra el retrato a la edad del fallecimiento.
También podés consultar las biografías en **Habitantes → Colonos**, bajo
**Fallecidos**. La pestaña **Historia** del inspector conserva los hitos
personales, la escolaridad y la experiencia. Una colonia vacía sigue
recibiendo ofertas semanales si hay acceso desde el borde, plazas públicas
y raciones suficientes para quienes llegan.

## Ejército

Desde **Habitantes → Ejército** podés alistar adultos, designar un patio
en el mapa y asignar un puesto comercial. Cada recluta necesita dos
unidades de madera del acopio y 360 ticks efectivos de práctica. Cuando
el Valle moviliza una incursión, los soldados entrenados se posicionan
junto al puesto. **Comercio** muestra la condición del puesto, los
defensores en posición y el riesgo al despachar otro envío al Junco. La
colonia puede seguir comerciando después de una victoria. Cada despacho
después del tercero aumenta un punto porcentual el daño por golpe
hasta llegar al 10 %.

## Guardar y recuperar

Al fundar una colonia, el juego crea su archivo H2 (`.mv.db`) en `saves/`.
Mientras avanza la partida, solicita un guardado en segundo plano cada
**10 ticks**. Las órdenes aplicadas en pausa solicitan un guardado al momento.
**Menú → Guardar partida** espera la confirmación del estado actual.
**Volver al inicio**, **Salir del juego** y cerrar la ventana también esperan
que quede confirmado el último cambio pendiente. Si una escritura falla, la
colonia queda abierta en pausa para reintentar y se conserva el último estado
confirmado.

Cada partida admite una sesión de edición a la vez. El bloqueo también se
aplica a `new` y `resume` en consola y se mantiene mientras el escritorio esté
en pausa. `inspect` y el listado de partidas son de solo lectura. Si forzás el
cierre, el sistema operativo libera el bloqueo y podés reabrir el último
guardado confirmado. Los cambios que seguían en memoria pueden perderse.

**Recuperar partida** muestra una entrada por partida, con la fecha y hora local
del último guardado, incluidos los segundos. Las entradas aparecen de más
reciente a más antigua. El juego abre partidas H2 de las versiones 24 a 36.
El siguiente guardado exitoso actualiza las versiones anteriores a la 36.
Al cargar v24 o v25, el comercio previo queda atribuido a Valle del Sauce y Paso
del Junco se incorpora con sus existencias iniciales. Los embargos ya iniciados
en v26 conservan su plazo de cinco días y los de v27, su fecha guardada. Las
partidas anteriores a v28 arrancan con tensión cero. Hasta v28, el puesto del
último envío registrado conserva ese socio al migrar. Dos colonias fundadas por separado tienen
archivos propios aunque tengan el mismo nombre y semilla. **Continuar** abre la primera
entrada. Ambas opciones restauran el juego en pausa, incluso durante una
entrega, una reparación, un viaje para comer o el descanso.

La partida conserva el mapa y sus huellas, las obras, las identidades y
ubicaciones de las pilas, los acopios, las tareas activas y pausadas con sus
reservas, los recuerdos, las relaciones, la crónica, la producción y el trueque.
También guarda ambos inventarios comerciales, los votos por socio, las
condiciones acordadas, el socio y las entregas de cada puesto, el embargo, la
tensión, los antecedentes comerciales, los plazos y las rutas de los soldados
durante una incursión. En las partidas anteriores a v31, los antecedentes se
reconstruyen a partir de los despachos que quedaron registrados en la Crónica
del conflicto y del nivel de tensión guardado. La versión 32 agrega géneros,
fechas, matrimonios, gestaciones, escolaridad, instrucción y defensa. Los
residentes de las versiones anteriores se cargan como adultos con un
género inicial reproducible y un ejército vacío. El esquema 36 conserva las
biografías, los fallecidos, las sepulturas y los traslados en curso. Al abrir una
partida v24–v35 se conservan las fechas conocidas, se reconstruyen los hitos
disponibles y se incorpora el cementerio al catálogo. Si falta la fecha de
nacimiento, la edad inicial de 24 a 34 años se calcula en la fecha del guardado.
También conserva las búsquedas pendientes, el trayecto restante y el avance de
cada paso en curso de colonos y gallinas. La fecha y el clima se reconstruyen con
el tick y la semilla.

Al fundar, el escritorio y los escenarios sin ventana
leen los `INSERT` de [content-v1.sql](persistence/src/main/resources/content-v1.sql)
en H2 en memoria. Las plantillas fijan las dimensiones, la población y las
provisiones. La semilla determina el mapa. El primer guardado confirma el
catálogo y la instantánea juntos. Los siguientes conservan el catálogo del
archivo.

Podés elegir la carpeta y el intervalo de autoguardado al ejecutar el escritorio.

```bash
./gradlew :application:run --args="/ruta/a/partidas --autosave-ticks=20"
./gradlew :application:installDist
```

La distribución queda en `application/build/install/desktop/`, incluye las
bibliotecas nativas de libGDX y necesita un JDK 25. En Linux ejecutá
`bin/desktop`. En Windows x64 ejecutá `bin\desktop.bat`.

Se verificó el paquete instalado en Linux x86-64 y con Temurin x64 para Windows
bajo Wine 10.0. En una ejecución de GitHub Actions sobre Windows x64 nativo, se
usó `desktop.bat` con Temurin 25 y Mesa llvmpipe. Una segunda instancia comprobó
el aviso de bloqueo y, tras cerrar la primera con `WM_CLOSE`, recuperó la
colonia en pausa en el último tick alcanzado, antes del siguiente autoguardado
por intervalo.
[Ejecución de Windows](https://github.com/gstn-caruso/colony-stories/actions/runs/47678669560/job/146174316909)

## Arte local y derechos de autor

El juego puede cargar **Cute Fantasy Free**, de **Kenmi**, desde
`assets-local/cute-fantasy/` en el directorio de ejecución. Descargá el pack y
extraé la carpeta `Cute_Fantasy_Free`. [Página oficial de Kenmi](https://kenmi-art.itch.io/cute-fantasy-rpg).

Copiá el contenido de la carpeta extraída, incluido su `read_me.txt`. Ejecutá
estos comandos desde la raíz del proyecto.

```bash
mkdir -p assets-local/cute-fantasy
cp -a /ruta/Cute_Fantasy_Free/. assets-local/cute-fantasy/
./gradlew :application:run
```

Se usan pasto, camino, agua, dos robles, el sprite de gallina y el cofre del
panel de acopio. El juego usa arte generado cuando falta un archivo o no puede
cargarlo. El menú de inicio acredita a Kenmi cuando se carga algún sprite del pack.

Los derechos de Cute Fantasy pertenecen a Kenmi. La versión Free permite usar y
modificar el arte en proyectos **no comerciales**. La licencia **prohíbe
redistribuir o revender los archivos del pack, incluso modificados**. Conservá el
aviso original en `read_me.txt`. [Licencia de la versión Free](https://kenmi-art.itch.io/cute-fantasy-rpg#free-version-license),
[aclaración de Kenmi](https://itch.io/post/13790788).

El arte de terceros se guarda en `assets-local/`, una carpeta local ignorada por
Git y excluida de la distribución de Gradle. La distribución funciona con arte
generado sin instalar el pack. Para usar Cute Fantasy con la distribución
instalada, ejecutá su lanzador desde la raíz del proyecto o prepará la misma
carpeta `assets-local/cute-fantasy/` en el directorio de ejecución.

## Verificación y módulos

```bash
./gradlew check
./gradlew :application:runHeadless
```

### Versionado de la aplicación

Usá Conventional Commits en los commits y en el título del PR. El título tiene
que expresar el cambio de mayor impacto para conservarlo al hacer squash.
[Conventional Commits](https://www.conventionalcommits.org/es/v1.0.0/).

| Cambio de mayor impacto | Incremento | Ejemplo desde `1.2.3` |
| --- | --- | --- |
| `!` en el encabezado o `BREAKING CHANGE` al pie | Mayor | `1.2.3` → `2.0.0` |
| `feat: …` | Menor | `1.2.3` → `1.3.0` |
| `fix: …`, `docs: …`, `ci: …` y demás cambios compatibles | Parche | `1.2.3` → `1.2.4` |

Si un commit expresa un cambio incompatible al pie, usá `!` en el título del PR.
Cada merge a `main` genera un tag `vX.Y.Z`. Gradle usa la versión del tag en las
distribuciones de ese commit. Los demás commits usan la última versión disponible
en Git con el sufijo `-SNAPSHOT`. El archivo `VERSION` fija la base inicial `0.1.0`.
Si falta el tag de un merge anterior, volvé a ejecutar su workflow **App version**
antes de reintentar el siguiente. [Semantic Versioning](https://semver.org/lang/es/).

### Módulos

- **application** conecta H2, los casos de uso y los puntos de entrada para
  escritorio y consola.
- **simulation** es el dominio. Contiene el terreno, las rutas, los oficios, las reservas, los
  edificios y las instantáneas. El mismo reloj por ticks avanza la colonia con
  ventana o sin ella.
- **usecases** organiza las operaciones por funcionalidad y define los
  contratos que implementa la persistencia.
- **persistence** carga el catálogo y guarda cada instantánea en una transacción H2.
- **desktop** presenta el mapa y los inspectores mediante libGDX y LWJGL3.
- **headless** conserva la demo técnica de 16 × 16 y los comandos `new`, `inspect`
  y `resume`. Al ejecutarse sin argumentos comprueba guardado y continuación
  hasta el tick 110 en una carpeta temporal.

`./gradlew :application:installHeadlessDist` instala la consola sin las
bibliotecas gráficas en `application/build/install/headless/`. Ejecutá
`bin/headless` en Linux o `bin\headless.bat` en Windows.
`:desktop:run`, `:desktop:installDist`, `:headless:run` y
`:headless:installDist` también están disponibles.
Con `:desktop:installDist` encontrás el lanzador en `desktop/build/install/desktop/`.

La prueba `PlayableColonyTest` inicia una colonia, guarda durante el transporte
al depósito, recupera una reparación en curso y verifica la madera restante.
La prueba `MvpAcceptanceTest` recorre en una sola partida extracción y acopio,
comida, dormitorio, gallinero, desvío de transporte, cancelación y desmontaje.
Compara el estado completo tras guardar y recuperar con el de la partida continua.
Las pruebas de persistencia comprueban también la continuación durante una pausa
por hambre, el catálogo propio de cada partida y la conservación del último
guardado confirmado si falla una escritura.
El código de los módulos está en `src/main/kotlin` y las pruebas en
`src/test/kotlin`. El punto de entrada de consola está en
`application/src/headlessLauncher/kotlin`. La compilación usa Kotlin/JVM 2.5.0, JDK 25 y scripts
`.gradle.kts`. El wrapper fija Gradle 9.7.1. Se usan libGDX 1.14.2,
LWJGL 3.4.3, H2 2.5.252 y JUnit 6.1.3.

El [plan general](PLAN.md), la [arquitectura del sistema](docs/ARQUITECTURA.md) y
el [diseño de mapa y construcción](docs/MAPA_Y_CONSTRUCCION.md) describen también
etapas posteriores al primer circuito jugable.

## Medición de M6

```bash
./gradlew :application:runHeadless --args="benchmark-mvp"
```

La medición usa un mapa de 128 × 128 con semilla 42, dos ponedoras y
designaciones de extracción, huerta y acopio. Cada población ejecuta tres
repeticiones de 600 ticks precedidas por 120 ticks de calentamiento. Una pasada
adicional con JFR estima la proporción de muestras de CPU por sistema. El
comando indica la carpeta con los perfiles y guardados.

Referencia en Linux x86-64, AMD Ryzen 5 8600G y Temurin 25.0.4.

| Habitantes | Mediana (ms/tick) | p95 (ms/tick) | Bytes asignados/tick | Guardado H2 (bytes) | Muestras de rutas / total |
|---:|---:|---:|---:|---:|---:|
| 2 | 0,017 | 1,598 | 166 775 | 1 118 208 | 62,0 % (71 muestras totales) |
| 12 | 0,570 | 2,475 | 1 001 355 | 1 142 784 | 66,4 % (226) |
| 20 | 1,723 | 4,006 | 1 138 171 | 1 159 168 | 29,5 % (495) |
| 32 | 2,875 | 5,766 | 1 087 165 | 1 191 936 | 13,0 % (910) |

A 32×, la simulación tiene un presupuesto de 6,25 ms por tick para alcanzar
160 ticks por segundo. Con 12 habitantes, el p95 pasó de 24,227 a 2,475 ms
después de compartir el costo de paso del mapa y ampliar cada búsqueda solo
hasta los destinos consultados. Las cuatro poblaciones produjeron las mismas
instantáneas finales antes y después del cambio. La medición cubre la simulación
y el guardado. En escritorio se probaron ambos escenarios en Linux.

La repetición de M6 para los senderos usó el mismo equipo y escenario. El p95
quedó por debajo de 6,25 ms con las dos poblaciones verificadas. El desempate
puede cambiar los recorridos de la colonia durante la medición.

| Habitantes | p95 antes (ms/tick) | p95 con senderos (ms/tick) |
|---:|---:|---:|
| 12 | 2,207 | 2,237 |
| 32 | 5,385 | 4,653 |

La repetición con H2 v22 usó el mismo equipo y el mismo escenario. Las dos
poblaciones quedaron por debajo del presupuesto de 6,25 ms por tick.

| Habitantes | Mediana (ms/tick) | p95 (ms/tick) | Bytes asignados/tick | Guardado H2 (bytes) | Muestras de rutas / total |
|---:|---:|---:|---:|---:|---:|
| 12 | 0,555 | 2,423 | 1 026 500 | 520 192 | 71,8 % (234 muestras totales) |
| 32 | 2,588 | 5,053 | 1 125 004 | 1 306 624 | 16,4 % (801) |

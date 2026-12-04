# Colony Stories

Juego de gestión de colonias en Java y libGDX. Dos colonos llegan a un claro del
bosque. Elegí dónde levantar el primer refugio y los colonos buscarán la madera
que haga falta. La madera se puede seguir desde el árbol hasta la
pila, la carga de un colono y el edificio terminado.

## Jugar

Se necesita un JDK 25. El wrapper de Gradle descarga las dependencias de Maven
Central en la primera ejecución. Desde la raíz del proyecto:

```bash
./gradlew :desktop:run
```

1. En **Nueva partida**, elegí el nombre y la semilla. La colonia abre en pausa
   en un mapa de 64 × 64 casillas.
2. Usá **Bayas** para marcar arbustos. Desde **Plantar**, dibujá una huerta de
   lechuga o plantá manzanos injertados en suelo fértil libre. Elegí **Acopio →
   Comida** y pintá varias casillas cerca de la producción.
3. Desde **Construir**, colocá una cabaña o un gallinero. La entrada se indica
   en amarillo y **R** gira el plano. Dejá pasto libre cerca de la entrada del
   gallinero. Los colonos despejan la huella si hay árboles, cultivos o pilas,
   y se apartan antes de que se cierren las paredes.
4. Dejá a ambos **Sin oficio fijo** y pulsá **Reanudar**. Se reparten la tala,
   el traslado de madera y la construcción. Si la madera disponible y la que
   viene en camino no alcanzan, talan árboles cercanos automáticamente. Cada
   entrega permite avanzar una parte de la obra. También podés marcar árboles
   con **Tala** para elegir cuáles cortar o juntar madera por adelantado.
5. Colocá un **Depósito**. Cuando esté terminado, los colonos prefieren guardar
   la madera y la comida en su interior. Pueden retirar madera para otra obra.
6. En **Habitantes → Puestos por oficio**, usá **+** y **-** para abrir o cerrar
   puestos de Recolección (bayas), Tala, Agricultura (huerta, frutales y huevos),
   Transporte y Construcción (obras y reparaciones). La cifra muestra cuántos
   puestos están ocupados del total abierto. Los colonos libres eligen entre las
   vacantes según sus preferencias y experiencia. Si hay empate, pesa la cercanía
   al trabajo. Conservan su oficio mientras tengan un puesto.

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
| Espacio | Pausar o reanudar |
| Botón de velocidad | Alternar entre 1×, 2×, 4×, 8×, 16× y 32× |
| F11 | Alternar entre ventana y pantalla completa |
| Esc o Menú | Abrir la pausa para guardar o salir |

También podés elegir el modo de pantalla desde el menú principal o el de pausa.
El inspector se abre al seleccionar algo en el mapa o al activar una herramienta.
En un edificio terminado, **Ver interior** deja a la vista su contenido.

Cada árbol da 6 unidades de madera. La cabaña cuesta 8 y tiene dos plazas. El
depósito cuesta 12 y ofrece seis casillas interiores de acopio. Un colono carga
hasta 4 unidades por viaje. El inspector muestra la actividad, los materiales y el avance.

Los especialistas tienen prioridad sobre las tareas de su oficio. Si quedan
tareas pendientes, ayudan primero los colonos sin oficio fijo y luego los
especialistas que estén libres. Cada colono gana XP por el trabajo que realiza,
también cuando ayuda en otro oficio. Cada 20 XP sube un nivel en ese oficio.
Seleccioná a un colono para ver su actividad, cómo se siente respecto de cada
oficio y qué nivel y XP tiene en cada uno. Puede gustarle más de un oficio por
igual.

El uso del edificio desgasta su estado. Por debajo del 75 %, una reparación
requiere 2 unidades de madera. Los colonos libres priorizan las reparaciones con
material disponible y después atienden los planos en orden de colocación.

Cada colono empieza con una ración en la pila del claro. Recolectar un arbusto
da cuatro raciones y lo agota. Cuando un colono tiene hambre, reserva una ración
en una pila accesible, pausa su tarea, come y retoma el trabajo si sigue siendo
posible. El inspector muestra su hambre, salud y si le falta comida accesible.
El hambre al máximo reduce la salud hasta que el colono consigue comer.

## Calendario, producción y acopio

La colonia empieza el 1 de septiembre del año 1 a las 08:00. Un día de juego
dura 120 ticks, unos 24 segundos a velocidad 1×. El calendario gregoriano usa
estaciones australes. El mapa se oscurece al anochecer y el encabezado muestra
fecha, hora, estación, temperatura y precipitación del día. El clima diario
combina la semilla de la partida con las normales de Tandil Aero. [SMN, 1991–2020](https://repositorio.smn.gob.ar/handle/20.500.12160/2506)

- **Lechuga.** Crece con humedad y temperaturas templadas. La sequía y el calor
  frenan el crecimiento y una helada fuerte lo retrasa. La huerta se vuelve a
  sembrar al cosechar. [Manual de cultivos del INTA](https://www.argentina.gob.ar/sites/default/files/2023/08/script-tmp-manual_de_cultivos_para_la_huerta_organica_familiar_-.pdf#page=69)
- **Manzanos.** Los injertos brotan en primavera, maduran durante el verano y
  pueden dar una cosecha en otoño. Las heladas tardías retrasan el desarrollo.
  En invierno pierden las hojas y entran en reposo. [Extensión de la Universidad de Minnesota](https://extension.umn.edu/garden-and-home/yard-and-garden/gardening-in-minnesota/growing-apples)
- **Gallinero.** Cuesta 6 de madera y aloja dos ponedoras adultas. Necesitan
  pasto libre y accesible cerca de la entrada. Los días largos favorecen la
  postura y el tiempo extremo la frena. [Extensión de la Universidad de Minnesota](https://extension.umn.edu/agriculture/animals-and-livestock/poultry/raising-chickens-for-eggs)

Los agricultores y los colonos sin oficio fijo recogen la producción madura. La
cosecha genera pilas físicas de raciones. Los transportistas y los colonos libres
las retiran en lotes de hasta cuatro y las llevan a un acopio **Comida** o **Todo**,+o a un depósito terminado. Si se llena el acopio, las raciones esperan en el
suelo. El inspector permite distinguir la producción pendiente de las raciones
que ya están listas para retirar.

## Guardar y recuperar

**Menú → Guardar partida** escribe la colonia en su propio archivo H2 dentro de
`saves/` y confirma la escritura. Al salir con avances pendientes se puede
guardar, descartar o volver al juego. **Recuperar partida** lista las colonias
por nombre y fecha. **Continuar** abre la más reciente. Ambas opciones restauran
el juego en pausa, incluso durante una entrega, una reparación o un viaje para
comer. También se guardan los cupos y la experiencia de cada colono, además de la
humedad, el crecimiento y la cosecha pendiente. La fecha y el clima se
reconstruyen con el tick y la semilla. Las colonias anteriores
a la comida reciben una provisión inicial y arbustos en casillas accesibles al
recuperar la partida.

Para usar otra carpeta de guardados o generar la distribución de escritorio:

```bash
./gradlew :desktop:run --args="/ruta/a/partidas"
./gradlew :desktop:installDist
```

La distribución queda en `desktop/build/install/desktop/`. Incluye las bibliotecas
nativas de libGDX y necesita un JDK 25.

## Arte local y derechos de autor

El juego puede cargar **Cute Fantasy Free**, de **Kenmi**, desde
`assets-local/cute-fantasy/` en el directorio de ejecución. Descargá el pack y
extraé la carpeta `Cute_Fantasy_Free`. [Página oficial de Kenmi](https://kenmi-art.itch.io/cute-fantasy-rpg).

Copiá el contenido de la carpeta extraída, incluido su `read_me.txt`. Ejecutá
estos comandos desde la raíz del proyecto.

```bash
mkdir -p assets-local/cute-fantasy
cp -a /ruta/Cute_Fantasy_Free/. assets-local/cute-fantasy/
./gradlew :desktop:run
```

Se usan pasto, camino, agua, dos robles y una gallina estática. Los archivos
faltantes, ilegibles o incompatibles conservan el arte generado. El menú de
inicio acredita a Kenmi cuando se carga algún sprite del pack.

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
./gradlew :headless:run
```

- **simulation** contiene el terreno, las rutas, los oficios, las reservas, los
  edificios y las instantáneas. El mismo reloj por ticks avanza la colonia con
  ventana o sin ella.
- **persistence** guarda cada instantánea en una transacción H2. Lee los escenarios
  técnicos del esquema inicial y conserva su continuación.
- **application** concentra las interacciones en objetos que implementan la interfaz
  funcional `UseCase<Input, Output>` y coordinan simulación y persistencia.
- **desktop** presenta el mapa y los inspectores mediante libGDX y LWJGL3.
- **headless** conserva la demo técnica de 16 × 16 y los comandos `new`, `inspect`
  y `resume`. Al ejecutarse sin argumentos comprueba guardado y continuación
  hasta el tick 110 en una carpeta temporal.

La prueba `PlayableColonyTest` inicia una colonia, guarda durante el transporte
al depósito, recupera una reparación en curso y verifica la madera restante.
El wrapper fija Gradle 9.7.1. Se usan libGDX 1.14.2, LWJGL 3.4.3, H2 2.5.252 y JUnit 6.1.3.

El [plan general](PLAN.md), la [arquitectura objetivo](docs/ARQUITECTURA.md) y
el [diseño de mapa y construcción](docs/MAPA_Y_CONSTRUCCION.md) describen también
etapas posteriores al primer circuito jugable.

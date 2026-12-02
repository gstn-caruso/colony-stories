# Colony Stories

Juego de gestión de colonias en Java y libGDX. Dos colonos llegan a un claro del
bosque. Para levantar el primer refugio hay que marcar árboles y decidir dónde
construir. La madera se puede seguir desde el árbol hasta la
pila, la carga de un colono y el edificio terminado.

## Jugar

Se necesita un JDK 25. El wrapper de Gradle descarga las dependencias de Maven
Central en la primera ejecución. Desde la raíz del proyecto:

```bash
./gradlew :desktop:run
```

1. En **Nueva partida**, elegí el nombre y la semilla. La colonia abre en pausa
   en un mapa de 64 × 64 casillas.
2. Usá **Marcar tala** sobre varios árboles y **Recolectar** sobre los arbustos
   de bayas. Desde **Acopio**, elegí **Madera**, **Comida** o **Todo** antes de
   pintar el suelo. Con **Quitar marcas** podés limpiar una casilla o un
   rectángulo. Las pilas depositadas quedan en el suelo.
3. Desde **Construir**, elegí **Cabaña** y colocá el plano en el claro. La entrada
   se indica en amarillo. La tecla **R** gira el plano.
4. Dejá a ambos **Sin oficio fijo** y pulsá **Reanudar**. Se reparten la tala,
   el traslado de madera y la construcción. Cada entrega permite avanzar una
   parte de la obra. Cuando sobra madera, la llevan al acopio.
5. Colocá un **Depósito**. Cuando esté terminado, los colonos prefieren guardar
   la madera y la comida en su interior. Pueden retirar madera para otra obra.
   Desde **Habitantes** podés especializar a un colono en **Recolección** o
   **Transporte**. Los especialistas reservan primero las tareas de su oficio
   y los colonos libres cubren el trabajo pendiente.

| Control | Acción |
|---|---|
| Flechas o WASD | Mover la cámara |
| Arrastre con botón central o derecho | Desplazar el mapa |
| Rueda | Cambiar el zoom |
| 1 a 4 | Inspeccionar, marcar tala, dibujar acopio o construir |
| 5 | Quitar marcas de tala, recolección o acopio |
| 6 | Marcar arbustos para recolectar bayas |
| Espacio | Pausar o reanudar |
| Botón de velocidad | Alternar entre 1×, 2× y 4× |
| F11 | Alternar entre ventana y pantalla completa |
| Esc o Menú | Abrir la pausa para guardar o salir |

También podés elegir el modo de pantalla desde el menú principal o el de pausa.
Al redimensionar la ventana, el mapa aprovecha el espacio entre los paneles.

Cada árbol da 6 unidades de madera. La cabaña cuesta 8 y tiene dos plazas. El
depósito cuesta 12 y ofrece seis casillas interiores de acopio. Un colono carga
hasta 4 unidades por viaje. Los oficios fijos se mantienen hasta que el jugador
los cambia. El inspector muestra la actividad, los materiales y el avance.

El uso del edificio desgasta su estado. Por debajo del 75 %, una reparación
requiere 2 unidades de madera. Los colonos libres priorizan las reparaciones con
material disponible y después atienden los planos en orden de colocación.

Cada colono empieza con una ración en la pila del claro. Recolectar un arbusto
da cuatro raciones y lo agota. Cuando un colono tiene hambre, reserva una ración
en una pila accesible, pausa su tarea, come y retoma el trabajo si sigue siendo
posible. El inspector muestra su hambre, salud y si le falta comida accesible.
El hambre al máximo reduce la salud hasta que el colono consigue comer.

## Guardar y recuperar

**Menú → Guardar partida** escribe la colonia en su propio archivo H2 dentro de
`saves/` y confirma la escritura. Al salir con avances pendientes se puede
guardar, descartar o volver al juego. **Recuperar partida** lista las colonias
por nombre y fecha. **Continuar** abre la más reciente. Ambas opciones restauran
el juego en pausa, incluso durante una entrega, una reparación o un viaje para
comer. Las colonias anteriores a la comida reciben una provisión inicial y
arbustos en casillas accesibles al recuperar la partida.

Para usar otra carpeta de guardados o generar la distribución de escritorio:

```bash
./gradlew :desktop:run --args="/ruta/a/partidas"
./gradlew :desktop:installDist
```

La distribución queda en `desktop/build/install/desktop/`. Incluye las bibliotecas
nativas de libGDX y necesita un JDK 25.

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

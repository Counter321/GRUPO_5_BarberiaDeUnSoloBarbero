# GRUPO_5_BarberiaDeUnSoloBarbero

**Memoria del proyecto: Barbería de un solo barbero (programación multihilo)**

- **Módulo:** Programación de Servicios y Procesos (DAM2)
- **Grupo 5:** Fernando, Sergio Cadena y Aldair Mato
- **Repositorio GitHub:** https://github.com/Counter321/GRUPO_5_BarberiaDeUnSoloBarbero
- **Tablero Trello:** https://trello.com/b/TyUYw0eU/g5ut1ut2

> **Nota para el grupo (borrar antes de entregar):** cada uno rellena solo su apartado, en su rama y con su pull request. Las capturas se guardan en la carpeta `docs/capturas/` con el nombre que pone en cada hueco. Para ver cómo queda, en VS Code pulsad **Ctrl+Shift+V**.

---

## Índice

1. [Reparto del trabajo](#1-reparto-del-trabajo)
2. [El problema y sus puntos críticos](#2-el-problema-y-sus-puntos-críticos)
3. [Mecanismos de sincronización elegidos](#3-mecanismos-de-sincronización-elegidos)
4. [Estructura de datos de la cola de espera](#4-estructura-de-datos-de-la-cola-de-espera)
5. [Tratamiento de los tiempos límite](#5-tratamiento-de-los-tiempos-límite)
6. [Sincronización barbero-cliente](#6-sincronización-barbero-cliente)
7. [Interbloqueo, inanición y espera activa](#7-interbloqueo-inanición-y-espera-activa)
8. [Pruebas y resultados](#8-pruebas-y-resultados)
9. [Proceso seguido, problemas y soluciones](#9-proceso-seguido-problemas-y-soluciones)
10. [Uso de Git y Scrum](#10-uso-de-git-y-scrum)
11. [Bitácora](#11-bitácora)

---

## 1. Reparto del trabajo

| Integrante | Clases | Tarjetas de Trello |
|---|---|---|
| **Aldair** | `SalaEspera`, `Resultado` | Esqueleto del proyecto, `entrar()`, `siguienteCliente()`, `cerrar()` y contadores, `esperarTurno()` |
| **Sergio** | `Registro`, `Barbero` | `Registro.log()`, hilo del barbero, pruebas de estrés |
| **Fernando** | `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP`, `Main` | Clases de cliente y simulación principal |

Javadoc, memoria y bitácora: entre los tres.

---

## 2. El problema y sus puntos críticos

La barbería tiene un barbero, una silla de trabajo y N sillas de espera (en nuestra simulación, 4). Si no hay clientes, el barbero se duerme. Cuando llega un cliente y el barbero duerme, lo despierta y pasa directamente a cortarse el pelo, que dura 2000 ms. Si el barbero está ocupado, el cliente se sienta si hay silla libre y, si no la hay, se marcha. Hay tres tipos de cliente: el normal espera lo que haga falta, el impaciente se marcha si en 3 segundos no le han atendido, y el VIP se coloca el primero de la cola.

En el programa hay un hilo para el barbero, un hilo para cada cliente y el hilo principal (Main), que crea a los demás. Todos comparten un único objeto, la sala de espera (`SalaEspera`), y ahí es donde aparecen los problemas.

### Puntos críticos

| Punto crítico | Qué podría pasar sin sincronizar |
|---|---|
| La última silla libre | Dos clientes comprueban a la vez que queda una silla y se sientan los dos: habría 5 personas en 4 sillas. |
| El despertar del barbero | El barbero ve que no hay nadie y, justo antes de dormirse, llega un cliente y le avisa. El aviso se pierde y el barbero se queda dormido con un cliente esperando (despertar perdido). |
| La deserción del impaciente | Al impaciente se le acaban los 3 segundos justo cuando el barbero lo llama. Podría acabar atendido y marchado a la vez, y los contadores no cuadrarían. |
| La cabecera del VIP | Si un VIP se pone delante mientras el barbero saca al siguiente de la cola, el orden de la cola se puede romper. |

### Causa de fondo

Todos estos fallos tienen el mismo origen: varios hilos leen y modifican los mismos datos (la cola, si el barbero duerme y los contadores) al mismo tiempo, y operaciones como "comprobar si hay sitio y después sentarse" no son atómicas. Entre la comprobación y la acción, otro hilo puede cambiar los datos. Por eso hace falta que todas esas operaciones se hagan como un bloque que solo un hilo puede ejecutar a la vez.

---

## 3. Mecanismos de sincronización elegidos

Toda la información compartida (la cola de clientes, si el barbero duerme, el cliente que lo ha despertado, si la barbería está cerrada y los contadores) está dentro de un único objeto, `SalaEspera`. Ningún otro hilo toca esos datos directamente: siempre pasan por los métodos de la sala, y todos esos métodos trabajan con el mismo candado cogido. Así la sala funciona como un monitor.

### Herramientas que usamos

| Herramienta | Para qué la usamos |
|---|---|
| `ReentrantLock(true)` | Es el candado de la sala. Solo un hilo puede estar dentro a la vez, así que operaciones como "comprobar si hay silla y sentarse" se hacen de una vez, sin que otro hilo se meta en medio. El `true` lo hace justo: los hilos consiguen el candado por orden de llegada, y ninguno se queda esperando para siempre. |
| `Condition hayClientes` | Es donde duerme el barbero cuando no hay nadie. Cuando llega un cliente, le hace `signal()` para despertarlo. |
| `Condition turno` (una por cliente) | Es donde espera cada cliente sentado. Como cada uno tiene la suya, el barbero puede avisar justo al cliente que le toca, sin despertar a todos. |
| `await()` | Duerme al hilo y suelta el candado en un solo paso. Así ningún cliente puede llegar justo entre "no hay nadie" y "me duermo", y no hay despertares perdidos. Además, el hilo queda bloqueado sin gastar CPU. |
| `awaitNanos()` | Igual que `await()`, pero con tiempo máximo. Lo usa el cliente impaciente para esperar como mucho 3 segundos. |

Todos los `unlock()` están dentro de un `finally`, para que el candado se suelte siempre, aunque salte una excepción.

### Alternativas que descartamos

| Alternativa | Por qué no la elegimos |
|---|---|
| `synchronized` con `wait()` y `notify()` | Es de más bajo nivel, no permite que el bloqueo sea justo y solo tiene una cola de espera para todos los hilos. Con `notify()` no podríamos elegir a qué cliente despertar. |
| `Semaphore` | Serviría para contar las sillas libres, pero no resuelve el orden de la cola (el VIP delante) ni el aviso a cada cliente cuando le toca su turno. |
| `LinkedBlockingDeque` | Es una cola ya preparada para hilos, pero nos costaba más hacer de una sola vez "comprobar si hay sitio, sentarse e imprimir el mensaje", y el mensaje podía salir desordenado. |

Elegimos `ReentrantLock` con `Condition` porque nos da exclusión mutua, equidad y la posibilidad de avisar a cada hilo por separado, que es justo lo que necesita este problema.

---

## 4. Estructura de datos de la cola de espera

Los clientes que esperan sentados se guardan en una `ArrayDeque<Cliente>`, que es una cola doble: se pueden meter y sacar clientes por los dos extremos. Es justo lo que necesitamos, porque los clientes normales e impacientes entran por el final y los VIP por el principio, y el barbero siempre atiende al primero.

### Cómo entra y sale cada uno

| Quién | Operación | Qué hace |
|---|---|---|
| Cliente normal o impaciente | `addLast(c)` | Se sienta al final de la cola |
| Cliente VIP | `addFirst(c)` | Se coloca en la cabecera, delante de todos |
| Barbero | `pollFirst()` | Saca al primero de la cola para atenderlo |
| Cliente impaciente que se cansa | `remove(c)` | Sale de la cola y deja su silla libre |

El número de sillas ocupadas es simplemente el tamaño de la cola (`cola.size()`), y un cliente solo puede sentarse si `cola.size()` es menor que la capacidad N.

### El cliente que despierta al barbero

El cliente que llega cuando el barbero está dormido no entra en la cola: pasa directamente a la silla de trabajo. Lo guardamos aparte, en la variable `clienteDirecto`, y el barbero lo atiende antes que a nadie. Así no ocupa una silla de espera que no está usando.

### La cola no es segura para hilos por sí sola

`ArrayDeque` no está preparada para que varios hilos la usen a la vez. Por eso solo se toca dentro de los métodos de `SalaEspera`, siempre con el candado cogido. De esta forma, meter, sacar o quitar un cliente se hace de una vez, sin que otro hilo vea la cola a medias.

### Ejemplo con la salida real

```
[00:00.754] [VIP] Cliente #4 (VIP) entra y se coloca en CABECERA de la sala de espera. (Ocupación: 3/4)
[00:02.043] [CORTE] Barbero finaliza con Cliente #1 y llama a Cliente #4 (VIP).
```

Cuando llega el #4, ya estaban esperando el #2 y el #3. Como es VIP, se pone delante con `addFirst`, y cuando el barbero termina con el #1 lo llama a él antes que a los demás.

### Por qué `ArrayDeque` y no otra estructura

| Alternativa | Por qué no |
|---|---|
| `ArrayList` | Sacar al primero (`remove(0)`) obliga a mover todos los demás elementos una posición. |
| `LinkedList` | Funcionaría igual, pero gasta más memoria y es algo más lenta que `ArrayDeque`. |
| `PriorityQueue` | Ordena por prioridad, pero entre clientes del mismo tipo no respeta el orden de llegada sin añadir más datos. |
| Dos colas (una VIP y otra normal) | También valdría, pero complica contar las sillas ocupadas y quitar a un desertor. Con una sola cola es más sencillo. |

Un detalle de nuestra decisión: si llegan dos VIP, el último en llegar se pone el primero, porque el enunciado dice que el VIP se sitúa en la cabecera de la cola.

---

## 5. Tratamiento de los tiempos límite

El cliente impaciente solo espera 3 segundos a que el barbero lo llame. Si en ese tiempo no lo llaman, se levanta, deja su silla libre y se marcha. Lo importante es cómo espera esos 3 segundos y qué pasa si el tiempo se acaba justo cuando el barbero lo llama.

### Espera sin gastar CPU

El impaciente no espera con un bucle que mire el reloj una y otra vez. Eso sería espera activa: el hilo estaría ocupando la CPU todo el rato solo para preguntar si ya han pasado los 3 segundos. Por ejemplo, esto es lo que **no** hacemos:

```java
// MAL: espera activa
while (!c.atendido && System.currentTimeMillis() < fin) {
    // vuelve a preguntar sin parar
}
```

En su lugar, el cliente espera en su condición `turno` con `awaitNanos()`:

```java
long restanteNanos = TimeUnit.MILLISECONDS.toNanos(maxEsperaMs);
while (!c.atendido && restanteNanos > 0) {
    restanteNanos = c.turno.awaitNanos(restanteNanos);
}
```

Con `awaitNanos()` el hilo queda bloqueado y no gasta CPU. Se despierta solo en dos casos: cuando el barbero le hace `signal()` porque le toca, o cuando se acaba el tiempo.

Tampoco usamos `Thread.sleep(3000)`, porque el cliente dormiría los 3 segundos enteros aunque el barbero lo llamara antes, y además `sleep` no suelta el candado.

### Por qué va dentro de un `while`

`awaitNanos()` devuelve el tiempo que le queda por esperar. A veces un hilo se puede despertar sin que nadie le haya avisado (despertar espurio). Como la espera va dentro de un `while`, el cliente vuelve a comprobar si lo han atendido y, si no, sigue esperando solo el tiempo que le falta, no otros 3 segundos enteros.

### Atendido o desertor, nunca las dos cosas

Al salir del bucle, el cliente comprueba `c.atendido` con el candado cogido:

- Si es `true`, el barbero lo llamó a tiempo y se queda para el corte.
- Si es `false`, se le ha acabado el tiempo: sale de la cola con `cola.remove(c)`, se suma un desertor (`desertores++`) y se imprime el mensaje de `DESERCIÓN`.

El caso delicado es cuando al impaciente se le acaba el tiempo justo cuando el barbero lo va a llamar. Como el barbero (al poner `atendido = true`) y el cliente (al comprobarlo) usan el mismo candado, solo uno de los dos puede actuar primero:

- Si el barbero coge antes el candado, marca al cliente como atendido y el cliente, al comprobarlo, se queda.
- Si el cliente coge antes el candado, se saca de la cola y, cuando el barbero entra, ya no lo encuentra.

Así un cliente nunca puede acabar atendido y marchado a la vez, y los contadores siempre cuadran.

### Ejemplo con la salida real

```
[00:00.503] [ESPERA] Cliente #3 (Impaciente) se sienta en sala de espera. (Ocupación: 2/4)
[00:03.515] [DESERCIÓN] Cliente #3 ha superado los 3s de espera. ¡Se marcha impaciente! (Ocupación: 3/4)
[00:03.516] [ESPERA] Cliente #15 (Impaciente) se sienta en sala de espera. (Ocupación: 4/4)
```

El #3 se sienta a los 0,5 s y se marcha a los 3,5 s, justo 3 segundos después. Una milésima más tarde, el #15 ocupa la silla que ha dejado libre, lo que demuestra que `cola.remove(c)` libera la silla de verdad.

---

## 6. Sincronización barbero-cliente

> **Escribe: Sergio**

El barbero y los clientes comparten un único objeto, `SalaEspera`, que guarda la cola, `barberoDormido`, `clienteDirecto`, `cerrada` y los contadores. Todo se modifica con un `ReentrantLock(true)` cogido, y hay dos tipos de condiciones: `hayClientes` (donde duerme el barbero) y una condición `turno` por cada cliente (donde espera a que lo llamen).

**Bucle del barbero.** El hilo `Barbero` repite: `siguienteCliente(anterior)` → `cortarPelo()` (2000 ms) → vuelta a empezar. Si no hay nadie esperando, `siguienteCliente()` lo duerme con `hayClientes.await()`. El barbero no programa el dormir ni el despertar: lo hace la sala.

**Cliente que llega con el barbero dormido.** `entrar()` pone `barberoDormido = false`, guarda al cliente en `clienteDirecto` y hace `hayClientes.signal()`. Ese cliente pasa directamente a la silla de trabajo, sin ocupar silla de espera, y el barbero lo coge antes que a nadie de la cola.

**Llamar a un cliente concreto.** Cuando el barbero elige al siguiente, pone `atendido = true` y hace `turno.signal()` sobre la condición de **ese** cliente. No se despierta a todos los que esperan, solo al que le toca. El cliente impaciente espera con `awaitNanos()`: si se le acaba el tiempo, comprueba `atendido` con el mismo candado, y solo si sigue en `false` se marcha como desertor.

**El corte, fuera del candado.** `cortarPelo()` hace el `Thread.sleep(2000)` en la clase `Barbero`, sin tener cogido el candado de la sala. Mientras el barbero corta, los clientes pueden seguir entrando y sentándose. Si el `sleep` estuviera dentro de `siguienteCliente()`, la sala quedaría bloqueada durante cada corte.

**Fin de la simulación.** `cerrar()` pone `cerrada = true` y hace `hayClientes.signal()` por si el barbero está dormido. `siguienteCliente()` atiende primero a los que queden en la cola y, cuando no hay nadie y la sala está cerrada, devuelve `null`; entonces el barbero sale del bucle y el hilo termina.

---

## 7. Interbloqueo, inanición y espera activa

> **Escribe: Sergio**

**Sin interbloqueo (deadlock).** Solo hay un candado de sala, así que no puede haber espera circular entre candados. Cada `lock()` va con su `unlock()` en un `finally`, por lo que el candado se libera aunque haya una excepción. `Registro.log()` usa su propio monitor y se llama con el candado de la sala cogido, pero `Registro` nunca pide el candado de la sala, así que el orden de adquisición es siempre el mismo (sala → registro) y no se puede cerrar un ciclo.

**Sin inanición (starvation).** El candado es justo, `ReentrantLock(true)`: los hilos lo consiguen por orden de llegada, así que ninguno se queda esperándolo indefinidamente. La cola es FIFO, salvo los VIP, que van en cabecera; un VIP puede adelantar a un cliente normal, pero en la simulación hay un número finito de clientes, así que todos acaban siendo atendidos, se marchan por sala llena o desertan.

**Sin espera activa (busy-waiting).** Todas las esperas son bloqueantes: `await()` y `awaitNanos()` en la sala, y `Thread.sleep()` en el corte. No hay ningún bucle que pregunte sin parar si ha cambiado algo, así que los hilos que esperan no consumen CPU.

**Sin despertar perdido.** `await()` suelta el candado y se duerme en un solo paso. Como quien manda el `signal()` también tiene el candado cogido, no puede colarse entre la comprobación y el sueño, y el aviso nunca se pierde.

**Despertares espurios.** Todas las esperas van dentro de un `while` (por ejemplo `while (!c.atendido)`) y no de un `if`, de modo que si un hilo se despierta sin motivo vuelve a comprobar la condición y, si no se cumple, se duerme otra vez.

**El caso del cierre.** Sin el `signal()` de `cerrar()`, un barbero dormido nunca se enteraría de que la barbería ha cerrado: se quedaría esperando para siempre, el hilo no terminaría y el programa se quedaría colgado en el `barbero.join()` del `Main`.

---

## 8. Pruebas y resultados

**Ejecucion normal.** [00:10.040] [RESUMEN] Atendidos: 5 | Marchados por sala llena: 8 | Desertores: 2 | Total: 15/15

### 8.1 Ejecución normal (N = 4, 15 clientes)

![Ejecución normal](docs/capturas/prueba_normal.png)

Configuración: 4 sillas de espera, 15 clientes, uno cada 250 ms y cortes de 2000 ms. Los clientes con id múltiplo de 4 son VIP, los múltiplos de 3 impacientes (el 12 es VIP) y el resto normales.

Qué se observa en la salida:

- **Barbero dormido al inicio:** en `[00:00.043]` el barbero pasa a estado `DORMIDO` porque no hay clientes, y en `[00:00.103]` el cliente #1 entra y lo despierta (`LLEGADA`), pasando directamente a la silla de trabajo sin ocupar silla de espera.
- **VIP en cabecera:** el cliente #4 (VIP) llega en `[00:00.796]` con el #2 y el #3 ya esperando y se coloca en cabecera. Cuando el barbero termina con el #1 (`[00:02.126]`), llama primero al #4, aunque el #2, el #3 y el #5 llevaban más tiempo sentados.
- **Sala llena:** con las 4 sillas ocupadas desde `[00:01.046]`, los clientes #6, #7, #8 y #9 se marchan con `LLENO` entre `00:01.296` y `00:02.048`. Al liberarse una silla, el #10 se sienta en `[00:02.300]` y la sala vuelve a llenarse, por lo que se marchan también los #11, #12, #13 y #14. En total son 8 clientes por sala llena. Dos de ellos (#8 y #12) son VIP: el VIP solo pasa a la cabecera si hay silla libre, y si no la hay, se marcha igual que los demás. Y los impacientes #6 y #9 también se marchan por sala llena, no por deserción.
- **Deserciones:** hay dos, y las dos tras superar los 3 s de espera.
  - El #3 se sentó en `[00:00.544]` y desertó en `[00:03.552]`, sin llegar a ser llamado.
  - El #15 se sentó en `[00:03.555]` y desertó en `[00:06.556]`.
  - La silla que dejó libre el #3 la ocupó el #15 solo 3 ms después, lo que confirma que la deserción libera la silla.
- **Cierre automático:** cuando terminan todos los hilos de cliente, `Main` llama a `cerrar()` mientras el barbero aún está cortando al #10. En cuanto acaba (`[00:10.138]`), `siguienteCliente()` ve que la sala está cerrada y vacía, devuelve `null` y el hilo termina sin quedarse dormido. El programa acaba solo (`exit code 0`).
- **Formato:** todas las líneas tienen la forma `[mm:ss.mmm] [ETIQUETA] mensaje`, con los tiempos en orden creciente y sin líneas mezcladas.
- **Resumen final:** atendidos 5 (#1, #4, #2, #5 y #10) + marchados por sala llena 8 + desertores 2 = **15 clientes**.

### 8.2 Pruebas de estrés

| Prueba | Sillas (N) | Clientes | Atendidos | Marchados | Desertores | Total | ¿Termina? |
|---|---|---|---|---|---|---|---|
| Normal | 4 | 15 | 5 | 8 | 2 | 15 | Sí |
| Una sola silla | 1 | 15 | 3 | 12 | 0 | 15 | Sí |
| Muchas sillas | 10 | 15 | 9 | 2 | 4 | 15 | Sí |
| Muchos clientes | 4 | 50 | 9 | 33 | 8 | 50 | Sí |
| Llegadas sin pausa | 4 | 50 | 4 | 45 | 1 | 50 | Sí |

*"Marchados" son los clientes que se van por sala llena; los desertores se cuentan aparte.*

**Una sola silla** [00:06.065] [RESUMEN] Atendidos: 3 | Marchados por sala llena: 12 | Desertores: 0 | Total: 15/15
**Muchas sillas** [00:18.122] [RESUMEN] Atendidos: 9 | Marchados por sala llena: 2 | Desertores: 4 | Total: 15/15
**Muchos clientes** [00:18.039] [RESUMEN] Atendidos: 9 | Marchados por sala llena: 33 | Desertores: 8 | Total: 50/50
**Llegadas sin pausa** [00:08.057] [RESUMEN] Atendidos: 4 | Marchados por sala llena: 45 | Desertores: 1 | Total: 50/50

**Comprobación:** en las cinco pruebas `Atendidos + Marchados + Desertores = Total de clientes`, y el programa termina siempre sin bloquearse.

**Qué se observa:**

- **Una sola silla (N = 1):** 12 de 15 clientes se marchan por sala llena y no hay ningún desertor. Quien llega a sentarse espera como mucho un corte (unos 1,8 s), menos que los 3 s del impaciente.
- **Muchas sillas (N = 10):** casi nadie se marcha por sala llena (solo el #13 y el #14), pero aparecen 4 desertores (#3, #6, #9 y #15), porque la cola es larga y los impacientes agotan sus 3 s. Los VIP #8, #12 y #4 pasan por delante de los normales: el #2 se sentó en `00:00.255` y no fue atendido hasta `00:08.075`, pero acabó siéndolo.
- **Muchos clientes (50):** mismas tendencias que la ejecución normal, a mayor escala: 33 se marchan por sala llena y 8 desertan. Todos los cortes encadenados, sin ningún hueco, y el último termina en `00:18.034`.
- **Llegadas sin pausa:** los 50 clientes llegan en unos 12 ms. El #1 despierta al barbero, cuatro se sientan (#3, #4, #2 y #8) y los 45 restantes se marchan con `LLENO`. Se atiende primero a los VIP (#8 y #4) y luego al normal (#2); el impaciente #3 deserta a los 3 s. Las líneas de log salen con los ids desordenados porque los hilos compiten por el candado, pero los tiempos nunca retroceden y ninguna línea se mezcla.
- **Duración:** el programa dura casi exactamente 2 s por cliente atendido (6, 18, 18 y 8 s). El barbero nunca está parado una vez empieza, así que el rendimiento lo limita el barbero y no el número de sillas ni el ritmo de llegada.

**Conclusión:** ninguna prueba produce interbloqueo, cliente perdido ni línea mezclada. Cambiar el número de sillas, de clientes o el ritmo de llegada solo modifica el reparto entre atendidos, marchados y desertores.

---

## 9. Proceso seguido, problemas y soluciones

**Cómo empezamos.** Empezamos diseñando entre los tres las clases y los métodos que necesitaba el proyecto. Después, Aldair montó un esqueleto en `main` con 7 clases y un `TODO` por persona, repartió el trabajo y lo añadió a Trello, al documento de Google y a GitHub. A partir de ahí cada uno trabajó su parte en su propia rama: yo me encargué de `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP` y `Main`, y empecé por la clase base y el cliente normal para que los demás tipos pudieran heredar de ellas.

**Problemas encontrados y cómo se resolvieron.**

| Problema | Solución |
|---|---|
| Se subieron ramas a `main` sin revisión y `main` dejó de compilar | Se corrigieron `Cliente` y `Main` y acordamos que todo cambio va por pull request revisada por otro compañero |
| `Main` usaba `boolean` donde la sala devolvía `Resultado` (tres casos posibles) | Se cambió el `Main` para trabajar con `Resultado` |
| Una PR revertida y otra que borraba código | Se hizo un revert y se abrió una nueva PR limpia |
| La revisión de la PR #9 detectó tres fallos: barbero dormido al cerrar, `entrar()` tras cerrar y `LLENO` fuera del candado | Se corrigieron en la misma PR y se reabrió para revisarla de nuevo |
| Con el `Main` original nunca se veía un VIP en cabecera | Se cambió para que el cliente 4 sea VIP |
| El mensaje de deserción no seguía el formato del enunciado | Se ajustó a `[DESERCIÓN] ... ¡Se marcha impaciente!` |

**Qué aprendimos.** Lo más importante fue ver que, en un trabajo en equipo con hilos, un fallo pequeño (un `boolean` donde hacían falta tres resultados, o una comprobación hecha fuera del candado) puede romper el programa entero o dar errores que solo aparecen a veces. También aprendimos que revisar el código de otro compañero antes de fusionarlo no es un trámite: la revisión de la PR #9 encontró tres fallos reales, y el problema de `main` sin compilar se habría evitado si ninguna rama hubiera llegado a `main` sin revisar. Por último, probar el programa con el `Main` y los distintos tipos de cliente nos sirvió para detectar cosas que a simple vista no se veían, como que nunca salía un VIP en cabecera.

---

## 10. Uso de Git y Scrum

**Git.** Trabajamos con una rama por persona, una pull request por tarjeta y la revisión de otro compañero antes de hacer el merge. Tras los problemas de los primeros días, ningún cambio entra en `main` sin pasar por una PR revisada.

Pull requests (PRs):

- **#1:** primeras versiones de `Registro` y `Barbero` (Sergio). Se fusionó sin revisión y con mensajes poco claros, así que se revirtió.
- **#2:** `entrar()`: capacidad N, VIP en cabecera y despertar al barbero (Aldair).
- **#3:** revert de la #1 para dejar `main` como estaba (Aldair).
- **#4:** clases `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP` y `Main` (Fernando). Se fusionó sin revisión y `main` dejó de compilar; Aldair lo corrigió después.
- **#5:** PR que borraba código en vez de añadirlo (Sergio). Se cerró sin fusionar.
- **#6:** `Registro.log()` con la marca de tiempo `[mm:ss.mmm]` (Sergio), revisada por Aldair.
- **#7:** hilo del `Barbero` con el bucle de atención y el corte de 2000 ms (Sergio).
- **#8:** `siguienteCliente()` (Aldair).
- **#9:** `cerrar()` y contadores (Aldair). La revisión detectó tres fallos y se corrigieron en la misma PR.
- **#10:** `esperarTurno()` y mensaje de deserción con el formato del enunciado (Aldair).
- **#11:** cambio del `Main` para que el cliente 4 sea VIP y se vea la cabecera (Aldair).
- **#12:** esqueleto de `MEMORIA.md` con la bitácora de los días 1 a 5, y nuevo `README` (Aldair).
- **#13:** apartados 6, 7 y 8 de la memoria (Sergio).

![Historial de PRs](docs/capturas/git_prs.png)

**Scrum.** Organizamos el trabajo en un tablero de Trello con estas columnas: *Historias de usuario*, *Backlog*, *En proceso*, *En pruebas*, *Terminado* y *Objetivos del sprint*. Cada tarjeta explica la tarea en tres partes:

- **Qué pasa en la barbería:** la situación que se quiere resolver, contada con el ejemplo de la barbería.
- **Qué hay que hacer en Java:** la tarea técnica concreta.
- **Hecho cuando:** el criterio para dar la tarjeta por terminada.

El flujo de una tarjeta es el siguiente: el autor la pasa a *En proceso* al empezar y a *En pruebas* al abrir la PR; quien revisa la PR y hace el merge la pasa a *Terminado*.

---

## 11. Bitácora

### Día 1 (25/11/2026)

![Inicio día 1](docs/capturas/dia1_inicio.png)

- **Aldair:** Hice un esqueleto con 7 clases para poder trabajar entre las 3 personas del grupo. Repartí el trabajo entre los 3 integrantes y lo añadí a Trello, al documento de Google y a GitHub. Mis clases: `SalaEspera.java` y `Resultado.java`.
- **Sergio:** Clases asignadas: `Registro.java` (la primera, porque la usamos todos) y `Barbero.java`.
- **Fernando:** Empecé la estructura del proyecto y las clases `Cliente` y `ClienteNormal`. Clases asignadas: `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP` y `Main`.

Hoy declaramos las tareas de cada uno, las repartimos y empezamos a trabajar en ellas.

![Final día 1](docs/capturas/dia1_final.png)

### Día 2 (26/11/2026)

![Inicio día 2](docs/capturas/dia2_inicio.png)

- **Aldair:** Avancé con la tarjeta de `entrar()` y subí una pull request para que se revisara. Después creé mi rama `Rama_Aldair` para trabajar independientemente de los demás.
- **Sergio:** Hice la clase Barbero; como el día anterior terminé la clase Registro, las mandé en una pull request para que las revisaran.
- **Fernando:** Terminé las clases `Cliente` y `ClienteNormal` y las subí a GitHub en una rama nueva para mi parte del trabajo.

![Final día 2](docs/capturas/dia2_final.png)

### Día 3 (27/11/2026)

![Inicio día 3](docs/capturas/dia3_inicio.png)

- **Aldair:** Tuve que corregir el código porque se subieron ramas a `main` sin pasar antes por una revisión, lo que comprometía el trabajo de los demás. El código de Fernando solo tenía algunos errores.
- **Sergio:** Revisé las ramas de Aldair y Fernando. La de Aldair estaba correcta y la subí a `main`; en la de Fernando no me fijé en que tenía un error y también la subí. Tuve que borrar mi rama porque surgió un error.
- **Fernando:** Empecé las dos clases de cliente que faltaban, además del `Main`.

Al final del día se había revertido la PR #1 y estaban fusionadas en `main` la PR #2 (`entrar()`) y la PR #4 (clases de cliente y `Main`).

![Final día 3](docs/capturas/dia3_final.png)

### Día 4

![Inicio día 4](docs/capturas/dia4_inicio.png)

- **Aldair:** Terminé la tarjeta `entrar()` y empecé con la siguiente, `siguienteCliente()`, aunque ese día no llegué a terminarla.
- **Fernando:** Terminé las dos clases de cliente que faltaban junto al `Main` y empecé a hacer pruebas para comprobar que todo funcionaba correctamente.
- **Sergio:** Tuve que crear una rama nueva, bajar de nuevo todo lo de `main` y volver a hacer mis tarjetas desde el principio.

Este día no se subieron cambios nuevos al repositorio.

![Final día 4](docs/capturas/dia4_final.png)

### Día 5 (02/12/2026)

![Inicio día 5](docs/capturas/dia5_inicio.png)

- **Aldair:** Corregí `Cliente` y `Main` porque `main` no compilaba. Terminé las tarjetas `siguienteCliente()` (PR #8) y `cerrar()` con contadores (PR #9), y apliqué los cambios que pidió Sergio en la revisión. Después hice `esperarTurno()`, ajusté el mensaje de deserción al formato del enunciado y cambié el `Main` para que se vea un VIP en cabecera.
- **Sergio:** En mi nueva rama terminé las clases `Registro` y `Barbero`, y revisé y fusioné las PRs de mis compañeros.
- **Fernando:** Seguí haciendo pruebas con el `Main` y las clases de cliente para comprobar que todo funciona.

![Final día 5](docs/capturas/dia5_final.png)

### Día 6 (03/12/2026)

![Inicio día 6](docs/capturas/dia6_inicio.png)

- **Aldair:** Terminé todas mis tarjetas de código (PR #10, `esperarTurno()`, y PR #11, VIP en el `Main`). Después creé el esqueleto de la memoria y el nuevo README (PR #12) y escribí mis apartados 2 y 3.
- **Sergio:** Revisé y fusioné las PRs #10, #11 y #12.
- **Fernando:** Sin cambios en el repositorio este día.


![Final día 6](docs/capturas/dia6_final.png)

### Día 7 (08/12/2026)

![Inicio día 7](docs/capturas/dia7_inicio.png)

Desde el 04/12 hasta hoy cada uno terminó sus apartados de la memoria:

- **Aldair:** Escribí los apartados 4 y 5 de la memoria, completé la lista de pull requests del apartado 10 y pasé la bitácora del documento de Google a la memoria.
- **Sergio:** Escribí los apartados 6, 7 y 8 de la memoria, con las pruebas de estrés (PR #13).
- **Fernando:** Escribí los apartados 9 y 10 de la memoria y subí las capturas de Trello de la bitácora.

Al final del día quedan terminados la memoria y el Javadoc.

![Final día 7](docs/capturas/dia7_final.png)
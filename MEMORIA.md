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

> **Escribe: Aldair**

<!-- Qué escribir:
- Descripción del problema: 1 barbero (hilo), 1 silla de trabajo, N sillas de espera; corte de 2000 ms; los tres tipos de cliente.
- Qué hilos hay: Main, Barbero y un hilo por cliente; todos comparten la SalaEspera.
- Puntos críticos (race conditions) y QUÉ pasaría sin sincronizar:
  1. La última silla libre: dos clientes comprueban a la vez que hay sitio y se sientan los dos (5 personas en 4 sillas).
  2. El despertar del barbero: un cliente llega justo entre "no hay nadie" y "me duermo" y el aviso se pierde (despertar perdido): barbero dormido con gente esperando.
  3. La deserción en el último momento: al impaciente se le acaba el tiempo justo cuando el barbero lo llama; podría acabar atendido y marchado a la vez.
  4. El VIP en cabecera: si dos hilos tocan la cola a la vez, se puede corromper el orden.
- Causa raíz: varios hilos leen y modifican el mismo estado (cola, barberoDormido, contadores) y la operación "comprobar y después actuar" no es atómica.
-->

---

## 3. Mecanismos de sincronización elegidos

> **Escribe: Aldair**

<!-- Qué escribir:
- SalaEspera es el único objeto compartido (monitor): todo el estado está dentro y solo se toca con el candado cogido.
- ReentrantLock(true): exclusión mutua; el true lo hace JUSTO (los hilos entran por orden de llegada, sin inanición).
- Condition hayClientes: donde duerme el barbero. Condition turno (una por cliente): donde espera cada cliente.
- await() suelta el candado y bloquea en un solo paso (evita el despertar perdido). signal() despierta.
- Tabla de alternativas descartadas y por qué:
  | Alternativa | Por qué no |
  | synchronized + wait/notify | bajo nivel, sin equidad, una sola cola de espera para todos |
  | Semaphore | sirve para contar sillas, pero no da el orden VIP ni el aviso individual a cada cliente |
  | LinkedBlockingDeque | válido, pero cuesta hacer atómicos "comprobar sitio + sentarse + imprimir" |
-->

---

## 4. Estructura de datos de la cola de espera

> **Escribe: Aldair**

<!-- Qué escribir:
- ArrayDeque<Cliente> (cola doble): se puede añadir y sacar por los dos extremos.
- Cliente normal e impaciente: addLast (al final). VIP: addFirst (cabecera). Barbero: pollFirst (siempre el primero). Desertor: remove(c) (deja su silla libre).
- No es thread-safe por sí sola: por eso solo se toca con el candado cogido.
- clienteDirecto: el cliente que despierta al barbero no ocupa silla de espera, pasa directo a la silla de trabajo.
- Ejemplo con la salida real: el #4 VIP entra en cabecera y el barbero lo llama antes que al #2.
-->

---

## 5. Tratamiento de los tiempos límite

> **Escribe: Aldair**

<!-- Qué escribir:
- El impaciente espera con turno.awaitNanos(restante), no con un bucle que mire el reloj: está BLOQUEADO, no gasta CPU (sin espera activa).
- awaitNanos devuelve el tiempo que le queda: si se despierta antes (despertar espurio), vuelve a esperar solo lo que falta. Por eso va en un while.
- Al terminar, comprueba c.atendido CON EL CANDADO COGIDO:
  - true: el barbero lo llamó a tiempo, se queda.
  - false: se saca de la cola, desertores++ e imprime [DESERCIÓN].
- Por qué nunca acaba atendido y marchado a la vez: las dos decisiones se toman con el mismo candado, solo una puede ocurrir primero.
- Ejemplo real: el #3 se sienta a los 0,5 s y se marcha a los 3,5 s; su silla la ocupa el #15 al instante.
-->

---

## 6. Sincronización barbero-cliente

> **Escribe: Sergio**

<!-- Qué escribir:
- Bucle del barbero: siguienteCliente() -> cortarPelo() 2000 ms -> repetir.
- Si no hay clientes, siguienteCliente() lo duerme con hayClientes.await().
- El cliente que llega con el barbero dormido: barberoDormido = false, clienteDirecto = c y hayClientes.signal().
- Cuando el barbero elige cliente: atendido = true y turno.signal() a ESE cliente concreto (no despierta a todos).
- El corte se hace FUERA del candado: mientras corta, los clientes pueden seguir entrando y sentándose.
- Fin: cerrar() pone cerrada = true y hace signal(); siguienteCliente() devuelve null y el barbero sale del bucle.
-->

---

## 7. Interbloqueo, inanición y espera activa

> **Escribe: Sergio**

<!-- Qué escribir:
- Sin interbloqueo (deadlock): solo hay UN candado, así que no puede haber espera circular entre candados. Además todo unlock() está en un finally.
- Sin inanición (starvation): ReentrantLock(true) da el candado por orden de llegada.
- Sin espera activa (busy-waiting): todas las esperas son await()/awaitNanos(), nunca bucles que pregunten sin parar.
- Sin despertar perdido: await() suelta el candado y duerme en un paso.
- Despertares espurios: todas las esperas van en while, no en if.
- El caso del cierre: sin el signal() de cerrar() el barbero se quedaría dormido para siempre y el programa no terminaría.
-->

---

## 8. Pruebas y resultados

> **Escribe: Sergio**

### 8.1 Ejecución normal (N = 4, 15 clientes)

![Ejecución normal](docs/capturas/prueba_normal.png)

<!-- Comentar la salida: VIP en cabecera, deserciones a los 3 s, sala llena, cierre automático. -->

### 8.2 Pruebas de estrés

| Prueba | Sillas (N) | Clientes | Atendidos | Marchados | Desertores | Total | ¿Termina? |
|---|---|---|---|---|---|---|---|
| Normal | 4 | 15 | 5 | 8 | 2 | 15 | Sí |
| Una sola silla | 1 | 15 | | | | | |
| Muchas sillas | 10 | 15 | | | | | |
| Muchos clientes | 4 | 50 | | | | | |
| Llegadas sin pausa | 4 | 50 | | | | | |

<!-- La comprobación clave en todas: Atendidos + Marchados + Desertores = Total de clientes, y el programa termina siempre (sin bloqueos). Poner captura de cada prueba. -->

---

## 9. Proceso seguido, problemas y soluciones

> **Escribe: Fernando**
>
> **Cómo empezamos.** Empezamos diseñando entre los tres las clases y los métodos que necesitaba el proyecto. Después, Aldair montó un esqueleto en `main` con 7 clases y un `TODO` por persona, repartió el trabajo y lo añadió a Trello, al documento de Google y a GitHub. A partir de ahí cada uno trabajó su parte en su propia rama: yo me encargué de `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP` y `Main`, y empecé por la clase base y el cliente normal para que los demás tipos pudieran heredar de ellas.
>
> **Problemas encontrados y cómo se resolvieron.**
>
> | Problema | Solución |
> |---|---|
> | Se subieron ramas a `main` sin revisión y `main` dejó de compilar | Se corrigieron `Cliente` y `Main` y acordamos que todo cambio va por pull request revisada por otro compañero |
> | `Main` usaba `boolean` donde la sala devolvía `Resultado` (tres casos posibles) | Se cambió el `Main` para trabajar con `Resultado` |
> | Una PR revertida y otra que borraba código | Se hizo un revert y se abrió una nueva PR limpia |
> | La revisión de la PR #9 detectó tres fallos: barbero dormido al cerrar, `entrar()` tras cerrar y `LLENO` fuera del candado | Se corrigieron en la misma PR y se reabrió para revisarla de nuevo |
> | Con el `Main` original nunca se veía un VIP en cabecera | Se cambió para que el cliente 4 sea VIP |
> | El mensaje de deserción no seguía el formato del enunciado | Se ajustó a `[DESERCIÓN] ... ¡Se marcha impaciente!` |
>
> **Qué aprendimos.** Lo más importante fue ver que, en un trabajo en equipo con hilos, un fallo pequeño (un `boolean` donde hacían falta tres resultados, o una comprobación hecha fuera del candado) puede romper el programa entero o dar errores que solo aparecen a veces. También aprendimos que revisar el código de otro compañero antes de fusionarlo no es un trámite: la revisión de la PR #9 encontró tres fallos reales, y el problema de `main` sin compilar se habría evitado si ninguna rama hubiera llegado a `main` sin revisar. Por último, probar el programa con el `Main` y los distintos tipos de cliente nos sirvió para detectar cosas que a simple vista no se veían, como que nunca salía un VIP en cabecera.



<!-- Qué escribir:
- Cómo empezamos: diseño en grupo de clases y métodos, esqueleto en main con un TODO por persona.
- Problemas y cómo se resolvieron, por ejemplo:
  | Problema | Solución |
  | Se subieron ramas a main sin revisión y main dejó de compilar | Se corrigió Cliente y Main y acordamos que todo cambio va por PR revisada por otro compañero |
  | Main usaba boolean donde la sala devolvía Resultado (tres casos) | Se cambió a Resultado |
  | Una PR revertida y otra que borraba código | Revert y nueva PR limpia |
  | La revisión de la PR #9 detectó tres fallos (barbero dormido al cerrar, entrar() tras cerrar, LLENO fuera del candado) | Se corrigieron en la misma PR y se reabrió |
  | Con el Main original nunca se veía un VIP en cabecera | Se cambió para que el cliente 4 sea VIP |
  | El mensaje de deserción no seguía el formato del enunciado | Se ajustó a [DESERCIÓN] ... ¡Se marcha impaciente! |
- Qué aprendimos.
-->



## 10. Uso de Git y Scrum

> **Git.** Trabajamos con una rama por persona, una pull request por tarjeta y la revisión de otro compañero antes de hacer el merge. Tras los problemas de los primeros días, ningún cambio entra en `main` sin pasar por una PR revisada.
>
> Pull requests (PRs):
>
> - **#2:** <!-- Fernando: completar con lo que hizo esta PR -->
> - **#6 y #7:** <!-- Fernando: completar con lo que hizo cada una -->
> - **#8:** `siguienteCliente()` (Aldair).
> - **#9:** `cerrar()` y contadores (Aldair). La revisión detectó tres fallos y se corrigieron en la misma PR.
> - **#10:** `esperarTurno()` (Aldair).
> - **#11:** mensaje de deserción con el formato del enunciado y cambio del `Main` para que se vea un VIP en cabecera (Aldair).
>
> ![Historial de PRs](docs/capturas/git_prs.png)
>
> **Scrum.** Organizamos el trabajo en un tablero de Trello con estas columnas: *Historias de usuario*, *Backlog*, *En proceso*, *En pruebas*, *Terminado* y *Objetivos del sprint*. Cada tarjeta explica la tarea en tres partes:
>
> - **Qué pasa en la barbería:** la situación que se quiere resolver, contada con el ejemplo de la barbería.
> - **Qué hay que hacer en Java:** la tarea técnica concreta.
> - **Hecho cuando:** el criterio para dar la tarjeta por terminada.
>
> El flujo de una tarjeta es el siguiente: el autor la pasa a *En proceso* al empezar y a *En pruebas* al abrir la PR; quien revisa la PR y hace el merge la pasa a *Terminado*.


<!-- Qué escribir:
- Git: una rama por persona, una PR por tarjeta, revisión de otro compañero antes del merge. Lista de PRs (#2, #6 a #11) con qué hizo cada una.
- Captura del historial de commits o de la lista de PRs: docs/capturas/git_prs.png
- Scrum: columnas del tablero (Historias de usuario, Backlog, En proceso, En pruebas, Terminado, Objetivos del sprint), tarjetas con QUÉ PASA EN LA BARBERÍA / QUÉ HAY QUE HACER EN JAVA / HECHO CUANDO.
- Flujo de una tarjeta: el autor la pasa a En proceso y a En pruebas al abrir la PR; quien revisa y hace merge la pasa a Terminado.
-->

---

## 11. Bitácora

> **Responsable de pasarla: Fernando. Cada uno revisa y completa sus textos.**

### Día 1 (25/11/2026)

![Inicio día 1](docs/capturas/dia1_inicio.png)

- **Aldair:** Hice un esqueleto con 7 clases para poder trabajar entre las 3 personas del grupo. Repartí el trabajo entre los 3 integrantes y lo añadí a Trello, al documento de Google y a GitHub. Mis clases: `SalaEspera.java` y `Resultado.java`.
- **Sergio:** Clases asignadas: `Registro.java` (la primera, porque la usamos todos) y `Barbero.java`.
- **Fernando:** Empecé la estructura del proyecto y las clases `Cliente` y `ClienteNormal`. Clases asignadas: `Cliente`, `ClienteNormal`, `ClienteImpaciente`, `ClienteVIP` y `Main`.

Hoy declaramos las tareas de cada uno, las repartimos y empezamos a trabajar en ellas.

![Final día 1](docs/capturas/dia1_final.png)

### Día 2

![Inicio día 2](docs/capturas/dia2_inicio.png)

- **Aldair:** Avancé con la tarjeta 1 y subí una pull request para que se revisara. Después creé mi rama `Rama_Aldair` para trabajar independientemente de los demás.
- **Sergio:** Hice la clase Barbero; como ayer terminé la clase Registro, las mandé en una pull request para que las revisaran. <!-- Sergio: completa la frase, en el documento estaba cortada -->
- **Fernando:** Terminé las clases `Cliente` y `ClienteNormal` y las subí a GitHub en una rama nueva para mi parte del trabajo.

![Final día 2](docs/capturas/dia2_final.png)

### Día 3

![Inicio día 3](docs/capturas/dia3_inicio.png)

- **Aldair:** Tuve que corregir el código porque se subieron ramas a `main` sin pasar antes por una revisión, lo que comprometía el trabajo de los demás. El código de Fernando solo tenía algunos errores.
- **Sergio:** Revisé las ramas de Aldair y Fernando. La de Aldair estaba correcta y la subí a `main`; en la de Fernando no me fijé en que tenía un error y también la subí. Tuve que borrar mi rama porque surgió un error.
- **Fernando:** Empecé las dos clases de cliente que faltaban, además del `Main`.

<!-- FALTA: final del día 3 (texto y captura). Si no hay captura, usad el registro de actividad de Trello y decidlo aquí. -->

![Final día 3](docs/capturas/dia3_final.png)

### Día 4

![Inicio día 4](docs/capturas/dia4_inicio.png)

- **Aldair:** <!-- completar -->
- **Sergio:** <!-- completar -->
- **Fernando:** Terminé las dos clases de cliente que faltaban junto al `Main` y empecé a hacer pruebas para comprobar que todo funcionaba correctamente.

<!-- FALTA: final del día 4 (texto y captura). -->

![Final día 4](docs/capturas/dia4_final.png)

### Día 5 (02/12/2026)

![Inicio día 5](docs/capturas/dia5_inicio.png)

- **Aldair:** Corregí `Cliente` y `Main` porque `main` no compilaba. Terminé las tarjetas `siguienteCliente()` (PR #8) y `cerrar()` con contadores (PR #9), y apliqué los cambios que pidió Sergio en la revisión. Después hice `esperarTurno()` (PR #10), ajusté el mensaje de deserción al formato del enunciado y cambié el `Main` para que se vea un VIP en cabecera (PR #11).
- **Sergio:** Creé mi nueva rama, terminé las clases `Registro` y `Barbero` y revisé y fusioné las PRs de mis compañeros.
- **Fernando:** Seguí haciendo pruebas con el `Main` y las clases de cliente para comprobar que todo funciona.

![Final día 5](docs/capturas/dia5_final.png)

### Día 6

![Inicio día 6](docs/capturas/dia6_inicio.png)

- **Aldair:** <!-- completar -->
- **Sergio:** <!-- completar -->
- **Fernando:** <!-- completar -->

![Final día 6](docs/capturas/dia6_final.png)

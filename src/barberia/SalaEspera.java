package barberia;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Sala de espera de la barbería: el recurso compartido entre el barbero y
 * los clientes.
 * <p>
 * Todos los datos compartidos (la cola, las sillas ocupadas, si el barbero
 * duerme y los contadores) están aquí dentro y solo se modifican con un
 * {@code ReentrantLock(true)} (justo) cogido. El barbero espera en la
 * condición {@code hayClientes} y cada cliente en su propia condición
 * {@code turno}.
 *
 * @author Aldair
 * @version 0.6
 */
public class SalaEspera {

    /**
     * Candado que protege todos los datos de la sala. Es justo ({@code true}):
     * los hilos lo consiguen por orden de llegada, así nadie se queda
     * esperándolo para siempre (sin inanición).
     */
    private final ReentrantLock lock = new ReentrantLock(true);

    /** Condición donde duerme el barbero cuando no hay clientes. */
    private final Condition hayClientes = lock.newCondition();

    /**
     * Cola de clientes sentados en la sala de espera. Los VIP se añaden al
     * principio y los demás al final; el barbero saca siempre del principio.
     * Solo se toca con el candado cogido.
     */
    private final Deque<Cliente> cola = new ArrayDeque<>();

    /** Número de sillas de espera (N). */
    private final int capacidad;

    /** Si el barbero está dormido esperando clientes. */
    private boolean barberoDormido = false;

    /**
     * Cliente que ha despertado al barbero y pasa directamente a la silla de
     * trabajo, sin ocupar silla de espera. Lo recoge
     * {@link #siguienteCliente(Cliente)}.
     */
    private Cliente clienteDirecto = null;

    /** Si la barbería ha cerrado y ya no entran clientes. */
    private boolean cerrada = false;

    /** Clientes atendidos por el barbero. */
    private int atendidos = 0;

    /** Clientes que se han marchado porque la sala estaba llena. */
    private int marchadosLleno = 0;

    /** Clientes impacientes que se han marchado sin ser atendidos. */
    private int desertores = 0;

    /**
     * Crea una sala de espera con un número fijo de sillas.
     *
     * @param numSillas número de sillas de espera (N)
     */
    public SalaEspera(int numSillas) {
        this.capacidad = numSillas;
    }

    /**
     * Intenta que un cliente entre en la barbería.
     * <p>
     * En un solo paso, con el candado cogido, decide si el cliente despierta
     * al barbero, se sienta (al final o en cabecera si es VIP) o se marcha
     * porque no hay silla libre o la barbería está cerrada. Al hacerlo todo
     * con el candado cogido, dos clientes no pueden ocupar a la vez la última
     * silla (se evita la race condition de comprobar y después actuar), y los
     * mensajes salen en el mismo orden en que pasan las cosas.
     *
     * @param c cliente que llega
     * @return {@link Resultado#AL_BARBERO}, {@link Resultado#SENTADO} o
     *         {@link Resultado#LLENO} (también si la barbería está cerrada)
     */
    public Resultado entrar(Cliente c) {
        lock.lock();
        try {
            String nombre = "Cliente #" + c.getIdCliente() + " (" + c.getTipo() + ")";

            // 0. La barbería ya ha cerrado: no entra nadie más
            if (cerrada) {
                Registro.log("CERRADA", nombre + " encuentra la barbería cerrada y se marcha.");
                return Resultado.LLENO;
            }

            // 1. El barbero duerme: el cliente lo despierta y pasa directo a la silla de trabajo
            if (barberoDormido) {
                barberoDormido = false;
                clienteDirecto = c;
                Registro.log("LLEGADA", nombre + " entra y DESPIERTA al barbero.");
                hayClientes.signal();
                return Resultado.AL_BARBERO;
            }

            // 2. No queda silla libre: se marcha
            if (cola.size() >= capacidad) {
                marchadosLleno++;
                Registro.log("LLENO", nombre + " encuentra la sala llena y se marcha.");
                return Resultado.LLENO;
            }

            // 3. Hay silla libre: se sienta (el VIP en cabecera)
            c.atendido = false;
            c.turno = lock.newCondition();
            if (c.esVip()) {
                cola.addFirst(c);
                Registro.log("VIP", nombre + " entra y se coloca en CABECERA de la sala de espera."
                        + " (Ocupación: " + cola.size() + "/" + capacidad + ")");
            } else {
                cola.addLast(c);
                Registro.log("ESPERA", nombre + " se sienta en sala de espera."
                        + " (Ocupación: " + cola.size() + "/" + capacidad + ")");
            }
            return Resultado.SENTADO;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Bloquea al cliente hasta que el barbero lo llame.
     * <p>
     * Todo se hace con el candado cogido. El cliente espera en su propia
     * condición {@code turno}, que el barbero señala en
     * {@link #siguienteCliente(Cliente)}. La espera es bloqueante (sin espera
     * activa) y va en un bucle {@code while} por los despertares espurios.
     * <ul>
     * <li>Sin límite ({@code getMaxEsperaMs() == 0}, normal y VIP): espera con
     * {@code await()} hasta que lo atiendan.</li>
     * <li>Con límite (impaciente): espera con {@code awaitNanos()} el tiempo que
     * le queda. Si se agota y no lo han llamado, se saca de la cola, se suma un
     * desertor y se marcha.</li>
     * </ul>
     * Como marcharse y ser llamado se deciden con el mismo candado, un cliente
     * nunca puede estar atendido y marchado a la vez: si el barbero lo llama
     * justo cuando se le acaba el tiempo, {@code atendido} ya es {@code true} y
     * se queda.
     *
     * @param c cliente que espera
     * @return {@code true} si lo atienden; {@code false} si se marcha por
     *         impaciencia
     * @throws InterruptedException si el hilo es interrumpido mientras espera
     */
    public boolean esperarTurno(Cliente c) throws InterruptedException {
        lock.lock();
        try {
            long maxEsperaMs = c.getMaxEsperaMs();

            // Normal y VIP: esperan lo que haga falta
            if (maxEsperaMs <= 0) {
                while (!c.atendido) {
                    c.turno.await();
                }
                return true;
            }

            // Impaciente: espera como mucho maxEsperaMs
            long restanteNanos = TimeUnit.MILLISECONDS.toNanos(maxEsperaMs);
            while (!c.atendido && restanteNanos > 0) {
                restanteNanos = c.turno.awaitNanos(restanteNanos);
            }

            // Se comprueba con el candado cogido: si el barbero lo ha llamado, se queda
            if (c.atendido) {
                return true;
            }

            // Se le ha acabado el tiempo sin que lo llamen: deja la silla libre y se va
            cola.remove(c);
            desertores++;
            Registro.log("DESERCION", "Cliente #" + c.getIdCliente() + " (" + c.getTipo()
                    + ") se cansa de esperar tras " + maxEsperaMs + " ms y abandona la barbería."
                    + " (Ocupación: " + cola.size() + "/" + capacidad + ")");
            return false;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Imprime el corte del cliente anterior y devuelve el siguiente cliente
     * de la cola.
     * <p>
     * Todo se hace con el candado cogido. Si no hay nadie, el barbero se
     * duerme en la condición {@code hayClientes} hasta que llegue un cliente.
     * {@code await()} suelta el candado y duerme en un solo paso, así que no
     * puede haber despertar perdido, y como el barbero queda bloqueado no hay
     * espera activa. Lo usa el barbero.
     *
     * @param anterior cliente al que acaba de atender, o {@code null} la
     *                 primera vez
     * @return el siguiente cliente, o {@code null} si la barbería está
     *         cerrada y no queda nadie
     * @throws InterruptedException si el barbero es interrumpido mientras duerme
     */
    public Cliente siguienteCliente(Cliente anterior) throws InterruptedException {
        lock.lock();
        try {
            Cliente siguiente = sacarSiguiente();

            // Fin del corte anterior (y a quién llama, si hay alguien esperando)
            if (anterior != null) {
                String fin = "Barbero finaliza con Cliente #" + anterior.getIdCliente();
                if (siguiente != null) {
                    Registro.log("CORTE", fin + " y llama a Cliente #" + siguiente.getIdCliente()
                            + " (" + siguiente.getTipo() + ").");
                } else {
                    Registro.log("CORTE", fin + ".");
                }
            }

            // No hay nadie: el barbero duerme (while por los despertares espurios)
            while (siguiente == null) {
                if (cerrada) {
                    barberoDormido = false;
                    return null;
                }
                barberoDormido = true;
                Registro.log("BARBERO", "No hay clientes. El barbero pasa a estado DORMIDO.");
                hayClientes.await();
                siguiente = sacarSiguiente();
            }

            // Avisar al cliente elegido de que es su turno
            siguiente.atendido = true;
            atendidos++;
            if (siguiente.turno != null) {
                siguiente.turno.signal();
            }
            return siguiente;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Saca al siguiente cliente que debe atender el barbero: primero el que
     * le ha despertado ({@code clienteDirecto}) y, si no hay, el primero de
     * la cola. Solo se llama con el candado cogido.
     *
     * @return el siguiente cliente, o {@code null} si no hay nadie
     */
    private Cliente sacarSiguiente() {
        if (clienteDirecto != null) {
            Cliente c = clienteDirecto;
            clienteDirecto = null;
            return c;
        }
        return cola.pollFirst();
    }

    /**
     * Cierra la barbería. Lo llama el Main cuando ya no van a llegar más
     * clientes.
     * <p>
     * Con el candado cogido marca la sala como cerrada y avisa con
     * {@code hayClientes.signal()} por si el barbero está dormido. Al
     * despertar, {@link #siguienteCliente(Cliente)} ve que no queda nadie y
     * que está cerrada, y devuelve {@code null} para que el barbero termine.
     * Si todavía quedan clientes en la cola, el barbero los atiende antes de
     * terminar.
     */
    public void cerrar() {
        lock.lock();
        try {
            cerrada = true;
            hayClientes.signal();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Devuelve el número de sillas de espera ocupadas.
     *
     * @return sillas ocupadas
     */
    public int getOcupacion() {
        lock.lock();
        try {
            return cola.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Devuelve el número total de sillas de espera.
     *
     * @return capacidad de la sala (N)
     */
    public int getCapacidad() {
        return capacidad;
    }

    /**
     * Devuelve cuántos clientes han sido atendidos.
     *
     * @return clientes atendidos
     */
    public int getAtendidos() {
        lock.lock();
        try {
            return atendidos;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Devuelve cuántos clientes se han marchado porque la sala estaba llena.
     *
     * @return clientes marchados por sala llena
     */
    public int getMarchadosLleno() {
        lock.lock();
        try {
            return marchadosLleno;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Devuelve cuántos clientes impacientes se han marchado sin ser atendidos.
     *
     * @return clientes desertores
     */
    public int getDesertores() {
        lock.lock();
        try {
            return desertores;
        } finally {
            lock.unlock();
        }
    }
}
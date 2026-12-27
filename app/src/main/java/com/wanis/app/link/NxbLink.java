package com.wanis.app.link;

import com.wanis.app.brain.SelfState;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One NXB/1 session, over any pair of streams: a USB-C serial port, a socket, or
 * a pipe to the simulator. The transport is somebody else's problem, which is
 * why this class knows nothing about Android.
 *
 * It owns the two rules that make a body feel alive rather than laggy: every
 * request carries an id and waits for the answer with that id, and the link is
 * pinged on a heartbeat so a dead cable is noticed in seconds rather than when
 * the user asks for something and nothing happens.
 *
 * Safety: a body that stops answering is reported as lost, and the caller is
 * expected to stop asking it to move. The body stops its own motors on its
 * watchdog, so the cable being pulled cannot leave a motor running.
 */
public final class NxbLink implements SerialLink {

    public interface Listener {
        /** The body introduced itself; this is where its capabilities and limits arrive. */
        void onHello(Map<String, Object> hello);

        /** Periodic state, at least every 250 ms while the body is alive. */
        void onState(Map<String, Object> state);

        /** Anything else the body said that nobody is waiting for. */
        void onEvent(Map<String, Object> message);

        /** Nothing heard for three heartbeats. */
        void onLost(String reason);
    }

    private static final int EVENT_QUEUE = 64;

    private final InputStream input;
    private final OutputStream output;
    private final Listener listener;
    private final Nxb.Reader reader = new Nxb.Reader();
    private final Map<Integer, Object[]> pending = new HashMap<>();
    private final BlockingQueue<String> events = new ArrayBlockingQueue<>(EVENT_QUEUE);
    private final Object idLock = new Object();

    private volatile State state = State.ABSENT;
    private volatile long lastRxAt;
    private volatile boolean running;
    private volatile long heartbeatMs = 5000;
    private volatile Map<String, Object> hello;
    private int nextId = 1;
    private Thread readerThread;
    private Thread heartbeatThread;

    public NxbLink(InputStream input, OutputStream output, Listener listener) {
        this.input = input;
        this.output = output;
        this.listener = listener;
    }

    @Override
    public State state() {
        return state;
    }

    public Map<String, Object> hello() {
        return hello;
    }

    @Override
    public boolean open() {
        if (running) return true;
        if (input == null || output == null) {
            state = State.ABSENT;
            return false;
        }
        running = true;
        lastRxAt = System.currentTimeMillis();
        readerThread = new Thread(this::readLoop, "nxb-reader");
        readerThread.setDaemon(true);
        readerThread.start();
        heartbeatThread = new Thread(this::heartbeatLoop, "nxb-heartbeat");
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
        state = State.BUSY;          // until the body says hello
        // The body exists now, so what she says about herself has to know it. This
        // is the line that turns the answer from "no body yet" to "I have one":
        // the sentence is read from here, not written twice.
        SelfState.attach(this);
        return true;
    }

    @Override
    public boolean send(String command) {
        if (!running || command == null) return false;
        try {
            return write(Nxb.frame(Nxb.T_CONTROL, command.getBytes("UTF-8")));
        } catch (IOException broken) {
            return false;
        }
    }

    @Override
    public String receive(int timeoutMillis) {
        try {
            return events.poll(Math.max(0, timeoutMillis), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    @Override
    public void close() {
        running = false;
        SelfState.attach(null);      // the body is gone; she says so again
        try {
            output.flush();
        } catch (IOException ignored) {
            // the cable is already gone
        }
        synchronized (pending) {
            for (Object[] slot : pending.values()) {
                synchronized (slot) {
                    slot[0] = null;
                    slot.notifyAll();
                }
            }
            pending.clear();
        }
        state = State.ABSENT;
    }

    // -------------------------------------------------------------- requests

    /** One request, one answer with the same id, or null on timeout. */
    public Map<String, Object> request(Map<String, Object> message, int timeoutMillis) {
        if (!running) return null;
        int id;
        synchronized (idLock) {
            id = nextId++;
            if (nextId > 1_000_000) nextId = 1;
        }
        message.put("id", id);
        Object[] slot = new Object[]{null};
        synchronized (pending) {
            pending.put(id, slot);
        }
        try {
            if (!write(Nxb.control(message))) return null;
            long deadline = System.currentTimeMillis() + Math.max(1, timeoutMillis);
            synchronized (slot) {
                while (slot[0] == null) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) return null;
                    slot.wait(left);
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> reply = (Map<String, Object>) slot[0];
                return reply;
            }
        } catch (IOException gone) {
            state = State.FAILED;
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            synchronized (pending) {
                pending.remove(id);
            }
        }
    }

    public boolean ping() {
        return request(Nxb.with(Nxb.message("ping"),
                "ts", System.currentTimeMillis()), 2000) != null;
    }

    /** Wheels for a while, -1..1 each side. The body stops on its own after ms. */
    public Map<String, Object> moveWheels(double left, double right, int ms) {
        Map<String, Object> move = Nxb.message("move");
        move.put("part", "wheels");
        move.put("left", left);
        move.put("right", right);
        move.put("ms", ms);
        return request(move, 2000);
    }

    public Map<String, Object> stop() {
        return request(Nxb.message("stop"), 2000);
    }

    public Map<String, Object> speak(String text, String expression, int holdMs) {
        Map<String, Object> speak = Nxb.message("speak");
        speak.put("text", text);
        speak.put("expression", expression);
        speak.put("hold_ms", holdMs);
        return request(speak, 2000);
    }

    // ---------------------------------------------------------------- internals

    private void readLoop() {
        byte[] buffer = new byte[4096];
        while (running) {
            int read;
            try {
                read = input.read(buffer);
            } catch (IOException broken) {
                if (running) lost("الوصلة اتقطعت: " + broken.getMessage());
                return;
            }
            if (read < 0) {
                if (running) lost("البود قفل الوصلة");
                return;
            }
            if (read == 0) continue;
            lastRxAt = System.currentTimeMillis();
            byte[] chunk = new byte[read];
            System.arraycopy(buffer, 0, chunk, 0, read);
            List<Nxb.Frame> frames;
            try {
                frames = reader.feed(chunk);
            } catch (Nxb.ProtocolError broken) {
                // The wire cannot be resynchronised; only a reconnect fixes this.
                lost(broken.getMessage());
                return;
            }
            for (Nxb.Frame frame : frames) {
                if (frame.type != Nxb.T_CONTROL) continue;   // audio and debug are not ours yet
                Map<String, Object> message;
                try {
                    message = Nxb.parse(frame.payload);
                } catch (Nxb.ProtocolError broken) {
                    continue;                                 // one bad message is not a dead link
                }
                dispatch(message);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void dispatch(Map<String, Object> message) {
        Object id = message.get("id");
        if (id instanceof Number) {
            Object[] slot;
            synchronized (pending) {
                slot = pending.get(((Number) id).intValue());
            }
            if (slot != null) {
                synchronized (slot) {
                    slot[0] = message;
                    slot.notifyAll();
                }
                return;
            }
        }
        String type = String.valueOf(message.get("t"));
        if ("hello".equals(type)) {
            hello = message;
            state = State.READY;
            Object heartbeat = message.get("heartbeat_ms");
            if (heartbeat instanceof Number && ((Number) heartbeat).intValue() >= 500) {
                heartbeatMs = ((Number) heartbeat).intValue();
            }
            Map<String, Object> ack = Nxb.message("hello_ack");
            ack.put("v", Nxb.VERSION);
            ack.put("session", "nour-" + Long.toHexString(System.currentTimeMillis()));
            ack.put("name", "نور");
            ack.put("heartbeat_ms", heartbeatMs);
            try {
                write(Nxb.control(ack));
            } catch (IOException broken) {
                lost("مش قادرة أرد على البود");
                return;
            }
            if (listener != null) listener.onHello(message);
            return;
        }
        if ("state".equals(type)) {
            if (listener != null) listener.onState(message);
            return;
        }
        events.offer(Nxb.write(message));
        if (listener != null) listener.onEvent(message);
    }

    private void heartbeatLoop() {
        while (running) {
            try {
                Thread.sleep(Math.max(500, heartbeatMs));
            } catch (InterruptedException interrupted) {
                return;
            }
            if (!running) return;
            if (System.currentTimeMillis() - lastRxAt > 3 * heartbeatMs) {
                lost("البود ساكت من " + (3 * heartbeatMs / 1000) + " ثانية");
                return;
            }
            request(Nxb.with(Nxb.message("ping"), "ts", System.currentTimeMillis()), 1500);
        }
    }

    private void lost(String reason) {
        if (state != State.FAILED) {
            state = State.FAILED;
            if (listener != null) listener.onLost(reason);
        }
        running = false;
    }

    private boolean write(byte[] bytes) throws IOException {
        output.write(bytes);
        output.flush();
        return true;
    }

    /** For the check harness: the ids the caller has in flight. */
    public int inFlight() {
        synchronized (pending) {
            return pending.size();
        }
    }

    public LinkedList<String> drainEvents() {
        LinkedList<String> drained = new LinkedList<>();
        events.drainTo(drained);
        return drained;
    }
}

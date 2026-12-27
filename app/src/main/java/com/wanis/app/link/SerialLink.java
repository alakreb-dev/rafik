package com.wanis.app.link;

/**
 * The seam for the body, and nothing more than the seam.
 *
 * He described a future where the app sits on a tablet, connected over USB-C to
 * a board that moves. That is not being built now: no implementation, no
 * permission, no code that opens a port. What is here is the shape it will take,
 * so the face, the brain and the voice never learn how the body is attached.
 *
 * A USB-C serial transport, a Bluetooth one and the simulator this project
 * already has in Python would each implement this interface. The app talks to
 * {@code SerialLink}, and a link that is not connected answers nothing.
 */
public interface SerialLink {

    /** What a link can report about itself, in words he would see. */
    enum State { ABSENT, READY, BUSY, FAILED }

    State state();

    /** Opens the transport. False when there is nothing on the other end. */
    boolean open();

    /**
     * One command for the body. The command set is not designed yet; this is the
     * signature it will have, not the protocol.
     */
    boolean send(String command);

    /** Anything the body says back, or null. */
    String receive(int timeoutMillis);

    void close();
}

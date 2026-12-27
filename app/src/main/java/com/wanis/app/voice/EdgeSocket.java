package com.wanis.app.voice;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Base64;
import java.util.Random;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * The smallest WebSocket client that can carry a speech request.
 *
 * Android ships no WebSocket client, and adding a library would mean a Maven
 * dependency in a build that currently has none. The protocol needed here is
 * small: one HTTP upgrade, then text frames out and binary frames in. Frames are
 * always masked from the client, ping is answered with pong, and a close frame
 * ends the read.
 *
 * Transport only. It runs unchanged on a desktop JVM, which is how it is checked
 * against the real service before it ever reaches the phone.
 */
final class EdgeSocket implements Closeable {

    static final int OP_TEXT = 1;
    static final int OP_BINARY = 2;
    static final int OP_CLOSE = 8;
    static final int OP_PING = 9;
    static final int OP_PONG = 10;

    static final class Frame {
        final int opcode;
        final byte[] data;

        Frame(int opcode, byte[] data) {
            this.opcode = opcode;
            this.data = data;
        }

        String text() {
            return new String(data, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final Random random = new Random();

    private EdgeSocket(Socket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    /** Opens the TLS connection and completes the HTTP upgrade. */
    static EdgeSocket open(String host, String pathAndQuery, String origin, int timeoutMs)
            throws IOException {
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, 443), timeoutMs);
        raw.setSoTimeout(timeoutMs);
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket ssl = (SSLSocket) factory.createSocket(raw, host, 443, true);
        ssl.startHandshake();
        ssl.setSoTimeout(timeoutMs);

        EdgeSocket ws = new EdgeSocket(ssl);
        byte[] keyBytes = new byte[16];
        ws.random.nextBytes(keyBytes);
        String key = Base64.getEncoder().encodeToString(keyBytes);
        String request = "GET " + pathAndQuery + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "Pragma: no-cache\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Origin: " + origin + "\r\n"
                + "User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                + " (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0\r\n\r\n";
        ws.out.write(request.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        ws.out.flush();

        StringBuilder head = new StringBuilder();
        int b;
        while ((b = ws.in.read()) != -1) {
            head.append((char) b);
            int n = head.length();
            if (n >= 4 && head.charAt(n - 1) == '\n' && head.charAt(n - 2) == '\r'
                    && head.charAt(n - 3) == '\n' && head.charAt(n - 4) == '\r') {
                break;
            }
        }
        String headText = head.toString();
        int eol = headText.indexOf("\r\n");
        String statusLine = eol < 0 ? headText : headText.substring(0, eol);
        if (!statusLine.contains(" 101")) {
            ws.close();
            throw new IOException("handshake refused: " + statusLine);
        }
        return ws;
    }

    void sendText(String text) throws IOException {
        send(OP_TEXT, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void send(int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
        frame.write(0x80 | opcode);
        int n = payload.length;
        if (n < 126) {
            frame.write(0x80 | n);
        } else if (n < 65536) {
            frame.write(0x80 | 126);
            frame.write((n >>> 8) & 0xFF);
            frame.write(n & 0xFF);
        } else {
            frame.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) frame.write((int) (((long) n >>> (8 * i)) & 0xFF));
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        frame.write(mask, 0, 4);
        for (int i = 0; i < n; i++) frame.write(payload[i] ^ mask[i % 4]);
        synchronized (out) {
            out.write(frame.toByteArray());
            out.flush();
        }
    }

    /** Reads one whole message, joining continuation frames. Null when the peer closed. */
    Frame readMessage() throws IOException {
        ByteArrayOutputStream joined = null;
        int messageOpcode = -1;
        while (true) {
            int b1 = in.read();
            if (b1 == -1) return null;
            int b2 = in.read();
            if (b2 == -1) return null;
            boolean fin = (b1 & 0x80) != 0;
            int opcode = b1 & 0x0F;
            boolean masked = (b2 & 0x80) != 0;
            long len = b2 & 0x7F;
            if (len == 126) {
                len = ((long) readByte() << 8) | readByte();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
            }
            byte[] mask = null;
            if (masked) {
                mask = new byte[]{(byte) readByte(), (byte) readByte(), (byte) readByte(), (byte) readByte()};
            }
            if (len > 4 * 1024 * 1024) throw new IOException("frame too large: " + len);
            byte[] payload = new byte[(int) len];
            int read = 0;
            while (read < payload.length) {
                int r = in.read(payload, read, payload.length - read);
                if (r == -1) throw new EOFException("socket closed mid-frame");
                read += r;
            }
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
            }

            if (opcode == OP_PING) {
                send(OP_PONG, payload);
                continue;
            }
            if (opcode == OP_CLOSE) return null;
            if (opcode == OP_TEXT || opcode == OP_BINARY) {
                if (fin) return new Frame(opcode, payload);
                messageOpcode = opcode;
                joined = new ByteArrayOutputStream();
                joined.write(payload, 0, payload.length);
                continue;
            }
            if (opcode == 0 && joined != null) {          // continuation
                joined.write(payload, 0, payload.length);
                if (fin) return new Frame(messageOpcode, joined.toByteArray());
                continue;
            }
            // Unknown opcode: ignore rather than fail the utterance.
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b == -1) throw new EOFException("socket closed");
        return b & 0xFF;
    }

    @Override
    public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}

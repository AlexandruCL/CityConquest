package cityconquest.bots;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A minimal /play server for tests (RFC 6455 text frames only): answers hello with welcome and each position with a
 * hexProgress frame, and records every text frame it got and every handshake's headers. {@link #refuse} handshakes
 * are answered 503, as the gateway's admission does; {@link #dropAll()} closes every open socket, as a gateway that
 * goes away.
 */
final class TinyPlayServer implements AutoCloseable {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    final List<String> received = new CopyOnWriteArrayList<>();
    final List<String> handshakes = new CopyOnWriteArrayList<>();
    final java.util.concurrent.atomic.AtomicInteger refuse = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger refused = new java.util.concurrent.atomic.AtomicInteger();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final ServerSocket server;
    private final Thread acceptor;

    TinyPlayServer() throws IOException {
        server = new ServerSocket(0);
        acceptor = Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    Thread.ofVirtual().start(() -> serve(s));
                } catch (IOException closed) {
                    return;
                }
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    private void serve(Socket socket) {
        try (socket; InputStream raw = socket.getInputStream(); OutputStream out = socket.getOutputStream()) {
            DataInputStream in = new DataInputStream(raw);
            String key = null;
            StringBuilder headers = new StringBuilder();
            for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
                headers.append(line).append('\n');
                if (line.toLowerCase().startsWith("sec-websocket-key:")) key = line.substring(18).trim();
            }
            handshakes.add(headers.toString());
            if (refuse.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                refused.incrementAndGet();
                out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }
            open.add(socket);
            String accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            while (true) {
                int b0 = in.readUnsignedByte(), b1 = in.readUnsignedByte();
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) len = in.readUnsignedShort();
                else if (len == 127) len = in.readLong();
                byte[] mask = new byte[4];
                if ((b1 & 0x80) != 0) in.readFully(mask);
                byte[] payload = new byte[(int) len];
                in.readFully(payload);
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
                if (opcode == 8) {
                    frame(out, 0x88, new byte[0]);
                    return;
                }
                if (opcode != 1) continue;
                String text = new String(payload, StandardCharsets.UTF_8);
                received.add(text);
                String type = Frames.type(text);
                if ("hello".equals(type)) {
                    String id = text.replaceAll(".*\"playerId\":\"([^\"]+)\".*", "$1");
                    frame(out, 0x81, ("{\"type\":\"welcome\",\"playerId\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
                } else if ("position".equals(type)) {
                    frame(out, 0x81, ("{\"type\":\"hexProgress\",\"h3\":\"891e1928ecfffff\",\"owner\":null,\"contested\":true,"
                            + "\"progress\":{\"RED\":0,\"BLUE\":10,\"GREEN\":0},\"presence\":{\"RED\":0,\"BLUE\":1,\"GREEN\":0}}")
                            .getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ended) {
            // client went away
        }
    }

    private static synchronized void frame(OutputStream out, int head, byte[] payload) throws IOException {
        out.write(head);
        if (payload.length < 126) {
            out.write(payload.length);
        } else {
            out.write(126);
            out.write(payload.length >>> 8);
            out.write(payload.length & 0xFF);
        }
        out.write(payload);
        out.flush();
    }

    private static String readLine(DataInputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int c = in.read(); c != -1 && c != '\n'; c = in.read()) if (c != '\r') line.write(c);
        return line.toString(StandardCharsets.US_ASCII);
    }

    /** Closes every open socket without a close frame. */
    void dropAll() {
        for (Socket s : open) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
        open.clear();
    }

    @Override
    public void close() throws IOException {
        server.close();
        acceptor.interrupt();
    }
}

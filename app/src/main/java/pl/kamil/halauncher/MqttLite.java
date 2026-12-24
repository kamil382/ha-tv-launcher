package pl.kamil.halauncher;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Minimalny klient MQTT 3.1.1 (QoS 0, retain, LWT) – bez bibliotek. Wywołania sieciowe tylko z wątku tła. */
public class MqttLite {
    public interface Handler { void onMessage(String topic, String payload); }

    private final Socket socket = new Socket();
    private OutputStream out;
    private DataInputStream in;
    private int packetId = 1;
    /** Kiedy broker odezwał się ostatnio. */
    private volatile long heard = System.nanoTime();

    public void connect(String host, int port, String clientId, String user, String pass,
                        String willTopic, String willMsg) throws IOException {
        socket.connect(new InetSocketAddress(host, port), 10000);
        socket.setSoTimeout(15_000);
        out = socket.getOutputStream();
        in = new DataInputStream(socket.getInputStream());

        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, "MQTT");
        v.write(4); // MQTT 3.1.1
        int flags = 0x02 | 0x04 | 0x20; // clean session, will, will retain
        boolean hasUser = user != null && !user.isEmpty();
        boolean hasPass = hasUser && pass != null && !pass.isEmpty();
        if (hasUser) flags |= 0x80;
        if (hasPass) flags |= 0x40;
        v.write(flags);
        v.write(0); v.write(60); // keepalive 60 s
        str(v, clientId);
        str(v, willTopic);
        str(v, willMsg);
        if (hasUser) str(v, user);
        if (hasPass) str(v, pass);
        send(0x10, v.toByteArray());

        int h = in.readUnsignedByte();
        int len = readLen();
        byte[] b = new byte[len];
        in.readFully(b);
        if ((h >> 4) != 2 || len < 2) throw new IOException("brak CONNACK");
        if (b[1] != 0) throw new IOException(b[1] == 4 || b[1] == 5 ? "zły login/hasło MQTT" : "MQTT odmówił (" + b[1] + ")");
        heard = System.nanoTime();
        socket.setSoTimeout(45_000); // ping idzie co 30 s – dłuższa cisza to zerwane połączenie
    }

    public void publish(String topic, String payload, boolean retain) throws IOException {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, topic);
        byte[] p = payload.getBytes(StandardCharsets.UTF_8);
        v.write(p, 0, p.length);
        send(0x30 | (retain ? 1 : 0), v.toByteArray());
    }

    public void subscribe(String topic) throws IOException {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        int id = packetId++;
        v.write(id >> 8); v.write(id & 0xFF);
        str(v, topic);
        v.write(0);
        send(0x82, v.toByteArray());
    }

    public void ping() throws IOException { send(0xC0, new byte[0]); }

    /** Czy broker odezwał się od podanej chwili (System.nanoTime). */
    public boolean heardSince(long nano) { return heard - nano >= 0; }

    /** Blokuje do rozłączenia; wiadomości PUBLISH przekazuje do handlera. */
    public void loop(Handler handler) throws IOException {
        while (true) {
            int h = in.readUnsignedByte();
            int len = readLen();
            byte[] b = new byte[len];
            in.readFully(b);
            heard = System.nanoTime();
            if ((h >> 4) == 3) {
                int tl = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
                String topic = new String(b, 2, tl, StandardCharsets.UTF_8);
                int off = 2 + tl + (((h >> 1) & 3) > 0 ? 2 : 0);
                String payload = new String(b, off, Math.max(0, len - off), StandardCharsets.UTF_8);
                try { handler.onMessage(topic, payload); } catch (Exception ignored) { }
            }
        }
    }

    /** Celowe rozłączenie (broker nie wysyła wtedy „offline”, więc wysyłamy je sami). */
    public void close(String statusTopic) {
        try { if (out != null) { publish(statusTopic, "offline", true); send(0xE0, new byte[0]); } } catch (Exception ignored) { }
        abort();
    }

    /** Zerwanie po błędzie – bez pożegnania, dzięki czemu broker sam ogłosi „offline”. */
    public void abort() {
        try { socket.close(); } catch (Exception ignored) { }
    }

    private synchronized void send(int header, byte[] body) throws IOException {
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(header);
        int len = body.length;
        do {
            int d = len % 128;
            len /= 128;
            if (len > 0) d |= 0x80;
            p.write(d);
        } while (len > 0);
        p.write(body, 0, body.length);
        out.write(p.toByteArray());
        out.flush();
    }

    private int readLen() throws IOException {
        int mult = 1, val = 0, d;
        do {
            d = in.readUnsignedByte();
            val += (d & 127) * mult;
            mult *= 128;
        } while ((d & 128) != 0 && mult < 128 * 128 * 128 * 128);
        return val;
    }

    private static void str(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.write(b.length >> 8);
        o.write(b.length & 0xFF);
        o.write(b, 0, b.length);
    }
}

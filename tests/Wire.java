import java.net.*;
import java.nio.*;
import java.util.*;
import java.io.*;
import javax.crypto.*;
import javax.crypto.spec.*;

class Wire {
    static DatagramSocket udp;
    static SecretKeySpec key;
    static byte[] challenge;
    static void send(byte[] b) throws Exception {
        udp.send(new DatagramPacket(b, b.length));
    }
    static void sample(long n, int stroke, int state, float p) throws Exception {
        byte[] plain = ByteBuffer.allocate(26).putLong(n).putInt(stroke).put((byte)state)
            .putFloat(.25f).putFloat(.75f).putFloat(p).put((byte)0).array();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        c.updateAAD(challenge);
        send(ByteBuffer.allocate(54).put(c.getIV()).put(c.doFinal(plain)).array());
    }
    public static void main(String[] args) throws Exception {
        Process mac = new ProcessBuilder(System.getenv().getOrDefault("SLATE_TEST_RECEIVER",
            "build/Slate.app/Contents/MacOS/Slate"), "--test-server")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            BufferedReader lines = mac.inputReader();
            key = new SecretKeySpec(Base64.getUrlDecoder().decode(lines.readLine()), "AES");
            if (!"Waiting for tablet".equals(lines.readLine())) throw new AssertionError("listener");
            udp = new DatagramSocket();
            udp.connect(InetAddress.getByName("127.0.0.1"), 47322);
            udp.setSoTimeout(2000);
            byte[] hello = new byte[16];
            new java.security.SecureRandom().nextBytes(hello);
            send(hello);
            byte[] reply = new byte[60];
            udp.receive(new DatagramPacket(reply, reply.length));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, reply, 0, 12));
            byte[] plain = c.doFinal(reply, 12, 48);
            if (!Arrays.equals(hello, Arrays.copyOf(plain, 16))) throw new AssertionError("hello");
            challenge = Arrays.copyOfRange(plain, 16, 32);
            send(new byte[54]);
            sample(1, 0, 1, 0);
            sample(2, 1, 2, .25f);
            sample(3, 1, 2, .75f);
            sample(2, 1, 1, 0);
            sample(4, 1, 2, .75f);
            sample(5, 1, 2, Float.NaN);
            sample(6, 1, 1, 0);
            sample(7, 2, 2, .5f);
            byte[] ack = new byte[8];
            udp.receive(new DatagramPacket(ack, 8));
            if (ByteBuffer.wrap(ack).getLong() != 1) throw new AssertionError("ack");
            for (String expected : List.of("Connected","event 5 0.0","event 1 0.25","event 6 0.75",
                    "event 2 0.0","event 5 0.0","event 1 0.5","event 2 0.0","Waiting for tablet")) {
                long deadline = System.nanoTime() + 2000000000L;
                while (!lines.ready() && System.nanoTime() < deadline) Thread.sleep(5);
                String actual = lines.ready() ? lines.readLine() : "timeout";
                if (!expected.equals(actual)) throw new AssertionError(expected + " vs " + actual);
            }
            System.out.println("PASS: handshake, authenticated samples, ordering, hover, pressure, lift, watchdog");
        } finally { mac.destroyForcibly(); }
    }
}

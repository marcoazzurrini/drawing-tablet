import com.sun.management.ThreadMXBean;
import io.marco.slate.Point;
import io.marco.slate.SampleEncoder;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

// Local JVM diagnostic. Excludes queuing, socket IO, Android and desktop input.
class EncoderBench {
    static final SecretKeySpec key = new SecretKeySpec(new byte[16], "AES");
    static final byte[] session = new byte[16];
    static final SampleEncoder encoder = new SampleEncoder(key, session);
    static final Point point = new Point(2, .25f, .75f, .5f, false, 0L);
    static final ThreadMXBean memory = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    // Equivalent to the per-sample buffer and Cipher construction in 0.3.
    static byte[] baseline(long number) throws Exception {
        ByteBuffer plain = ByteBuffer.allocate(26).putLong(number).putInt(1).put((byte) point.getState())
            .putFloat(point.getX()).putFloat(point.getY()).putFloat(point.getPressure())
            .put((byte) (point.getSide() ? 1 : 0));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(session);
        byte[] encrypted = cipher.doFinal(plain.array());
        byte[] packet = Arrays.copyOf(cipher.getIV(), 54);
        System.arraycopy(encrypted, 0, packet, 12, 42);
        return packet;
    }

    static void run(boolean reuse, int count) throws Exception {
        int sink = 0;
        long allocated = memory.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        for (int i = 1; i <= count; i++) {
            if (reuse) {
                encoder.encode(point);
                sink += encoder.getPacket()[53];
            } else {
                sink += baseline(i)[53];
            }
        }
        long ns = System.nanoTime() - start;
        long bytes = memory.getCurrentThreadAllocatedBytes() - allocated;
        System.out.printf("%s  %d bytes/sample, %d ns/sample, checksum %d%n",
            reuse ? "Slate" : "Baseline", bytes / count, ns / count, sink);
    }

    public static void main(String[] args) throws Exception {
        for (int round = 0; round < 4; round++) {
            run(false, 50000);
            run(true, 50000);
        }
    }
}

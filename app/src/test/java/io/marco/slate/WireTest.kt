package io.marco.slate

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

class WireTest {
    private val key = pairingKey("AAAAAAAAAAAAAAAAAAAAAA")
    private val session = ByteArray(16) { it.toByte() }

    private fun seal(bytes: ByteArray, aad: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        if (aad != null) cipher.updateAAD(aad)
        return cipher.iv + cipher.doFinal(bytes)
    }

    @Test fun handshakeRequiresExactAuthenticatedEcho() {
        val request = hello()
        assertEquals(3, request.first().toInt())
        val response = seal(request + session)
        assertArrayEquals(session, challenge(key, request, response, REPLY_BYTES))
        assertNull(challenge(key, request, response, REPLY_BYTES - 1))
        assertNull(challenge(key, hello(), response, REPLY_BYTES))
        response.fill(0)
        assertNull(challenge(key, request, response, REPLY_BYTES))
    }

    @Test fun onlyFreshAcknowledgementsFromThisSessionCount() {
        val reader = Acknowledgements(key, session)
        val number = ByteBuffer.allocate(8).putLong(2).array()
        val packet = seal(number, session)
        assertFalse(reader.accept(number, 8, 2))
        assertFalse(reader.accept(seal(number, ByteArray(16)), ACK_BYTES, 2))
        assertFalse(reader.accept(packet, ACK_BYTES + 1, 2))
        assertFalse(reader.accept(packet, ACK_BYTES, 1))
        assertTrue(reader.accept(packet, ACK_BYTES, 2))
        assertFalse(reader.accept(packet, ACK_BYTES, 3))
    }

    @Test fun reusedBufferPreservesStrokeBoundariesAndCoordinates() {
        val sender = SampleEncoder(key, session)
        val packet = sender.packet
        val samples = listOf(1, 2, 2, 1, 2, 0)
        val strokes = listOf(0, 1, 1, 1, 2, 2)
        samples.forEachIndexed { index, state ->
            sender.encode(Point(state, .25f, .75f, .5f, true))
            assertSame(packet, sender.packet)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, packet, 0, 12))
            cipher.updateAAD(session)
            val plain = ByteBuffer.wrap(cipher.doFinal(packet, 12, 42))
            assertEquals(index + 1L, plain.long)
            assertEquals(strokes[index], plain.int)
            assertEquals(state, plain.get().toInt())
            assertEquals(.25f, plain.float, 0f)
            assertEquals(.75f, plain.float, 0f)
            assertEquals(.5f, plain.float, 0f)
            assertEquals(1, plain.get().toInt())
            assertFalse(plain.hasRemaining())
        }
    }

    // tests/check.sh opts in on a Mac. The receiver only prints events on loopback.
    @Test(timeout = 12000) fun swiftInteroperability() {
        val executable = System.getenv("SLATE_TEST_RECEIVER")
        assumeTrue(executable != null)
        val mac = ProcessBuilder(executable, "--test-server")
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val lines = mac.inputStream.bufferedReader()
            val testKey = pairingKey(lines.readLine())
            assertEquals("Waiting for tablet", lines.readLine())
            DatagramSocket().use { socket ->
                socket.connect(InetAddress.getByName("127.0.0.1"), 47322)
                socket.soTimeout = 2000
                fun send(data: ByteArray) = socket.send(DatagramPacket(data, data.size))
                fun receive(size: Int): ByteArray {
                    val packet = DatagramPacket(ByteArray(size + 1), size + 1)
                    socket.receive(packet)
                    assertEquals(size, packet.length)
                    return packet.data
                }
                val request = hello()
                send(request)
                val challenge = checkNotNull(challenge(testKey, request, receive(REPLY_BYTES), REPLY_BYTES))
                val sender = SampleEncoder(testKey, challenge)
                val acks = Acknowledgements(testKey, challenge)
                fun sample(point: Point) {
                    sender.encode(point)
                    send(sender.packet)
                }
                sample(Point())
                assertTrue(acks.accept(receive(ACK_BYTES), ACK_BYTES, sender.sequence))
                assertEquals("Connected", lines.readLine())
                sample(Point(2, pressure = .25f))
                val first = sender.packet.clone()
                sample(Point(2, pressure = .75f))
                send(first)
                sample(Point(2, pressure = Float.NaN))
                sample(Point(2, pressure = .75f))
                // Simulate a lost lift by encoding the transition without sending it.
                sender.encode(Point())
                sample(Point(2, pressure = .5f))
                for (line in listOf("event 1 0.25", "event 6 0.75", "event 2 0.0",
                        "event 1 0.5", "event 2 0.0", "Waiting for tablet")) {
                    assertEquals(line, lines.readLine())
                }
            }
        } finally {
            mac.destroyForcibly().waitFor()
        }
    }
}

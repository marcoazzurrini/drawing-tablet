package io.marco.slate

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class WifiLink(
    context: Context, private val host: String, code: String, private val status: (LinkState) -> Unit
) : Link {
    private val key = pairingKey(code)
    private val lock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Slate")
    private val pending = ArrayBlockingQueue<Point>(128)
    @Volatile private var closed = false
    @Volatile private var connected = false
    @Volatile private var lastAck = 0L

    init {
        thread(name = "Slate pen writer") {
            try {
                // Low latency mode is optional on devices that refuse Wi-Fi locks.
                try { lock.acquire() } catch (_: SecurityException) { }
                DatagramSocket().use { udp ->
                    udp.connect(InetAddress.getByName(host), 47321)
                    val session = handshake(udp) ?: return@use
                    if (!closed) stream(udp, session)
                }
            } catch (_: Exception) {
                fail(if (connected) LinkState.LOST else LinkState.WIFI_ERROR)
            } finally {
                close()
                if (lock.isHeld) lock.release()
            }
        }
    }

    private fun handshake(udp: DatagramSocket): ByteArray? {
        val nonce = hello()
        val request = DatagramPacket(nonce, nonce.size)
        val reply = DatagramPacket(ByteArray(REPLY_BYTES + 1), REPLY_BYTES + 1)
        udp.soTimeout = 700
        repeat(10) {
            if (closed) return null
            udp.send(request)
            try {
                reply.length = reply.data.size
                udp.receive(reply)
                challenge(key, nonce, reply.data, reply.length)?.let { return it }
            } catch (_: SocketTimeoutException) {
                if (it == 0) status(LinkState.WAITING)
            }
        }
        throw SocketTimeoutException()
    }

    private fun stream(udp: DatagramSocket, session: ByteArray) {
        status(LinkState.CONFIRMING)
        val encoder = SampleEncoder(key, session)
        val packet = DatagramPacket(encoder.packet, encoder.packet.size)
        lastAck = SystemClock.elapsedRealtime()
        udp.soTimeout = 500
        val acks = Acknowledgements(key, session)
        thread(name = "Slate acknowledgements") {
            val reply = DatagramPacket(ByteArray(ACK_BYTES + 1), ACK_BYTES + 1)
            while (!closed && !udp.isClosed) {
                try {
                    reply.length = reply.data.size
                    udp.receive(reply)
                    if (acks.accept(reply.data, reply.length, encoder.sequence)) {
                        lastAck = SystemClock.elapsedRealtime()
                        confirm()
                    }
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: IOException) { break }
            }
        }
        fun transmit(point: Point) {
            encoder.encode(point)
            udp.send(packet)
        }
        try {
            transmit(encoder.last)
            while (!closed) {
                val point = pending.poll(45, TimeUnit.MILLISECONDS)
                if (closed) break
                if (SystemClock.elapsedRealtime() - lastAck > 1500) throw SocketTimeoutException()
                if (point == null) {
                    transmit(encoder.last)
                    continue
                }
                if (System.nanoTime() - point.capturedNs > 100_000_000L) {
                    fail(LinkState.OVERFLOW)
                    break
                }
                val transition = point.state != encoder.last.state
                transmit(point)
                if (transition) transmit(point)
            }
        } finally {
            // Close, overflow and timeouts all attempt a lift before socket teardown.
            try { transmit(Point()) } catch (_: IOException) { }
        }
    }

    @Synchronized private fun confirm() {
        if (!closed && !connected) {
            connected = true
            status(LinkState.WIFI)
        }
    }

    @Synchronized private fun fail(state: LinkState) {
        if (closed) return
        close()
        status(state)
    }

    override fun send(point: Point) {
        if (connected && !closed && !pending.offer(point)) fail(LinkState.OVERFLOW)
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        pending.clear()
        pending.offer(Point()) // Wake the writer immediately, even when idle.
    }
}

package io.marco.slate

import android.bluetooth.*
import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.net.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class Point(val state: Int = 0, val x: Float = 0f, val y: Float = 0f,
                 val pressure: Float = 0f, val side: Boolean = false)

interface Link {
    fun send(point: Point)
    fun close()
}

class WifiLink(context: Context, host: String, code: String, val status: (String) -> Unit, val paired: () -> Unit) : Link {
    private val worker = ScheduledThreadPoolExecutor(1)
    private val key = SecretKeySpec(Base64.getUrlDecoder().decode(code).also { require(it.size == 16) }, "AES")
    private val random = SecureRandom()
    private val lock = context.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Slate")
    private var socket: DatagramSocket? = null
    @Volatile private var challenge: ByteArray? = null
    private var last = Point()
    @Volatile private var seq = 0L
    private var stroke = 0
    private var ack = 0L
    @Volatile private var lastAck = 0L
    private var sent = 0L
    @Volatile private var closed = false

    private val pending = java.util.concurrent.LinkedBlockingQueue<Pair<Point, Long>>(128)

    init {
        lock.acquire()
        worker.execute {
            try {
                val address = InetAddress.getByName(host)
                DatagramSocket().use { udp ->
                    socket = udp
                    udp.connect(address, 47321)
                    udp.soTimeout = 700
                    val hello = ByteArray(16).also(random::nextBytes)
                    var attempts = 0
                    while (!closed) {
                        if (++attempts > 10) error("No response")
                        try {
                            udp.send(DatagramPacket(hello, hello.size))
                            val response = DatagramPacket(ByteArray(80), 80)
                            udp.receive(response)
                            val bytes = response.data
                            if (response.length != 60) continue
                            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
                            val reply = cipher.doFinal(bytes, 12, 48)
                            require(reply.copyOfRange(0, 16).contentEquals(hello))
                            challenge = reply.copyOfRange(16, 32)
                            break
                        } catch (_: SocketTimeoutException) { status("Waiting for Mac · enable Slate") }
                    }
                    if (closed) return@execute
                    status("Confirming connection…")
                    lastAck = SystemClock.elapsedRealtime()
                    udp.soTimeout = 500
                    // Blocking receives never delay the pen writer.
                    kotlin.concurrent.thread(name = "Slate acknowledgements") {
                        val packet = DatagramPacket(ByteArray(9), 9)
                        while (!closed && !udp.isClosed) {
                            try {
                                packet.length = 9
                                udp.receive(packet)
                                if (packet.length == 8) {
                                    val n = ByteBuffer.wrap(packet.data).long
                                    if (n > ack && n <= seq) {
                                        if (ack == 0L && !closed) {
                                            paired()
                                            status("Wi-Fi connected")
                                        }
                                        ack = n
                                        lastAck = SystemClock.elapsedRealtime()
                                    }
                                }
                            } catch (_: SocketTimeoutException) {
                                continue
                            } catch (_: java.io.IOException) { break }
                        }
                    }
                    while (!closed) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastAck > 1500) error("Connection lost")
                        val entry = pending.poll((45 - (now - sent)).coerceAtLeast(0), TimeUnit.MILLISECONDS)
                        if (entry == null) {
                            transmit(last)
                            continue
                        }
                        if (SystemClock.elapsedRealtime() - entry.second > 100) error("Stale input")
                        val p = entry.first
                        if (p.state == 2 && last.state != 2) stroke++
                        transmit(p)
                        if (p.state != last.state) transmit(p)
                        last = p
                    }
                    transmit(Point())
                }
            } catch (e: Exception) {
                if (!closed) status("Check Wi-Fi and enable Slate on the Mac. Retry or pair again.")
            } finally {
                closed = true
                lock.release()
                worker.shutdown()
            }
        }
    }


    private fun transmit(p: Point) {
        val plain = ByteBuffer.allocate(26).putLong(++seq).putInt(stroke).put(p.state.toByte())
            .putFloat(p.x).putFloat(p.y).putFloat(p.pressure).put(if (p.side) 1 else 0)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(challenge!!)
        val data = cipher.iv + cipher.doFinal(plain.array())
        socket!!.send(DatagramPacket(data, data.size))
        sent = SystemClock.elapsedRealtime()
    }

    override fun send(point: Point) {
        if (!closed && challenge != null && !pending.offer(point to SystemClock.elapsedRealtime())) {
            status("Input overflow · reconnect")
            close()
        }
    }

    override fun close() {
        closed = true
        worker.shutdown()

    }
}

@Suppress("MissingPermission")
class BluetoothLink(private val context: Context, private val device: BluetoothDevice,
                    private val status: (String) -> Unit) : Link, BluetoothProfile.ServiceListener {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var hid: BluetoothHidDevice? = null
    private var ready = false
    private var closed = false
    // Digitizer Pen, stylus collection, tip/barrel/in-range, X/Y and tip pressure.
    private val descriptor = """
        05 0D 09 02 A1 01 85 01 09 20 A1 00
        09 42 09 44 09 32 15 00 25 01 75 01 95 03 81 02
        75 05 95 01 81 03
        05 01 09 30 09 31 16 00 00 26 FF 7F 75 10 95 02 81 02
        05 0D 09 30 26 FF 0F 95 01 81 02 C0 C0
    """.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    init {
        check(adapter.getProfileProxy(context, this, BluetoothProfile.HID_DEVICE))
    }

    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
        if (closed) { adapter.closeProfileProxy(profile, proxy); return }
        val service = proxy as BluetoothHidDevice
        hid = service
        val sdp = BluetoothHidDeviceAppSdpSettings("Slate", "S Pen tablet", "Slate",
            BluetoothHidDevice.SUBCLASS2_DIGITIZER_TABLET, descriptor)
        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                if (closed) return
                if (!registered || !service.connect(device)) status("Bluetooth unavailable · retry pairing")
            }
            override fun onConnectionStateChanged(remote: BluetoothDevice, state: Int) {
                if (closed) return
                if (remote != device) { if (state == BluetoothProfile.STATE_CONNECTED) service.disconnect(remote); return }
                ready = state == BluetoothProfile.STATE_CONNECTED
                status(if (ready) "Bluetooth connected" else "Bluetooth · " + (if (state == 1) "connecting" else "disconnected"))
            }
        }
        if (!service.registerApp(sdp, null, null, context.mainExecutor, callback)) status("HID registration failed")
    }

    override fun onServiceDisconnected(profile: Int) { ready = false; status("Bluetooth unavailable") }

    override fun send(point: Point) {
        if (!ready) return
        val flags = (if (point.state == 2) 1 else 0) or (if (point.side) 2 else 0) or
            (if (point.state > 0) 4 else 0)
        val report = ByteBuffer.allocate(7).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(flags.toByte()).putShort((point.x * 32767).toInt().toShort())
            .putShort((point.y * 32767).toInt().toShort()).putShort((point.pressure * 4095).toInt().toShort())
        if (hid?.sendReport(device, 1, report.array()) != true) status("Report failed · reconnect")
    }

    override fun close() {
        closed = true
        send(Point())
        hid?.let { it.disconnect(device); it.unregisterApp(); adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        ready = false
    }
}

package io.marco.slate

import android.bluetooth.*
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Suppress("MissingPermission")
internal class BluetoothLink(private val context: Context, private val device: BluetoothDevice,
                    private val status: (LinkState) -> Unit) : Link, BluetoothProfile.ServiceListener {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var hid: BluetoothHidDevice? = null
    private val report = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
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
                if (!registered || !runCatching { service.connect(device) }.getOrDefault(false)) fail()
            }
            override fun onConnectionStateChanged(remote: BluetoothDevice, state: Int) {
                if (closed) return
                if (remote != device) {
                    if (state == BluetoothProfile.STATE_CONNECTED) runCatching { service.disconnect(remote) }
                    return
                }
                ready = state == BluetoothProfile.STATE_CONNECTED
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> status(LinkState.BLUETOOTH)
                    BluetoothProfile.STATE_DISCONNECTED -> fail()
                    else -> status(LinkState.CONNECTING)
                }
            }
        }
        if (!runCatching { service.registerApp(sdp, null, null, context.mainExecutor, callback) }
                .getOrDefault(false)) fail()
    }

    override fun onServiceDisconnected(profile: Int) { if (!closed) fail() }

    private fun fail() {
        close()
        status(LinkState.BLUETOOTH_ERROR)
    }

    override fun send(point: Point) {
        if (ready && !write(point)) fail()
    }

    private fun write(point: Point): Boolean {
        val flags = (if (point.state == 2) 1 else 0) or (if (point.side) 2 else 0) or
            (if (point.state > 0) 4 else 0)
        report.clear()
        report.put(flags.toByte()).putShort((point.x * 32767).toInt().toShort())
            .putShort((point.y * 32767).toInt().toShort()).putShort((point.pressure * 4095).toInt().toShort())
        return runCatching { hid?.sendReport(device, 1, report.array()) == true }.getOrDefault(false)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (ready) write(Point())
        ready = false
        hid?.let {
            runCatching { it.disconnect(device) }
            runCatching { it.unregisterApp() }
            runCatching { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        }
        hid = null
    }
}

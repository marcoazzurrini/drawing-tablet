package io.marco.slate

internal data class Point(
    val state: Int = 0, val x: Float = 0f, val y: Float = 0f,
    val pressure: Float = 0f, val side: Boolean = false,
    val capturedNs: Long = System.nanoTime()
)

internal enum class LinkState(val label: String, val connected: Boolean = false, val terminal: Boolean = false) {
    CONNECTING("Connecting…"),
    WAITING("Waiting for Mac · enable Slate 0.4 or later"),
    CONFIRMING("Confirming connection…"),
    WIFI("Wi-Fi connected", connected = true),
    BLUETOOTH("Bluetooth connected", connected = true),
    WIFI_ERROR("Check Wi-Fi and enable Slate 0.4 or later on the Mac. Retry or pair again.", terminal = true),
    LOST("Connection lost · reconnect to your Mac", terminal = true),
    OVERFLOW("Input fell behind · reconnect", terminal = true),
    BLUETOOTH_ERROR("Bluetooth unavailable · reconnect or try Wi-Fi", terminal = true)
}

internal interface Link {
    fun send(point: Point)
    fun close()
}

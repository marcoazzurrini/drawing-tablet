package io.marco.slate

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import java.security.MessageDigest

// Bonjour is only an address hint. The Wi-Fi handshake verifies the Mac.
// Start and stop on the main thread, ignoring late callbacks from older scans.
internal class MacDiscovery(context: Context) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val main = context.mainExecutor
    private var current: NsdManager.DiscoveryListener? = null

    fun stop() {
        val listener = current ?: return
        current = null
        runCatching { manager.stopServiceDiscovery(listener) }
    }

    fun start(code: String, found: (String) -> Unit) {
        if (current != null) return
        val digest = MessageDigest.getInstance("SHA-256").digest(pairingKey(code).encoded)
        val name = "Slate-" + digest.take(6).joinToString("") { "%02x".format(it) }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {
                main.execute { if (current === this) current = null }
            }
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceName == name) main.execute {
                    if (current === this) resolve(service, this, found)
                }
            }
        }
        current = listener
        runCatching { manager.discoverServices("_slatepen._udp", NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { current = null }
    }

    @Suppress("DEPRECATION") // The one-shot resolver is available back to API 29.
    private fun resolve(service: NsdServiceInfo, scan: NsdManager.DiscoveryListener, found: (String) -> Unit) {
        runCatching {
            manager.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) {}
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val address = if (Build.VERSION.SDK_INT >= 34) {
                        info.hostAddresses.firstOrNull { it is Inet4Address } ?: info.hostAddresses.firstOrNull()
                    } else info.host
                    val ip = address?.hostAddress ?: return
                    main.execute { if (current === scan) found(ip) }
                }
            })
        }
    }
}

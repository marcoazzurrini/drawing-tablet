package io.marco.slate

import android.app.*
import android.content.Intent
import com.google.zxing.integration.android.IntentIntegrator
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.os.*
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private var link: Link? = null
    private var generation = 0
    private val store by lazy { PairingStore(applicationContext) }
    private var pairing: Pairing? = null
    private val discovery by lazy { MacDiscovery(applicationContext) }
    private var discoveryRequest: (() -> Unit)? = null
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.12f)
        if (size >= 22) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun action(title: String, primary: Boolean, click: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        letterSpacing = 0f
        textSize = 16f
        minHeight = dp(54)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setTextColor(if (primary) ink else Color.WHITE)
        stateListAnimator = null
        background = RippleDrawable(ColorStateList.valueOf(0x33000000), GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (primary) mint else Color.rgb(38, 44, 51))
        }, null)
        setOnClickListener { click() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        store.load { result ->
            if (isDestroyed || isFinishing || generation != 0) return@load
            pairing = result.getOrNull()
            if (result.isFailure) message("Could not read the saved pairing. Scan a new code.")
            setup()
        }
    }

    private fun fullscreen(enabled: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) bars.hide(WindowInsetsCompat.Type.systemBars())
        else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && link != null) fullscreen(true)
        if (hasFocus && resumed && link == null) discoveryRequest?.invoke()
    }

    private fun setup() {
        discovery.stop()
        discoveryRequest = null
        generation++
        link?.close()
        link = null
        fullscreen(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val saved = pairing?.code
        val address = pairing?.host
        val paired = saved != null && address != null
        val wide = resources.configuration.screenWidthDp >= 880
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        fun row(view: View, gap: Int) {
            column.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(gap) })
        }
        row(label("Slate", 22f, mint).apply {
            val icon = getDrawable(R.drawable.slate)
            icon?.setBounds(0, 0, dp(32), dp(32))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(6)
            gravity = Gravity.CENTER_VERTICAL
        }, 0)
        row(label(if (paired) "Ready to draw" else "Pair your Mac", 36f), 28)
        val hint = label(if (paired) "Choose Slate → Enable input on your Mac, then connect here."
            else "On your Mac, choose Slate → Pair tablet in the menu bar. Scan the code with this tablet over the same Wi-Fi.", 17f, muted)
        row(hint, 10)
        if (saved != null && address != null) {
            val connect = action("Connect to my Mac", true) { wifi(address, saved) }
            row(connect, 28)
            discoveryRequest = {
                discovery.start(saved) { ip ->
                    hint.setText(R.string.available)
                    connect.setOnClickListener { wifi(ip, saved) }
                }
            }
            if (hasWindowFocus() && !isFinishing && resumed) discoveryRequest?.invoke()
        }
        row(action(if (paired) "Pair again" else "Scan Mac QR code", !paired) {
            IntentIntegrator(this)
                .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("Point the camera at the code in Slate on your Mac")
                .setBeepEnabled(false).setOrientationLocked(false).initiateScan()
        }, if (paired) 12 else 28)
        row(action("Use Bluetooth", false) { bluetooth() }, 12)
        row(label("Bluetooth is experimental. Pair your Mac in Android settings first.", 14f, muted), 12)

        val content = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(20), dp(12), dp(20))
            if (wide) {
                addView(TabletIllustration(context), LinearLayout.LayoutParams(0, dp(360), 1.2f))
                addView(column, LinearLayout.LayoutParams(0, -2, 1f))
            } else {
                if (resources.configuration.screenHeightDp > 720)
                    addView(TabletIllustration(context), -1, dp(196))
                addView(column, -1, -2)
            }
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(ink)
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(scroll, FrameLayout.LayoutParams(minOf(dp(if (wide) 1060 else 510),
                resources.displayMetrics.widthPixels), -1, Gravity.CENTER))
        })
    }

    private fun wifi(host: String, code: String) {
        start(Pairing(host, code)) { update -> WifiLink(this, host, code, update) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result == null) { super.onActivityResult(requestCode, resultCode, data); return }
        val text = result.contents ?: return
        val fields = text.split(':')
        if (fields.size != 4 || fields[0] != "slate" || fields[1] != "2" ||
            !android.net.InetAddresses.isNumericAddress(fields[2]) ||
            !fields[3].matches(Regex("[A-Za-z0-9_-]{22}"))) {
            message("Scan the QR code from Slate → Pair tablet on your Mac")
            return
        }
        wifi(fields[2], fields[3])
    }

    override fun onDestroy() {
        generation++
        link?.close()
        discovery.stop()
        super.onDestroy()
    }

    private fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun bluetooth() {
        if (Build.VERSION.SDK_INT >= 31) {
            val permission = android.Manifest.permission.BLUETOOTH_CONNECT
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(permission), 1)
                return
            }
        }
        val devices = try {
            getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) { message("Allow nearby devices for Bluetooth"); return }
        if (devices.isEmpty()) { message("Enable Bluetooth and pair your Mac first"); return }
        AlertDialog.Builder(this).setTitle("Choose your Mac")
            .setItems(devices.map { it.name ?: it.address }.toTypedArray()) { _, i ->
                start { update -> BluetoothLink(this, devices[i], update) }
            }.show()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 1 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) bluetooth()
    }

    private fun start(candidate: Pairing? = null, connect: ((LinkState) -> Unit) -> Link) {
        discoveryRequest = null
        discovery.stop()
        link?.close()
        val id = ++generation
        val pad = Pad(this) { if (id == generation) link?.send(it) }
        try {
            link = connect { state -> runOnUiThread {
                if (id != generation) return@runOnUiThread
                if (state == LinkState.WIFI && candidate != null && candidate != pairing) {
                    pairing = candidate
                    store.save(candidate) { saved ->
                        if (!saved && !isDestroyed) message("Connected for now. Could not save the pairing.")
                    }
                }
                pad.connection = state
                if (state.terminal) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            } }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setContentView(pad)
            fullscreen(true)
        } catch (_: Exception) {
            setup()
            message(if (candidate == null) LinkState.BLUETOOTH_ERROR.label else LinkState.WIFI_ERROR.label)
        }
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        if (hasWindowFocus() && link == null) discoveryRequest?.invoke()
    }

    override fun onPause() {
        resumed = false
        if (link != null) setup()
        discovery.stop()
        super.onPause()
    }

    @Deprecated("Back disconnects the active tablet")
    override fun onBackPressed() {
        if (link != null) setup() else super.onBackPressed()
    }

}

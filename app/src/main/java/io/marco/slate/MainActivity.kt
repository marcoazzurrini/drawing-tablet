package io.marco.slate

import android.app.*
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.google.zxing.integration.android.IntentIntegrator
import java.security.MessageDigest
import java.util.Base64
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.*
import android.os.*
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private var link: Link? = null
    private var generation = 0
    private val prefs by lazy { getSharedPreferences("pair", MODE_PRIVATE) }
    private val mint = Color.rgb(99, 229, 193)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        setPadding(0, dp(6), 0, dp(6))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            view.onApplyWindowInsets(insets)
        }
        setup()
    }

    private fun setup() {
        generation++
        link?.close()
        link = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        column.addView(label("Slate", 36f).apply { setTextColor(mint) })
        val saved = prefs.getString("pairedKey", null)
        val address = prefs.getString("pairedHost", null)
        val paired = saved != null && address != null
        column.addView(label(if (paired) "Your Mac is paired" else "Pair your Mac", 23f))
        val hint = label(if (paired) "On your Mac, choose Slate → Enable input."
            else "On the same Wi-Fi, open Slate in the Mac menu bar and choose Pair tablet. Scan the code here.", 16f)
        column.addView(hint)
        if (saved != null && address != null) {
            val connect = Button(this).apply {
                text = "Connect to my Mac"
                setTextColor(Color.BLACK)
                setBackgroundColor(mint)
                setOnClickListener { wifi(address, saved) }
            }
            column.addView(connect)
            discover(saved) { ip ->
                hint.text = "Mac found on this network"
                connect.setOnClickListener { wifi(ip, saved) }
            }
        }
        column.addView(Button(this).apply {
            text = if (paired) "Pair again" else "Scan Mac QR code"
            if (!paired) {
                setTextColor(Color.BLACK)
                setBackgroundColor(mint)
            }
            setOnClickListener {
                IntentIntegrator(this@MainActivity)
                    .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                    .setPrompt("Point the camera at the code in Slate on your Mac")
                    .setBeepEnabled(false).setOrientationLocked(false).initiateScan()
            }
        })
        column.addView(Button(this).apply {
            text = "Bluetooth tablet · experimental"
            setOnClickListener { bluetooth() }
        })
        column.addView(label("For Bluetooth, pair the Mac in Android settings first. Use Back to disconnect.", 14f))
        val scroll = ScrollView(this).apply { addView(column) }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(14, 23, 26))
            addView(scroll, FrameLayout.LayoutParams(minOf(dp(500), resources.displayMetrics.widthPixels),
                -2, Gravity.CENTER))
        })
    }

    private var discovery: NsdManager.DiscoveryListener? = null

    private fun stopDiscovery() {
        val listener = discovery ?: return
        discovery = null
        runCatching { getSystemService(NsdManager::class.java).stopServiceDiscovery(listener) }
    }

    private fun discover(code: String, found: (String) -> Unit) {
        stopDiscovery()
        val manager = getSystemService(NsdManager::class.java)
        val digest = MessageDigest.getInstance("SHA-256").digest(Base64.getUrlDecoder().decode(code))
        val name = "Slate-" + digest.take(6).joinToString("") { "%02x".format(it) }
        val id = generation
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceName != name) return
                runCatching {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, error: Int) {}
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val ip = info.host?.hostAddress ?: return
                            runOnUiThread { if (id == generation && discovery != null) found(ip) }
                        }
                    })
                }
            }
        }
        discovery = listener
        runCatching { manager.discoverServices("_slatepen._udp", NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun wifi(host: String, code: String) {
        start { update -> WifiLink(this, host, code, update) {
            prefs.edit().clear().putString("pairedHost", host).putString("pairedKey", code).apply()
        } }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result == null) { super.onActivityResult(requestCode, resultCode, data); return }
        val text = result.contents ?: return
        val fields = text.split(':')
        if (fields.size != 4 || fields[0] != "slate" || fields[1] != "2" ||
            !android.util.Patterns.IP_ADDRESS.matcher(fields[2]).matches() ||
            !fields[3].matches(Regex("[A-Za-z0-9_-]{22}"))) {
            message("Scan the QR code from Slate → Pair tablet on your Mac")
            return
        }
        wifi(fields[2], fields[3])
    }

    override fun onDestroy() {
        stopDiscovery()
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
        val devices = getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty()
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

    private fun start(connect: ((String) -> Unit) -> Link) {
        stopDiscovery()
        val id = ++generation
        val pad = Pad()
        try {
            link = connect { text -> runOnUiThread {
                if (generation == id) { pad.status = text; pad.invalidate() }
            } }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setContentView(pad)
        } catch (_: Exception) { message("Check Wi-Fi and choose Pair tablet again") }
    }

    override fun onPause() {
        if (link != null) setup()
        super.onPause()
    }

    @Deprecated("Back disconnects the active tablet")
    override fun onBackPressed() {
        if (link != null) setup() else super.onBackPressed()
    }

    private inner class Pad : View(this@MainActivity) {
        val area = RectF()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var status = "Connecting…"
        var pen = -1
        var last = Point()
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val scale = minOf(w / 16f, (h - dp(48)) / 9f)
            area.set(w/2f - 8*scale, h/2f - 4.5f*scale, w/2f + 8*scale, h/2f + 4.5f*scale)
        }
        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.BLACK)
            paint.color = Color.rgb(41, 79, 74)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            canvas.drawRect(area, paint)
            paint.style = Paint.Style.FILL
            paint.textSize = dp(13).toFloat()
            paint.color = mint
            paint.textAlign = Paint.Align.CENTER
            if (status.endsWith("connected") && !status.contains("disconnected")) {
                canvas.drawText(status + "    /    Back to disconnect", width / 2f, height - dp(6).toFloat(), paint)
            } else {
                paint.textSize = dp(18).toFloat()
                canvas.drawText(status, width / 2f, height / 2f, paint)
                paint.textSize = dp(14).toFloat()
                canvas.drawText("Back to return to setup", width / 2f, height / 2f + dp(34), paint)
            }
        }
        fun emit(p: Point) { last = p; link?.send(p) }
        fun release() { pen = -1; emit(last.copy(state = 0, pressure = 0f, side = false)) }
        fun stylus(e: MotionEvent, i: Int) = e.getToolType(i) == MotionEvent.TOOL_TYPE_STYLUS ||
            e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER
        fun sample(e: MotionEvent, i: Int, state: Int, history: Int = -1) {
            val x = if (history < 0) e.getX(i) else e.getHistoricalX(i, history)
            val y = if (history < 0) e.getY(i) else e.getHistoricalY(i, history)
            val p = if (history < 0) e.getPressure(i) else e.getHistoricalPressure(i, history)
            emit(Point(state, ((x-area.left)/area.width()).coerceIn(0f,1f),
                ((y-area.top)/area.height()).coerceIn(0f,1f), if (state == 2) p.coerceIn(0f,1f) else 0f,
                e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0))
        }
        override fun onHoverEvent(e: MotionEvent): Boolean {
            if (pen < 0 && stylus(e, 0)) {
                if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) release() else sample(e, 0, 1)
            }
            return true
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val i = e.actionIndex
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                    if (pen < 0 && stylus(e, i) && area.contains(e.getX(i), e.getY(i))) {
                        requestUnbufferedDispatch(e)
                        pen = e.getPointerId(i)
                        sample(e, i, 2)
                    }
                MotionEvent.ACTION_MOVE -> if (pen >= 0) {
                    val index = e.findPointerIndex(pen)
                    if (index < 0) release() else {
                        for (h in 0 until e.historySize) sample(e, index, 2, h)
                        sample(e, index, 2)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                    if (pen == e.getPointerId(i)) { pen = -1; sample(e, i, 1) }
                MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }
    }
}

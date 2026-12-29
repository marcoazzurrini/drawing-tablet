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
    private val prefs by lazy { getSharedPreferences("pair", MODE_PRIVATE) }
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
        setup()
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
    }

    private fun setup() {
        generation++
        link?.close()
        link = null
        fullscreen(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val saved = prefs.getString("pairedKey", null)
        val address = prefs.getString("pairedHost", null)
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
            discover(saved) { ip ->
                hint.text = "Your Mac is available on this network."
                connect.setOnClickListener { wifi(ip, saved) }
            }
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
            fullscreen(true)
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
            val scale = minOf((w - dp(16)) / 16f, (h - dp(72)) / 9f).coerceAtLeast(1f)
            area.set(w/2f - 8*scale, h/2f - 4.5f*scale, w/2f + 8*scale, h/2f + 4.5f*scale)
        }
        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(ink)
            val density = resources.displayMetrics.density
            val connected = status == "Wi-Fi connected" || status == "Bluetooth connected"
            paint.textAlign = Paint.Align.CENTER
            if (connected) {
                canvas.drawingArea(area, paint, density, if (area.width() >= dp(900)) 48 else 32)
                val center = (area.bottom + height) / 2f
                paint.textSize = dp(13).toFloat()
                paint.color = muted
                val caption = "$status    ·    Back to disconnect"
                canvas.drawText(caption, width / 2f, center - (paint.ascent() + paint.descent()) / 2, paint)
                paint.color = mint
                canvas.drawCircle((width - paint.measureText(caption)) / 2 - dp(12), center, density * 3, paint)
            } else {
                val text = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = dp(19).toFloat()
                }
                val layout = android.text.StaticLayout.Builder.obtain(status, 0, status.length,
                    text, minOf(dp(390), width - dp(40)).coerceAtLeast(1))
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).build()
                canvas.save()
                canvas.translate((width - layout.width) / 2f, (height - layout.height) / 2f - dp(16))
                layout.draw(canvas)
                canvas.restore()
                paint.color = muted
                paint.textSize = dp(15).toFloat()
                canvas.drawText("Use Back to return to setup", width / 2f, (height + layout.height) / 2f + dp(18), paint)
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

package io.marco.slate

import android.app.*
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
        fun field(name: String, placeholder: String, password: Boolean = false) = EditText(this).apply {
            hint = placeholder
            setSingleLine()
            inputType = if (password) 129 else 145
            setText(prefs.getString(name, ""))
            column.addView(this)
        }
        column.addView(label("Slate", 36f).apply { setTextColor(mint) })
        column.addView(label("Use your S Pen on the Mac", 18f))
        val host = field("host", "Mac address shown in Slate")
        val key = field("key", "Pairing key", true)
        column.addView(Button(this).apply {
            text = "Connect over Wi-Fi"
            setTextColor(Color.BLACK)
            setBackgroundColor(mint)
            setOnClickListener {
                val address = host.text.toString().trim()
                val code = key.text.toString().trim()
                if (address.isEmpty() || code.length != 22) {
                    message("Enter the Mac address and 22-character pairing key")
                } else {
                    start { update -> WifiLink(this@MainActivity, address, code, update).also {
                        prefs.edit().putString("host", address).putString("key", code).apply()
                    } }
                }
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
        val id = ++generation
        val pad = Pad()
        try {
            link = connect { text -> runOnUiThread {
                if (generation == id) { pad.status = text; pad.invalidate() }
            } }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setContentView(pad)
        } catch (_: Exception) { message("Check the pairing details and wireless settings") }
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
            canvas.drawText(status + "    /    Back to disconnect", width / 2f, height - dp(6).toFloat(), paint)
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

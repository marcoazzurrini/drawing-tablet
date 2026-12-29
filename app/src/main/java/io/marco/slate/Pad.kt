package io.marco.slate

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View

internal class Pad(context: Context, private val send: (Point) -> Unit = {}) : View(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private val area = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var connection = LinkState.CONNECTING
        set(value) {
            field = value
            if (!value.connected) pen = -1
            contentDescription = value.label
            invalidate()
        }
    private val messagePaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(19).toFloat()
    }
    private var pen = -1
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (pen >= 0) release()
        val scale = minOf((w - dp(16)) / 16f, (h - dp(72)) / 9f).coerceAtLeast(1f)
        area.set(w/2f - 8*scale, h/2f - 4.5f*scale, w/2f + 8*scale, h/2f + 4.5f*scale)
    }
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(ink)
        val density = resources.displayMetrics.density
        val status = connection.label
        paint.textAlign = Paint.Align.CENTER
        if (connection.connected) {
            canvas.drawingArea(area, paint, density, if (area.width() >= dp(900)) 48 else 32)
            val center = (area.bottom + height) / 2f
            paint.textSize = dp(13).toFloat()
            paint.color = muted
            val caption = "$status    ·    Back to disconnect"
            canvas.drawText(caption, width / 2f, center - (paint.ascent() + paint.descent()) / 2, paint)
            paint.color = mint
            canvas.drawCircle((width - paint.measureText(caption)) / 2 - dp(12), center, density * 3, paint)
        } else {
            val layout = android.text.StaticLayout.Builder.obtain(status, 0, status.length,
                messagePaint, minOf(dp(390), width - dp(40)).coerceAtLeast(1))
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
    private fun release() { pen = -1; send(Point()) }
    private fun stylus(e: MotionEvent, i: Int) = e.getToolType(i) == MotionEvent.TOOL_TYPE_STYLUS ||
        e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER
    private fun sample(e: MotionEvent, i: Int, state: Int, history: Int = -1) {
        val x = if (history < 0) e.getX(i) else e.getHistoricalX(i, history)
        val y = if (history < 0) e.getY(i) else e.getHistoricalY(i, history)
        val p = if (history < 0) e.getPressure(i) else e.getHistoricalPressure(i, history)
        send(Point(state, ((x-area.left)/area.width()).coerceIn(0f,1f),
            ((y-area.top)/area.height()).coerceIn(0f,1f), if (state == 2) p.coerceIn(0f,1f) else 0f,
            e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0))
    }
    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (connection.connected && pen < 0 && stylus(e, 0)) {
            if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) release() else sample(e, 0, 1)
        }
        return true
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus && connection.connected) release()
    }
    // This is an absolute pen surface. Finger taps deliberately have no action.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!connection.connected) return true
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

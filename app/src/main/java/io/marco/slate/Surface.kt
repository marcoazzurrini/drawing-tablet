package io.marco.slate

import android.content.Context
import android.graphics.*
import android.view.View

internal val mint = Color.rgb(99, 229, 193)
internal val ink = Color.rgb(13, 16, 20)
internal val muted = Color.rgb(172, 181, 190)

// Draw only during layout and connection changes. Pen events never redraw the grid.
internal fun Canvas.drawingArea(area: RectF, paint: Paint, unit: Float, columns: Int) {
    val step = area.width() / columns
    val rows = columns * 9 / 16
    paint.style = Paint.Style.FILL
    paint.color = Color.rgb(21, 25, 30)
    drawRect(area, paint)
    paint.color = Color.rgb(81, 89, 98)
    for (row in 1 until rows) {
        for (col in 1 until columns) {
            val x = area.left + step * col
            val y = area.top + step * row
            drawCircle(x, y, unit * 0.9f, paint)
        }
    }
    paint.color = Color.rgb(142, 155, 164)
    paint.strokeWidth = unit * 1.5f
    paint.strokeCap = Paint.Cap.ROUND
    val arm = unit * 12
    for (x in listOf(area.left, area.right)) {
        for (y in listOf(area.top, area.bottom)) {
            drawLine(x, y, x + if (x == area.left) arm else -arm, y, paint)
            drawLine(x, y, x, y + if (y == area.top) arm else -arm, paint)
        }
    }
    val cx = area.centerX()
    val cy = area.centerY()
    paint.color = Color.rgb(109, 125, 135)
    drawLine(cx - 4*unit, cy, cx + 4*unit, cy, paint)
    drawLine(cx, cy - 4*unit, cx, cy + 4*unit, paint)
}

internal class TabletIllustration(context: Context) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Path().apply {
        moveTo(-130f, 36f)
        cubicTo(-110f, 2f, -24f, -76f, 6f, -56f)
        cubicTo(36f, -37f, -76f, 33f, -48f, 42f)
        cubicTo(-26f, 49f, 21f, -19f, 53f, -12f)
        cubicTo(75f, -8f, 47f, 29f, 91f, 19f)
        cubicTo(42f, 38f, 64f, -24f, 28f, 4f)
        cubicTo(10f, 17f, -46f, 79f, -63f, 48f)
        cubicTo(-78f, 21f, 23f, -52f, -6f, -49f)
        cubicTo(-34f, -45f, -97f, 1f, -130f, 36f)
    }
    private val tip = Path().apply {
        moveTo(0f, 0f); lineTo(26f, -8f); lineTo(26f, 8f); close()
    }
    private val frame = RectF(-176f, -99f, 176f, 99f)
    override fun onDraw(canvas: Canvas) = with(canvas) {
        val scale = minOf(width / 480f, height / 340f)
        translate(width / 2f, height / 2f)
        scale(scale, scale)
        rotate(-7f)
        pen.color = Color.rgb(39, 45, 52)
        drawRoundRect(-203f, -125f, 203f, 125f, 21f, 21f, pen)
        pen.style = Paint.Style.STROKE
        pen.color = Color.rgb(73, 82, 91)
        pen.strokeWidth = 1.2f
        drawRoundRect(-203f, -125f, 203f, 125f, 21f, 21f, pen)
        drawingArea(frame, pen, 0.84f, 16)
        pen.color = mint
        pen.style = Paint.Style.FILL
        drawPath(stroke, pen)
        translate(91f, 19f)
        rotate(-51f)
        pen.color = Color.rgb(183, 193, 200)
        drawPath(tip, pen)
        pen.color = Color.rgb(230, 235, 239)
        drawRoundRect(23f, -8f, 201f, 8f, 4f, 4f, pen)
        pen.color = Color.rgb(139, 151, 164)
        drawRoundRect(56f, -3f, 85f, 2f, 2f, 2f, pen)
        drawRect(181f, -8f, 183f, 8f, pen)
    }
}

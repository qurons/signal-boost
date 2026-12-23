package ai.signalboost.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View

/**
 * "SignalBoost — Future Intelligence" color palette (Dark default + Light toggle),
 * derived directly from SignalBoost_Future_Intelligence_All_Screens.html.
 */
data class FuturePalette(
    val isDark: Boolean,
    val bg: String,
    val surface: String,
    val surface2: String,
    val textPrimary: String,
    val textMuted: String,
    val line: String,
    val accent: String,
    val accentSoft: String,
    val violet: String,
    val green: String,
    val greenSoft: String,
    val yellow: String,
    val yellowSoft: String,
    val red: String,
    val redSoft: String,
    val infoSoft: String,
    val infoText: String,
    val navBg: String
) {
    companion object {
        val DARK = FuturePalette(
            isDark = true,
            bg = "#071426",
            surface = "#0E2138",
            surface2 = "#142C48",
            textPrimary = "#EEF7FF",
            textMuted = "#91A9C2",
            line = "#29425C",
            accent = "#16BFFF",
            accentSoft = "#1F16BFFF",
            violet = "#8065FF",
            green = "#20D69A",
            greenSoft = "#2420D69A",
            yellow = "#FFC45B",
            yellowSoft = "#24FFC45B",
            red = "#F87171",
            redSoft = "#29F87171",
            infoSoft = "#1E16BFFF",
            infoText = "#BAE6FD",
            navBg = "#0A1A2F"
        )

        val LIGHT = FuturePalette(
            isDark = false,
            bg = "#F3F7FC",
            surface = "#FFFFFF",
            surface2 = "#EDF4FC",
            textPrimary = "#10243B",
            textMuted = "#61758D",
            line = "#DCE6F1",
            accent = "#0284C7",
            accentSoft = "#1A0284C7",
            violet = "#6D54E8",
            green = "#059669",
            greenSoft = "#1F059669",
            yellow = "#B45309",
            yellowSoft = "#24F59E0B",
            red = "#DC2626",
            redSoft = "#1FDC2626",
            infoSoft = "#E0F2FE",
            infoText = "#075985",
            navBg = "#FFFFFF"
        )
    }
}

object FutureDrawables {

    private fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun cardGradient(context: Context, p: FuturePalette, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor(p.surface), Color.parseColor(p.surface2))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), Color.parseColor(p.line))
        }

    fun heroGradient(context: Context, radiusDp: Int = 20): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#0B3558"), Color.parseColor("#28225E"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), Color.parseColor("#664D83FF"))
        }

    fun aiGradient(context: Context, radiusDp: Int = 18): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#153B60"), Color.parseColor("#28235B"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), Color.parseColor("#66657CFF"))
        }

    fun primaryButtonGradient(context: Context, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor("#08B7F2"), Color.parseColor("#725CFF"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    fun logoGradient(context: Context, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#16BFFF"), Color.parseColor("#8065FF"))
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    fun rounded(
        context: Context,
        fillHex: String,
        strokeHex: String? = null,
        radiusDp: Int = 12
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radiusDp).toFloat()
        setColor(Color.parseColor(fillHex))
        if (strokeHex != null) {
            setStroke(dp(context, 1), Color.parseColor(strokeHex))
        }
    }
}

/**
 * Circular health / diagnostic progress ring modeled after .score and .ring
 * in SignalBoost_Future_Intelligence_All_Screens.html.
 */
class ScoreRingView(context: Context) : View(context) {

    var progress: Float = 0.85f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var ringColor: Int = Color.parseColor("#20D69A")
        set(value) {
            field = value
            invalidate()
        }

    var trackColor: Int = Color.parseColor("#29425C")
        set(value) {
            field = value
            invalidate()
        }

    var innerBgColor: Int = Color.parseColor("#0E2138")
        set(value) {
            field = value
            invalidate()
        }

    var primaryText: String = "—"
        set(value) {
            field = value
            invalidate()
        }

    var secondaryText: String = ""
        set(value) {
            field = value
            invalidate()
        }

    var primaryTextColor: Int = Color.parseColor("#EEF7FF")
        set(value) {
            field = value
            invalidate()
        }

    var secondaryTextColor: Int = Color.parseColor("#91A9C2")
        set(value) {
            field = value
            invalidate()
        }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val arcBounds = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.085f
        val cx = width / 2f
        val cy = height / 2f
        val radius = (size - stroke) / 2f - 2f

        arcBounds.set(cx - radius, cy - radius, cx + radius, cy + radius)

        fillPaint.color = innerBgColor
        canvas.drawCircle(cx, cy, radius - stroke * 0.45f, fillPaint)

        trackPaint.color = trackColor
        trackPaint.strokeWidth = stroke
        canvas.drawArc(arcBounds, 0f, 360f, false, trackPaint)

        arcPaint.color = ringColor
        arcPaint.strokeWidth = stroke
        canvas.drawArc(arcBounds, -90f, 360f * progress, false, arcPaint)

        valuePaint.color = primaryTextColor
        valuePaint.textSize = if (primaryText.length <= 3) size * 0.27f else size * 0.19f
        val valueY = if (secondaryText.isNotEmpty()) cy + valuePaint.textSize * 0.15f else cy + valuePaint.textSize * 0.35f
        canvas.drawText(primaryText, cx, valueY, valuePaint)

        if (secondaryText.isNotEmpty()) {
            labelPaint.color = secondaryTextColor
            labelPaint.textSize = size * 0.11f
            canvas.drawText(secondaryText, cx, valueY + labelPaint.textSize * 1.45f, labelPaint)
        }
    }
}

/**
 * Clean gridlined polyline chart with translucent cyan area gradient,
 * modeled after .chart svg in SignalBoost_Future_Intelligence_All_Screens.html.
 */
class SignalChartView(context: Context) : View(context) {

    var points: List<Float> = listOf(0.45f, 0.52f, 0.48f, 0.66f, 0.60f, 0.72f, 0.64f, 0.78f, 0.70f, 0.76f)
        set(value) {
            field = value
            invalidate()
        }

    var lineColor: Int = Color.parseColor("#16BFFF")
        set(value) {
            field = value
            invalidate()
        }

    var gridColor: Int = Color.parseColor("#29425C")
        set(value) {
            field = value
            invalidate()
        }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val linePath = Path()
    private val fillPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = h * 0.12f
        val padBottom = h * 0.12f
        val padX = w * 0.02f
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

        gridPaint.color = gridColor
        for (i in 0..2) {
            val gy = padTop + usableH * (i / 2f)
            canvas.drawLine(padX, gy, w - padX, gy, gridPaint)
        }

        val data = if (points.size >= 2) points else listOf(0.5f, 0.5f)
        linePath.reset()
        fillPath.reset()

        var lastX = padX
        var lastY = padTop + usableH * (1f - data.first().coerceIn(0.05f, 0.95f))

        data.forEachIndexed { idx, raw ->
            val x = padX + usableW * (idx.toFloat() / (data.size - 1).coerceAtLeast(1))
            val y = padTop + usableH * (1f - raw.coerceIn(0.05f, 0.95f))
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h - padBottom)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }
        fillPath.lineTo(lastX, h - padBottom)
        fillPath.close()

        val r = Color.red(lineColor)
        val g = Color.green(lineColor)
        val b = Color.blue(lineColor)
        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, h - padBottom,
            Color.argb(72, r, g, b),
            Color.argb(0, r, g, b),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)

        linePaint.color = lineColor
        linePaint.strokeWidth = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 2.5f, resources.displayMetrics
        )
        canvas.drawPath(linePath, linePaint)

        dotPaint.color = lineColor
        canvas.drawCircle(lastX, lastY, linePaint.strokeWidth * 1.5f, dotPaint)
    }
}

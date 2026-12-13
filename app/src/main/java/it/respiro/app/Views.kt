package it.respiro.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import it.respiro.app.core.Cycle
import it.respiro.app.core.Phase
import it.respiro.app.core.PacerState
import it.respiro.app.core.quantile
import kotlin.math.min

object Palette {
    val inhale = Color.rgb(196, 222, 250)
    val holdIn = Color.rgb(255, 226, 160)
    val exhale = Color.rgb(200, 236, 206)
    val holdOut = Color.rgb(226, 220, 240)
    val invalid = Color.rgb(230, 230, 230)
    val line = Color.rgb(40, 60, 90)
    val accent = Color.rgb(45, 108, 223)
}

/**
 * Grafico del segnale respiratorio degli ultimi secondi, con lo sfondo colorato per fase:
 * azzurro inspirazione, giallo pausa dopo l'inspirazione, verde espirazione, lilla pausa dopo l'espirazione.
 * Facoltativamente disegna la traccia della guida (tratteggiata).
 */
class BreathChartView(ctx: Context) : View(ctx) {
    private var t = DoubleArray(0)
    private var s = DoubleArray(0)
    private var cycles: List<Cycle> = emptyList()
    private var guideT = DoubleArray(0)
    private var guideL = DoubleArray(0)
    var windowSec = 30.0

    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.line; strokeWidth = 4f; style = Paint.Style.STROKE
    }
    private val pGuide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.accent; strokeWidth = 3f; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val pFill = Paint()
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; textSize = 26f }

    fun setData(t: DoubleArray, s: DoubleArray, cycles: List<Cycle>) {
        this.t = t; this.s = s; this.cycles = cycles
        invalidate()
    }

    fun setGuide(t: DoubleArray, level: DoubleArray) {
        guideT = t; guideL = level
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.45).toInt())
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.WHITE)
        if (t.size < 2) {
            c.drawText("Il grafico compare dopo i primi respiri", 20f, height / 2f, pText)
            return
        }
        val tEnd = t[t.size - 1]
        val tStart = tEnd - windowSec
        val w = width.toFloat()
        val h = height.toFloat()
        fun x(tt: Double) = ((tt - tStart) / windowSec * w).toFloat()

        for (cy in cycles) {
            if (cy.end < tStart) continue
            fun band(a: Double, b: Double, col: Int) {
                pFill.color = if (cy.valid) col else Palette.invalid
                c.drawRect(x(a), 0f, x(b), h, pFill)
            }
            band(cy.onset, cy.inspEnd, Palette.inhale)
            band(cy.inspEnd, cy.expStart, Palette.holdIn)
            band(cy.expStart, cy.expEnd, Palette.exhale)
            band(cy.expEnd, cy.end, Palette.holdOut)
        }

        var a = 0
        while (a < t.size && t[a] < tStart) a++
        if (t.size - a < 2) return
        val vis = s.copyOfRange(a, s.size)
        val lo = quantile(vis, 0.02)
        val hi = quantile(vis, 0.98)
        val span = if (hi > lo) hi - lo else 1.0
        fun y(v: Double) = (h * 0.9 - (v - lo) / span * h * 0.8).toFloat()
        val path = Path()
        path.moveTo(x(t[a]), y(s[a]))
        for (i in a + 1 until t.size) path.lineTo(x(t[i]), y(s[i]))
        c.drawPath(path, pLine)

        if (guideT.size > 1) {
            val gp = Path()
            var started = false
            for (i in guideT.indices) {
                if (guideT[i] < tStart) continue
                val yy = (h * 0.9 - guideL[i] * h * 0.8).toFloat()
                if (!started) { gp.moveTo(x(guideT[i]), yy); started = true } else gp.lineTo(x(guideT[i]), yy)
            }
            c.drawPath(gp, pGuide)
        }
    }
}

/** Cerchio che si espande in inspirazione e si contrae in espirazione. */
class PacerView(ctx: Context) : View(ctx) {
    private var state: PacerState? = null
    private var caption = ""
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.LTGRAY
    }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.line; textAlign = Paint.Align.CENTER; textSize = 56f; typeface = Typeface.DEFAULT_BOLD
    }
    private val pSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY; textAlign = Paint.Align.CENTER; textSize = 34f
    }

    fun set(st: PacerState?, caption: String) {
        state = st
        this.caption = caption
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.75).toInt())
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val rMax = min(width, height) * 0.45f
        val rMin = rMax * 0.35f
        c.drawCircle(cx, cy, rMax, pRing)
        c.drawCircle(cx, cy, rMin, pRing)
        val st = state
        if (st == null) {
            c.drawText(caption, cx, cy + 15f, pSmall)
            return
        }
        pFill.color = when (st.phase) {
            Phase.INHALE -> Color.rgb(120, 175, 240)
            Phase.HOLD_IN -> Color.rgb(245, 200, 110)
            Phase.EXHALE -> Color.rgb(130, 205, 145)
            Phase.HOLD_OUT -> Color.rgb(190, 175, 225)
        }
        val r = rMin + (rMax - rMin) * st.level.toFloat()
        c.drawCircle(cx, cy, r, pFill)
        c.drawText(st.phase.label, cx, cy + 10f, pText)
        c.drawText(caption, cx, cy + 60f, pSmall)
    }
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.label(text: String = "", size: Float = 16f, bold: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(Color.rgb(34, 34, 34))
    if (bold) typeface = Typeface.DEFAULT_BOLD
    setPadding(0, dp(4), 0, dp(4))
}

fun Context.button(text: String, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = 17f
    setOnClickListener { onClick() }
}

fun Context.column(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(18), dp(18), dp(18), dp(18))
}

/** Riga "etichetta  [−] valore [+]". */
fun Context.stepper(
    title: String, value: Double, min: Double, max: Double, step: Double,
    format: (Double) -> String, onChange: (Double) -> Unit
): LinearLayout {
    var v = value
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val name = label(title, 15f).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
    val shown = label(format(v), 16f, true).apply { gravity = Gravity.CENTER; minWidth = dp(90) }
    fun mk(t: String, d: Double) = Button(this).apply {
        text = t
        textSize = 18f
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(48))
        setOnClickListener {
            v = (v + d).coerceIn(min, max)
            v = Math.round(v / step) * step
            shown.text = format(v)
            onChange(v)
        }
    }
    row.addView(name)
    row.addView(mk("−", -step))
    row.addView(shown)
    row.addView(mk("+", step))
    return row
}

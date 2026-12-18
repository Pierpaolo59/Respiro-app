package it.respiro.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import it.respiro.app.core.Cycle
import it.respiro.app.core.Phase
import it.respiro.app.core.PacerState
import it.respiro.app.core.quantile
import kotlin.math.min

/** Colori dell'app: sfondo notturno, colori pastello luminosi per le fasi del respiro. */
object Palette {
    val bgTop = Color.rgb(13, 27, 46)
    val bgBottom = Color.rgb(29, 52, 82)
    val card = Color.argb(150, 22, 40, 64)
    val text = Color.rgb(243, 246, 250)
    val muted = Color.rgb(160, 182, 204)
    val accent = Color.rgb(79, 209, 197)
    val inhale = Color.rgb(110, 198, 255)
    val holdIn = Color.rgb(255, 210, 127)
    val exhale = Color.rgb(126, 224, 161)
    val holdOut = Color.rgb(185, 166, 245)
    val invalid = Color.rgb(90, 100, 115)

    fun phase(p: Phase) = when (p) {
        Phase.INHALE -> inhale
        Phase.HOLD_IN -> holdIn
        Phase.EXHALE -> exhale
        Phase.HOLD_OUT -> holdOut
    }

    fun alpha(c: Int, a: Int) = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
}

object Fonts {
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val thin: Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
    var heightRatio = 0.5

    private val density = ctx.resources.displayMetrics.density
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.text; strokeWidth = 3f * density; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.alpha(Palette.inhale, 110); strokeWidth = 8f * density; style = Paint.Style.STROKE
        maskFilter = BlurMaskFilter(6f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val pGuide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.accent; strokeWidth = 2f * density; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 7f * density), 0f)
    }
    private val pFill = Paint()
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.card }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textSize = 14f * density; typeface = Fonts.light; textAlign = Paint.Align.CENTER
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // necessario per l'alone sfumato
    }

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
        setMeasuredDimension(width, (width * heightRatio).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = 18f * density
        c.save()
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW) }
        c.clipPath(clip)
        c.drawRect(0f, 0f, w, h, pBg)
        if (t.size < 2) {
            c.drawText("L'onda del respiro comparirà qui", w / 2, h / 2, pText)
            c.restore()
            return
        }
        val tEnd = t[t.size - 1]
        val tStart = tEnd - windowSec
        fun x(tt: Double) = ((tt - tStart) / windowSec * w).toFloat()

        for (cy in cycles) {
            if (cy.end < tStart) continue
            fun band(a: Double, b: Double, col: Int) {
                pFill.color = Palette.alpha(if (cy.valid) col else Palette.invalid, 60)
                c.drawRect(x(a), 0f, x(b), h, pFill)
            }
            band(cy.onset, cy.inspEnd, Palette.inhale)
            band(cy.inspEnd, cy.expStart, Palette.holdIn)
            band(cy.expStart, cy.expEnd, Palette.exhale)
            band(cy.expEnd, cy.end, Palette.holdOut)
        }

        var a = 0
        while (a < t.size && t[a] < tStart) a++
        if (t.size - a >= 2) {
            val vis = s.copyOfRange(a, s.size)
            val lo = quantile(vis, 0.02)
            val hi = quantile(vis, 0.98)
            val span = if (hi > lo) hi - lo else 1.0
            fun y(v: Double) = (h * 0.88 - (v - lo) / span * h * 0.76).toFloat()
            val path = Path()
            path.moveTo(x(t[a]), y(s[a]))
            for (i in a + 1 until t.size) path.lineTo(x(t[i]), y(s[i]))
            c.drawPath(path, pGlow)
            c.drawPath(path, pLine)
        }

        if (guideT.size > 1) {
            val gp = Path()
            var started = false
            for (i in guideT.indices) {
                if (guideT[i] < tStart) continue
                val yy = (h * 0.88 - guideL[i] * h * 0.76).toFloat()
                if (!started) { gp.moveTo(x(guideT[i]), yy); started = true } else gp.lineTo(x(guideT[i]), yy)
            }
            c.drawPath(gp, pGuide)
        }
        c.restore()
    }
}

/** Sfera luminosa che si espande in inspirazione e si contrae in espirazione. */
open class PacerView(ctx: Context) : View(ctx) {
    protected var state: PacerState? = null
    protected var caption = ""
    protected val density = ctx.resources.displayMetrics.density
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pHalo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = Palette.alpha(Palette.text, 50)
    }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(14, 28, 46); textAlign = Paint.Align.CENTER; textSize = 30f * density; typeface = Fonts.light
    }
    protected val pSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textAlign = Paint.Align.CENTER; textSize = 16f * density; typeface = Fonts.light
    }
    protected var color = Palette.inhale

    fun set(st: PacerState?, caption: String) {
        state = st
        this.caption = caption
        if (st != null) {
            // passaggio graduale tra i colori delle fasi
            color = blend(color, Palette.phase(st.phase), 0.12f)
        }
        invalidate()
    }

    private fun blend(a: Int, b: Int, f: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt()
    )

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.82).toInt())
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f - 10f * density
        val rMax = min(width, height) * 0.40f
        val rMin = rMax * 0.38f
        c.drawCircle(cx, cy, rMax, pRing)
        c.drawCircle(cx, cy, rMin, pRing)
        val st = state
        if (st == null) {
            c.drawText(caption, cx, cy + 6f * density, pSmall)
            return
        }
        val r = rMin + (rMax - rMin) * st.level.toFloat()
        pHalo.shader = RadialGradient(cx, cy, r * 1.45f, Palette.alpha(color, 120), Palette.alpha(color, 0), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.45f, pHalo)
        pFill.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.3f, r * 1.3f, Color.WHITE, color, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, pFill)
        c.drawText(st.phase.label, cx, cy + 10f * density, pText)
        c.drawText(caption, cx, height - 6f * density, pSmall)
    }
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.label(text: String = "", size: Float = 16f, bold: Boolean = false): TextView = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(Palette.text)
    typeface = if (bold) Fonts.medium else Fonts.regular
    setLineSpacing(0f, 1.15f)
    setPadding(0, dp(4), 0, dp(4))
}

fun Context.muted(text: String = "", size: Float = 13f): TextView = label(text, size).apply {
    setTextColor(Palette.muted)
    typeface = Fonts.light
}

fun Context.heading(text: String, size: Float = 30f): TextView = label(text, size).apply {
    typeface = Fonts.thin
    letterSpacing = 0.02f
    setPadding(0, dp(8), 0, dp(8))
}

/** Numero grande con didascalia (es. frequenza della guida e frequenza misurata). */
fun Context.bigValue(caption: String): Pair<LinearLayout, TextView> {
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    val v = label("–", 34f).apply { typeface = Fonts.thin; gravity = Gravity.CENTER }
    box.addView(v)
    box.addView(muted(caption, 12f).apply { gravity = Gravity.CENTER })
    return box to v
}

fun Context.button(text: String, primary: Boolean = true, onClick: () -> Unit): Button = Button(this).apply {
    this.text = text
    isAllCaps = false
    textSize = 17f
    typeface = Fonts.medium
    stateListAnimator = null
    setTextColor(if (primary) Color.rgb(10, 30, 40) else Palette.text)
    background = GradientDrawable().apply {
        cornerRadius = dp(28).toFloat()
        if (primary) setColor(Palette.accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1), Palette.muted) }
    }
    setPadding(dp(20), dp(12), dp(20), dp(12))
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(8)) }
    setOnClickListener { onClick() }
}

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Palette.card) }
    setPadding(dp(16), dp(12), dp(16), dp(12))
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(8), 0, dp(8)) }
}

fun Context.checkBox(text: String, checked: Boolean, onChange: (Boolean) -> Unit): CheckBox = CheckBox(this).apply {
    this.text = text
    isChecked = checked
    setTextColor(Palette.text)
    typeface = Fonts.regular
    buttonTintList = ColorStateList.valueOf(Palette.accent)
    setOnCheckedChangeListener { _, v -> onChange(v) }
}

/** Schermata con sfondo sfumato e colonna scorrevole. */
fun Activity.screen(): LinearLayout {
    window.statusBarColor = Palette.bgTop
    window.navigationBarColor = Palette.bgBottom
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(28))
    }
    val scroll = ScrollView(this).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Palette.bgTop, Palette.bgBottom))
        isFillViewport = true
        addView(col, LinearLayout.LayoutParams(-1, -2))
    }
    setContentView(scroll)
    return col
}

/** Riga "etichetta  [−] valore [+]". */
fun Context.stepper(
    title: String, value: Double, min: Double, max: Double, step: Double,
    format: (Double) -> String, onChange: (Double) -> Unit
): LinearLayout {
    var v = value
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val name = label(title, 15f).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
    val shown = label(format(v), 16f, true).apply { gravity = Gravity.CENTER; minWidth = dp(86) }
    fun mk(t: String, d: Double) = Button(this).apply {
        text = t
        textSize = 20f
        setTextColor(Palette.accent)
        stateListAnimator = null
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), Palette.alpha(Palette.accent, 160))
            setColor(Color.TRANSPARENT)
        }
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        setPadding(0, 0, 0, 0)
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
    row.setPadding(0, dp(4), 0, dp(4))
    return row
}

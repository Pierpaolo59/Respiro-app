package it.respiro.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Guida visiva alternativa al cerchio: un frattale a sei bracci (ogni ramo si divide in due,
 * sette volte) che si apre durante l'inspirazione e si richiude durante l'espirazione.
 * Lento, a basso contrasto, ruota appena: nessun movimento brusco.
 */
class FractalView(ctx: Context) : PacerView(ctx) {
    private val pLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val pGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Fonts.light
    }
    private val t0 = System.nanoTime()
    private var shown = 0.3

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f - 10f * density
        val rMax = min(width, height) * 0.46f
        val st = state
        // senza guida (prima di Avvia o durante l'ambientamento) il frattale respira piano da solo
        val sec = (System.nanoTime() - t0) / 1e9
        val target = st?.level ?: (0.3 + 0.1 * sin(2 * PI * sec / 10))
        shown += (target - shown) * 0.25
        val lvl = shown

        pGlow.shader = RadialGradient(cx, cy, rMax, Palette.alpha(color, (30 + 40 * lvl).toInt()), Palette.alpha(color, 0), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rMax, pGlow)

        val rot = 2 * PI * sec / 240.0 // un giro ogni 4 minuti
        val spread = 0.30 + 0.42 * lvl
        val ratio = 0.60 + 0.10 * lvl
        val len = rMax * (0.24 + 0.08 * lvl)
        for (k in 0 until ARMS) {
            branch(c, cx.toDouble(), cy.toDouble(), rot + k * 2 * PI / ARMS, len, spread, ratio, DEPTH)
        }
        if (st != null) {
            pLabel.color = Palette.alpha(Palette.text, 150)
            pLabel.textSize = 22f * density
            c.drawText(st.phase.label, cx, height - 30f * density, pLabel)
        }
        pSmall.alpha = 200
        c.drawText(caption, cx, height - 6f * density, pSmall)
        if (st == null) postInvalidateOnAnimation()
    }

    private fun branch(c: Canvas, x: Double, y: Double, ang: Double, len: Double, spread: Double, ratio: Double, depth: Int) {
        if (depth == 0) return
        val x2 = x + cos(ang) * len
        val y2 = y + sin(ang) * len
        val f = depth.toFloat() / DEPTH
        pLine.color = Palette.alpha(color, (40 + 110 * f).toInt())
        pLine.strokeWidth = (0.8f + 2.2f * f) * density
        c.drawLine(x.toFloat(), y.toFloat(), x2.toFloat(), y2.toFloat(), pLine)
        branch(c, x2, y2, ang - spread, len * ratio, spread, ratio, depth - 1)
        branch(c, x2, y2, ang + spread, len * ratio, spread, ratio, depth - 1)
    }

    companion object {
        const val ARMS = 6
        const val DEPTH = 7
    }
}

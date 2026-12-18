package it.respiro.app

import android.content.Context
import android.content.res.AssetManager
import it.respiro.app.core.Cycle
import it.respiro.app.core.PacerState
import it.respiro.app.core.quantile
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Quello che la pagina sullo schermo grande deve mostrare. Le schermate della prova e del
 * training lo aggiornano; il piccolo server web lo legge.
 */
object Live {
    @Volatile var state: String = idle().toString()
        private set
    @Volatile var trace: String = "{}"
        private set
    @Volatile private var traceSeq = 0
    private var lastState = 0L

    private fun idle() = JSONObject().put("mode", "attesa").put("title", "MoveBreath")
        .put("status", "Avvia la prova o il training sul telefono.")

    /** Pagina iniziale dell'app: lo schermo grande resta sul risultato, se c'è, altrimenti è in attesa. */
    fun home() {
        if (!state.contains("\"mode\":\"fine\"")) reset()
    }

    fun reset() {
        traceSeq++
        trace = JSONObject().put("seq", traceSeq).toString()
        state = idle().put("seq", traceSeq).toString()
    }

    /**
     * Stato del momento: titolo, frase, cerchio della guida, numeri grandi.
     * [force] = false limita gli aggiornamenti a 10 al secondo.
     */
    fun publish(
        mode: String,
        title: String,
        status: String,
        pacer: PacerState? = null,
        caption: String = "",
        guide: String = "",
        you: String = "",
        info: String = "",
        big: String = "",
        result: String = "",
        visual: String = "cerchio",
        force: Boolean = true
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastState < 100) return
        lastState = now
        val o = JSONObject()
            .put("seq", traceSeq)
            .put("mode", mode).put("title", title).put("status", status)
            .put("caption", caption).put("guide", guide).put("you", you)
            .put("info", info).put("big", big).put("result", result).put("visual", visual)
        if (pacer != null) {
            o.put("phase", pacer.phase.name).put("phaseLabel", pacer.phase.label)
                .put("level", round(pacer.level, 3))
        }
        state = o.toString()
    }

    /** Onda del respiro degli ultimi [windowSec] secondi, con le fasi e la guida (aggiornata ogni secondo). */
    fun publishTrace(
        t: DoubleArray, s: DoubleArray, cycles: List<Cycle>,
        guideT: DoubleArray? = null, guideL: DoubleArray? = null, windowSec: Double = 40.0
    ) {
        if (t.size < 2) return
        val tEnd = t.last()
        val tStart = tEnd - windowSec
        var a = 0
        while (a < t.size && t[a] < tStart) a++
        val n = t.size - a
        if (n < 2) return
        val vis = s.copyOfRange(a, s.size)
        val lo = quantile(vis, 0.02)
        val hi = quantile(vis, 0.98)
        val span = if (hi > lo) hi - lo else 1.0
        val step = maxOf(1, n / 400)
        val ts = JSONArray()
        val ys = JSONArray()
        var i = a
        while (i < t.size) {
            ts.put(round(t[i] - tStart, 2)); ys.put(round((s[i] - lo) / span, 3)); i += step
        }
        val bands = JSONArray()
        for (cy in cycles) {
            if (cy.end < tStart) continue
            bands.put(JSONArray().put(round(cy.onset - tStart, 2)).put(round(cy.inspEnd - tStart, 2))
                .put(round(cy.expStart - tStart, 2)).put(round(cy.expEnd - tStart, 2))
                .put(round(cy.end - tStart, 2)).put(if (cy.valid) 1 else 0))
        }
        val o = JSONObject().put("win", windowSec).put("t", ts).put("s", ys).put("cycles", bands)
        if (guideT != null && guideL != null && guideT.size > 1) {
            val gt = JSONArray()
            val gl = JSONArray()
            for (k in guideT.indices) {
                if (guideT[k] < tStart || k % 2 != 0) continue
                gt.put(round(guideT[k] - tStart, 2)); gl.put(round(guideL[k], 3))
            }
            o.put("gt", gt).put("gl", gl)
        }
        traceSeq++
        trace = o.put("seq", traceSeq).toString()
    }

    /** Grafico di fine training: guida e respiro minuto per minuto. */
    fun publishResult(minutes: DoubleArray, guide: DoubleArray, you: DoubleArray) {
        val o = JSONObject().put("result", JSONObject()
            .put("x", JSONArray(minutes.map { round(it, 2) }))
            .put("guide", JSONArray(guide.map { round(it, 2) }))
            .put("you", JSONArray(you.map { round(it, 2) })))
        traceSeq++
        trace = o.put("seq", traceSeq).toString()
    }

    private fun round(v: Double, d: Int): Double {
        if (v.isNaN() || v.isInfinite()) return 0.0
        val f = Math.pow(10.0, d.toDouble())
        return Math.round(v * f) / f
    }
}

/**
 * Schermo grande: un piccolo server web sul telefono. Dal browser di un PC, tablet o TV
 * collegati alla stessa rete Wi-Fi si apre http://<indirizzo del telefono>:8080 e si vedono
 * in grande la guida, il proprio respiro e il risultato, senza dover guardare il telefono.
 */
object BigScreen {
    private var server: ServerSocket? = null
    private var assets: AssetManager? = null
    private val pool = Executors.newFixedThreadPool(4)
    var port = 8080
        private set

    val running get() = server != null

    @Synchronized
    fun start(ctx: Context): Boolean {
        if (server != null) return true
        assets = ctx.applicationContext.assets
        for (p in 8080..8090) {
            val s = runCatching {
                ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p)) }
            }.getOrNull() ?: continue
            server = s
            port = p
            Thread({ acceptLoop(s) }, "schermo-grande").apply { isDaemon = true }.start()
            return true
        }
        return false
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    /** Indirizzi da scrivere nel browser (uno per rete: Wi-Fi, hotspot...). */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { "http://${it.hostAddress}:$port" }
    }.getOrDefault(emptyList())

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = runCatching { s.accept() }.getOrNull() ?: break
            pool.execute { runCatching { handle(c) }; runCatching { c.close() } }
        }
    }

    private fun handle(c: Socket) {
        c.soTimeout = 5000
        val inp = BufferedReader(InputStreamReader(c.getInputStream()))
        val first = inp.readLine() ?: return
        while (true) {
            val l = inp.readLine() ?: break
            if (l.isEmpty()) break
        }
        val path = first.split(" ").getOrNull(1)?.substringBefore('?') ?: "/"
        val (type, body) = when (path) {
            "/stato" -> "application/json" to Live.state.toByteArray()
            "/traccia" -> "application/json" to Live.trace.toByteArray()
            "/", "/index.html" -> "text/html; charset=utf-8" to page()
            else -> {
                reply(c, "404 Not Found", "text/plain", "non trovato".toByteArray())
                return
            }
        }
        reply(c, "200 OK", type, body)
    }

    private fun page(): ByteArray = asset("schermo/index.html")

    private fun asset(name: String): ByteArray =
        runCatching { assets!!.open(name).use { it.readBytes() } }.getOrDefault(ByteArray(0))

    private fun reply(c: Socket, status: String, type: String, body: ByteArray) {
        val head = String.format(
            Locale.US,
            "HTTP/1.1 %s\r\nContent-Type: %s\r\nContent-Length: %d\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n",
            status, type, body.size
        )
        val out = c.getOutputStream()
        out.write(head.toByteArray())
        out.write(body)
        out.flush()
    }
}

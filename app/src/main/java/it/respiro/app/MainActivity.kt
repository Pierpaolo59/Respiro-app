package it.respiro.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

class MainActivity : Activity() {
    private lateinit var store: Store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val col = screen()
        // nome dell'app con il simbolo di calma accanto
        col.addView(android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.simbolo)
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(64), dp(64))
            })
            addView(heading("MoveBreath", 38f))
        })
        col.addView(muted("Applicazione di biofeedback respiratorio", 16f))
        col.addView(button("Come funziona", primary = false) { startActivity(Intent(this, HowToActivity::class.java)) })
        col.addView(button("1 · Prova del respiro") { startActivity(Intent(this, AnalysisActivity::class.java)) })
        col.addView(button("2 · Biofeedback") { startActivity(Intent(this, BiofeedbackActivity::class.java)) })
        col.addView(button("3 · I tuoi progressi", primary = false) {
            startActivity(Intent(this, HistoryActivity::class.java))
        })
        col.addView(button("Impostazioni", primary = false) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
    }

    override fun onResume() {
        super.onResume()
        if (store.bigScreen) BigScreen.start(this)
        Live.home()
    }
}

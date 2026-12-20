package br.forma.app

import android.app.Activity
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

class PrivacyActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val t = TextView(this).apply {
            setPadding(48, 96, 48, 48)
            setTextColor(0xFFF2F5EF.toInt())
            textSize = 16f
            text = "Privacidade\n\n" +
                "O FORMA lê somente a contagem de passos do Health Connect para mostrar o total do dia e o histórico recente.\n\n" +
                "Seus treinos, dieta e metas ficam armazenados apenas neste aparelho. A única consulta à internet é a busca de alimentos " +
                "(Open Food Facts), feita quando você toca em Buscar online e que envia só o termo digitado.\n\n" +
                "Você pode revogar o acesso aos passos a qualquer momento no Health Connect."
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF10130F.toInt()); addView(t) })
    }
}

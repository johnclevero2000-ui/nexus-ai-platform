package com.ejemplo.miap1

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val memoria by lazy { getSharedPreferences("datos", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val contador = Contador(memoria.getInt("valor", 0))
        val numero = TextView(this).apply {
            textSize = 64f
            gravity = Gravity.CENTER
            text = contador.valor.toString()
        }
        fun guardar() {
            numero.text = contador.valor.toString()
            memoria.edit().putInt("valor", contador.valor).apply()
        }
        val sumar = Button(this).apply {
            setText(R.string.add)
            setOnClickListener { contador.sumar(); guardar() }
        }
        val reiniciar = Button(this).apply {
            setText(R.string.reset)
            setOnClickListener { contador.reiniciar(); guardar() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(numero)
            addView(sumar)
            addView(reiniciar)
        })
    }
}

package com.ejemplo.miap1

/** La lógica va aparte de la pantalla para poder probarla. */
class Contador(inicial: Int = 0) {
    var valor = inicial
        private set

    fun sumar(): Int {
        valor += 1
        return valor
    }

    fun reiniciar() {
        valor = 0
    }
}

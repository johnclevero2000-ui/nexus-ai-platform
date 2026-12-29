package com.nexus.os.core.agent

/**
 * Recuerda la última captura para no procesar ni enviar dos veces la misma pantalla. Compara huellas perceptuales: un reloj que
 * avanza o un cursor que parpadea no cuentan como pantalla nueva.
 */
class FrameMemo(private val tolerance: Int = 1) {
    private var key: String? = null
    private var hash: LongArray = LongArray(0)
    private var nodes: List<ScreenNode> = emptyList()
    private var imageSent = false

    /** Texto ya leído de una pantalla equivalente, o null si hay que hacer OCR. */
    fun recall(packageName: String, frame: LongArray): List<ScreenNode>? = nodes.takeIf { key == packageName && same(frame) }

    fun remember(packageName: String, frame: LongArray, read: List<ScreenNode>) {
        key = packageName; hash = frame; nodes = read; imageSent = false
    }

    /** Verdadero mientras esta pantalla no se haya enviado. Verla no basta: solo cuenta [markImageSent]. */
    fun imagePending(): Boolean = !imageSent
    fun markImageSent() { imageSent = true }

    fun clear() { key = null; hash = LongArray(0); nodes = emptyList(); imageSent = false }

    private fun same(o: LongArray) = o.size == hash.size && o.indices.sumOf { java.lang.Long.bitCount(o[it] xor hash[it]) } <= tolerance

    companion object {
        const val WIDTH = 33
        const val HEIGHT = 64

        /** Huella por diferencias (dHash) de una miniatura de [WIDTH]×[HEIGHT] en grises: 2048 bits. */
        fun hash(gray: IntArray): LongArray {
            require(gray.size == WIDTH * HEIGHT)
            val out = LongArray((WIDTH - 1) * HEIGHT / 64)
            var bit = 0
            for (y in 0 until HEIGHT) for (x in 0 until WIDTH - 1) {
                // Diferencias mínimas son ruido de compresión, no contenido.
                if (gray[y * WIDTH + x] - gray[y * WIDTH + x + 1] > 6) out[bit / 64] = out[bit / 64] or (1L shl (bit % 64))
                bit++
            }
            return out
        }
    }
}

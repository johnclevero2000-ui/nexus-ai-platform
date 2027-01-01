package com.nexus.os.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.nexus.os.core.agent.Box
import com.nexus.os.core.agent.ScreenNode
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** OCR dentro del teléfono (ML Kit con el modelo incluido en la APK). Ninguna imagen sale de aquí. */
class Ocr {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** [ignore] es la zona del panel de NEXUS, que también aparece en la captura. */
    suspend fun read(bitmap: Bitmap, ignore: Rect? = null): List<ScreenNode> = suspendCancellableCoroutine { c ->
        recognizer.process(InputImage.fromBitmap(if (ignore == null) bitmap else covered(bitmap, ignore), 0))
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { l.text to it } }
                    .filter { (_, b) -> ignore == null || !Rect.intersects(b, ignore) }
                if (c.isActive) c.resume(lines.mapIndexed { i, (t, b) -> ScreenNode(i + 1, "texto", t, Box(b.left, b.top, b.right, b.bottom), clickable = true) })
            }
            .addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    }

    /** Tapa el panel de NEXUS con el color de justo debajo: sus letras y su contraste empeoraban la lectura del resto. */
    private fun covered(bitmap: Bitmap, panel: Rect): Bitmap {
        val x = panel.centerX().coerceIn(0, bitmap.width - 1); val y = (panel.bottom + 6).coerceIn(0, bitmap.height - 1)
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: return bitmap
        Canvas(copy).drawRect(panel, Paint().apply { color = bitmap.getPixel(x, y) })
        return copy
    }
}

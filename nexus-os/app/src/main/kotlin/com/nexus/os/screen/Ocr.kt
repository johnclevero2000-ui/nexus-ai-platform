package com.nexus.os.screen

import android.graphics.Bitmap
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
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { l.text to it } }
                    .filter { (_, b) -> ignore == null || !Rect.intersects(b, ignore) }
                if (c.isActive) c.resume(lines.mapIndexed { i, (t, b) -> ScreenNode(i + 1, "texto", t, Box(b.left, b.top, b.right, b.bottom), clickable = true) })
            }
            .addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    }
}

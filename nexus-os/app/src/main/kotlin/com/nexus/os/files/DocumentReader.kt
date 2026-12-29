package com.nexus.os.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import com.nexus.os.screen.Ocr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Texto de un documento autorizado, siempre dentro del teléfono: los PDF y las imágenes se leen con OCR local. */
class DocumentReader(private val context: Context, private val files: FileStore, private val ocr: Ocr) {
    suspend fun text(file: FileItem): String {
        val text = when (file.name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> pdf(file)
            "jpg", "jpeg", "png", "webp" -> image(file)
            else -> files.readText(file.uri)
        }
        check(text.isNotBlank()) { "No encontré texto en ${file.name}" }
        return text
    }

    private suspend fun image(file: FileItem): String {
        val bitmap = withContext(Dispatchers.IO) {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it, null, size) }
            var sample = 1
            while (maxOf(size.outWidth, size.outHeight) / sample > 3_000) sample *= 2
            context.contentResolver.openInputStream(file.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        } ?: error("No se pudo abrir la imagen")
        return ocr.read(bitmap).joinToString("\n") { it.label }
    }

    private suspend fun pdf(file: FileItem): String = withContext(Dispatchers.IO) {
        val fd = context.contentResolver.openFileDescriptor(file.uri, "r") ?: error("No se pudo abrir el PDF")
        fd.use { d ->
            PdfRenderer(d).use { pdf ->
                val pages = (0 until minOf(pdf.pageCount, MAX_PAGES)).map { i ->
                    val bitmap = pdf.openPage(i).use { p ->
                        val scale = 1_500f / p.width
                        Bitmap.createBitmap(1_500, (p.height * scale).toInt().coerceIn(1, 4_000), Bitmap.Config.ARGB_8888)
                            .apply { eraseColor(Color.WHITE); p.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                    }
                    ocr.read(bitmap).joinToString("\n") { it.label }
                }
                pages.joinToString("\n\n") + if (pdf.pageCount > MAX_PAGES) "\n\n(Leídas $MAX_PAGES de ${pdf.pageCount} páginas)" else ""
            }
        }
    }

    private companion object { const val MAX_PAGES = 8 }
}

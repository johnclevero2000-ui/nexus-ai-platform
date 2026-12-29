package com.nexus.os.research

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import androidx.core.content.FileProvider
import com.nexus.os.core.research.Block
import com.nexus.os.core.research.ReportFormat
import com.nexus.os.data.Report
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date

/** Informe en PDF A4 con texto real, que se puede buscar y copiar. */
class ReportPdf(private val context: Context) {
    /** Archivo temporal que se puede compartir con otra aplicación, solo de lectura. */
    suspend fun share(r: Report): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "informes").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, fileName(r))
        file.outputStream().use { write(r, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    suspend fun save(r: Report, to: Uri) = withContext(Dispatchers.IO) {
        (context.contentResolver.openOutputStream(to, "w") ?: error("No se pudo escribir el archivo")).use { write(r, it) }
    }

    fun write(r: Report, out: OutputStream) {
        val doc = PdfDocument()
        val pen = Pen(doc)
        for (b in ReportFormat.blocks(r.markdown)) when (b) {
            is Block.Heading -> pen.text(b.text, if (b.level == 1) 22f else if (b.level == 2) 15f else 13f, bold = true, before = if (b.level == 1) 0f else 14f, color = if (b.level == 1) INK else BLUE, keep = true)
            is Block.Bullet -> pen.text("•  " + b.text, 11.5f, before = 4f, indent = 12f)
            is Block.Paragraph -> pen.text(b.text, 11.5f, before = 7f)
        }
        pen.text("Fuentes", 15f, bold = true, before = 20f, color = BLUE, keep = true)
        ResearchEngine.sources(r).forEach { pen.text("[${it.number}] ${it.title}\n${it.url}", 9.5f, before = 5f) }
        if (r.notes.isNotBlank()) {
            pen.text("Comprobación automática", 15f, bold = true, before = 20f, color = BLUE, keep = true)
            r.notes.lines().forEach { pen.text("•  $it", 10f, before = 4f, indent = 12f) }
        }
        val how = if (r.model.isEmpty()) "sin IA" else "con el modelo ${r.model}"
        pen.text("Hecho con NEXUS OS $how el ${DateFormat.getDateInstance(DateFormat.LONG).format(Date(r.at))}. Una IA puede equivocarse: comprueba lo importante en las fuentes.", 9f, before = 20f, color = GREY)
        pen.finish()
        doc.writeTo(out)
        doc.close()
    }

    /** Escribe de arriba abajo y pasa de página cuando no cabe la siguiente línea. */
    private class Pen(private val doc: PdfDocument) {
        private var number = 0
        private var page: PdfDocument.Page = next()
        private var y = MARGIN

        private fun next() = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create())

        private fun breakPage() {
            finish()
            page = next()
            y = MARGIN
        }

        fun finish() {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = GREY; textAlign = Paint.Align.CENTER }
            page.canvas.drawText(number.toString(), WIDTH / 2f, HEIGHT - 26f, p)
            doc.finishPage(page)
        }

        fun text(value: String, size: Float, bold: Boolean = false, before: Float = 0f, indent: Float = 0f, color: Int = INK, keep: Boolean = false) {
            val styled = SpannableStringBuilder()
            ReportFormat.inline(value).forEach { (t, strong) ->
                val from = styled.length
                styled.append(t)
                if (strong) styled.setSpan(StyleSpan(Typeface.BOLD), from, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
            val layout = StaticLayout.Builder.obtain(styled, 0, styled.length, paint, (WIDTH - 2 * MARGIN - indent).toInt()).setLineSpacing(0f, 1.25f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (y > MARGIN) y += before
            // Un título no se queda solo al final de la página.
            if (keep && y + layout.height + 40 > BOTTOM) breakPage()
            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line)
                var last = line
                while (last < layout.lineCount && y + layout.getLineBottom(last) - top <= BOTTOM) last++
                if (last == line) { breakPage(); continue }
                val bottom = layout.getLineBottom(last - 1)
                page.canvas.save()
                page.canvas.translate(MARGIN + indent, y - top)
                page.canvas.clipRect(0f, top.toFloat(), layout.width.toFloat(), bottom.toFloat())
                layout.draw(page.canvas)
                page.canvas.restore()
                y += bottom - top
                line = last
                if (line < layout.lineCount) breakPage()
            }
        }
    }

    companion object {
        private const val WIDTH = 595
        private const val HEIGHT = 842
        private const val MARGIN = 50f
        private const val BOTTOM = HEIGHT - 56f
        private val INK = Color.parseColor("#1A2233")
        private val BLUE = Color.parseColor("#1F57C3")
        private val GREY = Color.parseColor("#6B7688")

        fun fileName(r: Report) = "Informe " + r.title.map { if (it.isLetterOrDigit() || it == ' ' || it == '-') it else ' ' }.joinToString("").replace(Regex(" +"), " ").trim().take(60).ifEmpty { "NEXUS" } + ".pdf"
    }
}

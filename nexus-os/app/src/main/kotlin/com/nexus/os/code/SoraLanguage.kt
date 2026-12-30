package com.nexus.os.code

import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import com.nexus.os.core.code.Checker
import com.nexus.os.core.code.Formatter
import com.nexus.os.core.code.Lang
import com.nexus.os.core.code.Lexer
import com.nexus.os.core.code.Problem
import com.nexus.os.core.code.Tok
import com.nexus.os.core.code.Token
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.AsyncIncrementalAnalyzeManager
import io.github.rosemoe.sora.lang.analysis.IncrementalAnalyzeManager
import io.github.rosemoe.sora.lang.completion.CompletionHelper
import io.github.rosemoe.sora.lang.completion.CompletionItemKind
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.format.AsyncFormatter
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandleResult
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler
import io.github.rosemoe.sora.lang.styling.CodeBlock
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.text.TextRange
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.SymbolPairMatch
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * Une el editor (Sora Editor, LGPL 2.1) con el analizador de NEXUS: colores, sangría, cierre de llaves, autocompletado y formato para los 18 lenguajes
 * salen del mismo sitio que el índice y la comprobación de sintaxis.
 */
class NexusLanguage(private val lang: Lang, private val path: String, private val names: () -> Collection<String>) : Language {
    private val lexer = Lexer(lang)

    private val analyzer = object : AsyncIncrementalAnalyzeManager<Int, Token>() {
        override fun getInitialState(): Int = 0
        override fun stateEquals(state: Int, another: Int) = state == another
        override fun tokenizeLine(line: CharSequence, state: Int, lineIndex: Int): IncrementalAnalyzeManager.LineTokenizeResult<Int, Token> {
            // Una línea larguísima (un archivo minificado) no se colorea: bloquearía el editor.
            if (line.length > 5_000) return IncrementalAnalyzeManager.LineTokenizeResult(state, emptyList())
            val r = lexer.line(line, state); return IncrementalAnalyzeManager.LineTokenizeResult(r.state, r.tokens)
        }
        override fun generateSpansForLine(tokens: IncrementalAnalyzeManager.LineTokenizeResult<Int, Token>): List<Span> {
            val out = ArrayList<Span>(); var at = 0; val normal = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)
            for (t in tokens.tokens.orEmpty()) { if (t.start > at) out += SpanFactory.obtain(at, normal); out += SpanFactory.obtain(t.start, STYLES.getValue(t.kind)); at = t.end }
            if (out.isEmpty()) out += SpanFactory.obtain(0, normal) else out += SpanFactory.obtain(at, normal)
            return out
        }
        override fun computeBlocks(text: Content, delegate: CodeBlockAnalyzeDelegate): List<CodeBlock> {
            val out = ArrayList<CodeBlock>(); if (!lang.hasBraces || text.lineCount > 20_000) return out; val open = ArrayDeque<Pair<Int, Int>>(); var i = 0
            while (i < text.lineCount && delegate.isNotCancelled) { getState(i)?.tokens?.forEach { t -> if (t.kind == Tok.BRACKET && t.start < text.getColumnCount(i)) { val c = text.charAt(i, t.start); if (c == '{') open.addLast(i to t.start) else if (c == '}') open.removeLastOrNull()?.let { (l, col) -> if (i > l) out += CodeBlock().apply { startLine = l; startColumn = col; endLine = i; endColumn = t.start } } } }; i++ }
            return out.sortedWith(CodeBlock.COMPARATOR_END)
        }
    }

    override fun getAnalyzeManager(): AnalyzeManager = analyzer
    override fun getInterruptionLevel() = Language.INTERRUPTION_LEVEL_STRONG
    override fun requireAutoComplete(content: ContentReference, position: CharPosition, publisher: CompletionPublisher, extraArguments: Bundle) {
        val prefix = CompletionHelper.computePrefix(content, position) { it.isLetterOrDigit() || it == '_' || it == '$' }; if (prefix.length < 2) return
        val seen = LinkedHashMap<String, String>(); lang.words.forEach { if (it.startsWith(prefix, true)) seen[it] = "palabra de ${lang.label}" }
        names().forEach { if (it.length > prefix.length && it.startsWith(prefix, true)) seen.putIfAbsent(it, "del proyecto") }
        val from = maxOf(0, position.line - 1_500); for (l in from until minOf(content.lineCount, position.line + 1_500)) { WORD.findAll(content.getLine(l)).forEach { if (it.value.length > prefix.length && it.value.startsWith(prefix, true)) seen.putIfAbsent(it.value, "de este archivo") }; if (seen.size > 60) break }
        publisher.addItems(seen.entries.sortedWith(compareBy({ !it.key.startsWith(prefix) }, { it.key.length })).take(40).map { (w, d) -> SimpleCompletionItem(w, d, prefix.length, w).kind(if (d.startsWith("palabra")) CompletionItemKind.Keyword else CompletionItemKind.Identifier) })
    }
    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int {
        val before = content.getLine(line).take(column); val t = before.trimEnd()
        return if (lang == Lang.PYTHON && t.endsWith(":") || lang == Lang.YAML && t.endsWith(":") || t.endsWith("{") || t.endsWith("(") || t.endsWith("[")) lang.indent else 0
    }
    override fun useTab() = lang == Lang.GO
    override fun getFormatter() = object : AsyncFormatter() {
        override fun formatAsync(text: Content, cursorRange: TextRange): TextRange { val old = text.toString(); val new = Formatter.format(path, old); if (new != old) { text.delete(0, text.length); text.insert(0, 0, new) }; val p = text.indexer.getCharPosition(minOf(cursorRange.startIndex, text.length)); return TextRange(p, p) }
        override fun formatRegionAsync(text: Content, rangeToFormat: TextRange, cursorRange: TextRange): TextRange = formatAsync(text, cursorRange)
    }
    override fun getSymbolPairs() = SymbolPairMatch().apply {
        for ((a, b) in listOf("{" to "}", "(" to ")", "[" to "]")) putPair(a, SymbolPairMatch.SymbolPair(a, b))
        if (lang != Lang.MARKDOWN && lang != Lang.TEXT) putPair("\"", SymbolPairMatch.SymbolPair("\"", "\"")); if (lang in setOf(Lang.PYTHON, Lang.JAVASCRIPT, Lang.TYPESCRIPT, Lang.CSS, Lang.DART)) putPair("'", SymbolPairMatch.SymbolPair("'", "'")); if (lang == Lang.JAVASCRIPT || lang == Lang.TYPESCRIPT) putPair("`", SymbolPairMatch.SymbolPair("`", "`"))
    }
    /** Intro entre dos llaves: deja el cursor en una línea nueva, con su sangría. */
    override fun getNewlineHandlers(): Array<NewlineHandler> = arrayOf(object : NewlineHandler {
        private fun around(t: Content, p: CharPosition): Boolean { val l = t.getLineString(p.line); return p.column in 1 until l.length && (l[p.column - 1] to l[p.column]) in setOf('{' to '}', '(' to ')', '[' to ']') }
        override fun matchesRequirement(text: Content, position: CharPosition, style: Styles?) = around(text, position)
        override fun handleNewline(text: Content, position: CharPosition, style: Styles?, tabSize: Int): NewlineHandleResult { val lead = text.getLineString(position.line).takeWhile { it == ' ' || it == '\t' }; val end = "\n$lead"; return NewlineHandleResult("\n$lead" + (if (useTab()) "\t" else " ".repeat(lang.indent)) + end, end.length) }
    })
    override fun destroy() = analyzer.destroy()

    companion object {
        private val WORD = Regex("[\\p{L}_$][\\p{L}\\d_$]{2,}")
        private val STYLES = Tok.entries.associateWith { k -> when (k) {
            Tok.PLAIN -> TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL); Tok.KEYWORD -> TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false); Tok.TYPE -> TextStyle.makeStyle(EditorColorScheme.IDENTIFIER_NAME); Tok.STRING -> TextStyle.makeStyle(EditorColorScheme.LITERAL, true); Tok.NUMBER -> TextStyle.makeStyle(EditorColorScheme.IDENTIFIER_VAR)
            Tok.COMMENT -> TextStyle.makeStyle(EditorColorScheme.COMMENT, 0, false, true, false, true); Tok.FUNCTION -> TextStyle.makeStyle(EditorColorScheme.FUNCTION_NAME); Tok.ANNOTATION -> TextStyle.makeStyle(EditorColorScheme.ANNOTATION); Tok.TAG -> TextStyle.makeStyle(EditorColorScheme.HTML_TAG); Tok.ATTRIBUTE -> TextStyle.makeStyle(EditorColorScheme.ATTRIBUTE_NAME)
            Tok.OPERATOR, Tok.BRACKET -> TextStyle.makeStyle(EditorColorScheme.OPERATOR); Tok.VARIABLE -> TextStyle.makeStyle(EditorColorScheme.IDENTIFIER_VAR); Tok.HEADING -> TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false) } }

        fun diagnostics(text: String, problems: List<Problem>): DiagnosticsContainer { val c = DiagnosticsContainer(); val starts = ArrayList<Int>().apply { add(0); text.forEachIndexed { i, x -> if (x == '\n') add(i + 1) } }
            problems.forEachIndexed { i, p -> val a = starts.getOrNull(p.line - 1) ?: return@forEachIndexed; val end = text.indexOf('\n', a).let { if (it < 0) text.length else it }; if (end > a) c.addDiagnostic(DiagnosticRegion(a, end, if (p.error) DiagnosticRegion.SEVERITY_ERROR else DiagnosticRegion.SEVERITY_WARNING, i.toLong(), DiagnosticDetail(p.message))) }; return c }
        fun check(path: String, text: String) = Checker.check(path, text)

        fun editor(context: Context): CodeEditor = CodeEditor(context).apply { colorScheme = NexusScheme(); typefaceText = Typeface.MONOSPACE; typefaceLineNumber = Typeface.MONOSPACE; isLineNumberEnabled = true; setPinLineNumber(true); tabWidth = 4; props.symbolPairAutoCompletion = true; props.autoIndent = true; props.useICULibToSelectWords = false }
    }
}

/** Los colores de NEXUS OS. */
class NexusScheme : EditorColorScheme(true) {
    override fun applyDefault() {
        super.applyDefault()
        fun c(id: Int, v: Long) = setColor(id, v.toInt())
        c(WHOLE_BACKGROUND, 0xFF05080F); c(LINE_NUMBER_BACKGROUND, 0xFF05080F); c(LINE_NUMBER, 0xFF4B5D82); c(LINE_NUMBER_CURRENT, 0xFF1FE5D0); c(LINE_DIVIDER, 0xFF14203A); c(CURRENT_LINE, 0xFF0C1424); c(TEXT_NORMAL, 0xFFEAF1FF); c(SELECTION_INSERT, 0xFF1FE5D0); c(SELECTION_HANDLE, 0xFF1FE5D0); c(SELECTED_TEXT_BACKGROUND, 0xFF1D3F7A)
        c(KEYWORD, 0xFF5AA2FF); c(COMMENT, 0xFF6F82A8); c(LITERAL, 0xFF9BE58A); c(IDENTIFIER_VAR, 0xFFFFC66D); c(IDENTIFIER_NAME, 0xFF1FE5D0); c(FUNCTION_NAME, 0xFFD6C4FF); c(ANNOTATION, 0xFFFF9E64); c(HTML_TAG, 0xFF5AA2FF); c(ATTRIBUTE_NAME, 0xFFFFC66D); c(ATTRIBUTE_VALUE, 0xFF9BE58A); c(OPERATOR, 0xFFA9B8D3)
        c(BLOCK_LINE, 0xFF1E2C49); c(BLOCK_LINE_CURRENT, 0xFF2F7BFF); c(SCROLL_BAR_THUMB, 0xFF34466B); c(SCROLL_BAR_THUMB_PRESSED, 0xFF2F7BFF); c(MATCHED_TEXT_BACKGROUND, 0xFF4A3B12); c(COMPLETION_WND_BACKGROUND, 0xFF14203A); c(COMPLETION_WND_CORNER, 0xFF34466B); c(COMPLETION_WND_TEXT_PRIMARY, 0xFFEAF1FF); c(COMPLETION_WND_TEXT_SECONDARY, 0xFFA9B8D3); c(COMPLETION_WND_ITEM_CURRENT, 0xFF1D3F7A)
        c(HIGHLIGHTED_DELIMITERS_FOREGROUND, 0xFF1FE5D0); c(HIGHLIGHTED_DELIMITERS_BACKGROUND, 0xFF0B3A44); c(PROBLEM_ERROR, 0xFFFF6B7E); c(PROBLEM_WARNING, 0xFFFFC66D); c(DIAGNOSTIC_TOOLTIP_BACKGROUND, 0xFF14203A); c(DIAGNOSTIC_TOOLTIP_BRIEF_MSG, 0xFFEAF1FF); c(DIAGNOSTIC_TOOLTIP_DETAILED_MSG, 0xFFA9B8D3); c(TEXT_ACTION_WINDOW_BACKGROUND, 0xFF14203A); c(TEXT_ACTION_WINDOW_ICON_COLOR, 0xFFEAF1FF); c(LINE_NUMBER_PANEL, 0xFF14203A); c(LINE_NUMBER_PANEL_TEXT, 0xFFEAF1FF)
    }
}

package com.verbatim.recorder.export

import com.verbatim.recorder.S
import com.verbatim.recorder.R
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.verbatim.recorder.data.Library
import com.verbatim.recorder.data.Recording
import com.verbatim.recorder.ui.formatDateTime
import com.verbatim.recorder.ui.formatDuration
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportKind(private val labelRes: Int, val ext: String, val mime: String) {
    PDF(R.string.export_pdf, "pdf", "application/pdf"),
    DOCX(R.string.export_docx, "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    TXT(R.string.export_txt, "txt", "text/plain"),
    MD(R.string.export_md, "md", "text/markdown"),
    SRT(R.string.export_srt, "srt", "application/x-subrip");

    val label: String get() = S(labelRes)
}

/** Turns a recording's notes, summary, bookmarks and transcript into shareable documents. */
object Exporter {

    private sealed interface Block {
        data class Title(val text: String) : Block
        data class Meta(val text: String) : Block
        data class Heading(val text: String) : Block
        data class Para(val text: String, val label: String? = null) : Block
        data class Bullet(val text: String) : Block
    }

    private fun blocks(r: Recording): List<Block> {
        val b = mutableListOf<Block>()
        b += Block.Title(r.title)
        b += Block.Meta(listOf(formatDateTime(r.createdAt), formatDuration(r.durationMs), r.folder.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · "))
        if (r.tags.isNotEmpty()) b += Block.Meta(r.tags.joinToString("  ") { "#$it" })
        if (r.summary.isNotEmpty()) { b += Block.Heading(S(R.string.summary)); r.summary.forEach { b += Block.Bullet(it) } }
        if (r.actionItems.isNotEmpty()) { b += Block.Heading(S(R.string.action_items)); r.actionItems.forEach { b += Block.Bullet("☐ $it") } }
        if (r.notes.isNotBlank()) { b += Block.Heading(S(R.string.notes)); r.notes.split("\n").filter { it.isNotBlank() }.forEach { b += Block.Para(it) } }
        if (r.bookmarks.isNotEmpty()) { b += Block.Heading(S(R.string.bookmarks)); r.bookmarks.forEachIndexed { i, m -> b += Block.Bullet("${formatDuration(m.ms)}  ${m.label.ifBlank { "Bookmark ${i + 1}" }}") } }
        if (r.segments.isNotEmpty()) {
            b += Block.Heading(S(R.string.transcript))
            r.segments.forEach { s ->
                val who = if (s.speaker >= 0) r.speakerName(s.speaker) else null
                b += Block.Para(s.text, label = "[${formatDuration(s.startMs)}]" + (who?.let { " $it:" } ?: ""))
            }
        } else if (!r.transcript.isNullOrBlank()) {
            b += Block.Heading(S(R.string.transcript))
            r.transcript.split("\n").filter { it.isNotBlank() }.forEach { b += Block.Para(it) }
        }
        return b
    }

    fun export(r: Recording, kind: ExportKind, dir: File): File {
        val out = File(dir, Library.safeName(r.title) + "." + kind.ext)
        when (kind) {
            ExportKind.TXT -> out.writeText(text(r, markdown = false))
            ExportKind.MD -> out.writeText(text(r, markdown = true))
            ExportKind.SRT -> out.writeText(srt(r))
            ExportKind.PDF -> pdf(r, out)
            ExportKind.DOCX -> docx(r, out)
        }
        return out
    }

    fun text(r: Recording, markdown: Boolean): String = buildString {
        for (b in blocks(r)) when (b) {
            is Block.Title -> appendLine(if (markdown) "# ${b.text}" else b.text.uppercase()).appendLine()
            is Block.Meta -> appendLine(if (markdown) "_${b.text}_" else b.text)
            is Block.Heading -> appendLine().appendLine(if (markdown) "## ${b.text}" else b.text).also { if (!markdown) appendLine("-".repeat(b.text.length)) }
            is Block.Bullet -> appendLine("- ${b.text}")
            is Block.Para -> appendLine((b.label?.let { if (markdown) "**$it** " else "$it " } ?: "") + b.text).also { if (markdown) appendLine() }
        }
    }.trim() + "\n"

    fun srt(r: Recording): String {
        if (r.segments.isEmpty()) throw IllegalStateException(S(R.string.transcribe_the_recording_first_to_export))
        fun ts(ms: Long) = "%02d:%02d:%02d,%03d".format(java.util.Locale.ROOT, ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
        return r.segments.mapIndexed { i, s ->
            val who = if (s.speaker >= 0) "${r.speakerName(s.speaker)}: " else ""
            "${i + 1}\n${ts(s.startMs)} --> ${ts(maxOf(s.endMs, s.startMs + 800))}\n$who${s.text}\n"
        }.joinToString("\n")
    }

    // --- PDF ----------------------------------------------------------------------------

    private fun pdf(r: Recording, out: File) {
        val pageW = 595
        val pageH = 842
        val margin = 54
        val width = pageW - 2 * margin
        val doc = PdfDocument()
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f

        fun paint(size: Float, bold: Boolean = false, color: Int = Color.rgb(30, 32, 38)) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            y = margin.toFloat()
            val footer = paint(8f, color = Color.GRAY)
            page!!.canvas.drawText("Verbatim · ${r.title.take(60)} · $pageNo", margin.toFloat(), (pageH - 28).toFloat(), footer)
        }

        fun draw(text: String, p: TextPaint, indent: Int = 0, spaceBefore: Float = 0f, spaceAfter: Float = 4f) {
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, p, width - indent)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.15f)
                .build()
            y += spaceBefore
            for (line in 0 until layout.lineCount) {
                val h = (layout.getLineBottom(line) - layout.getLineTop(line)).toFloat()
                if (page == null || y + h > pageH - margin - 10) newPage()
                val c = page!!.canvas
                c.save()
                c.translate((margin + indent).toFloat(), y - layout.getLineTop(line))
                c.clipRect(0f, layout.getLineTop(line).toFloat(), (width - indent).toFloat(), layout.getLineBottom(line).toFloat())
                layout.draw(c)
                c.restore()
                y += h
            }
            y += spaceAfter
        }

        newPage()
        val accent = Color.rgb(220, 70, 76)
        for (b in blocks(r)) when (b) {
            is Block.Title -> draw(b.text, paint(20f, bold = true), spaceAfter = 6f)
            is Block.Meta -> draw(b.text, paint(9.5f, color = Color.GRAY), spaceAfter = 2f)
            is Block.Heading -> draw(b.text.uppercase(), paint(10f, bold = true, color = accent), spaceBefore = 16f, spaceAfter = 6f)
            is Block.Bullet -> draw("•  ${b.text}", paint(10.5f), indent = 6)
            is Block.Para -> draw((b.label?.let { "$it  " } ?: "") + b.text, paint(10.5f), spaceAfter = 6f)
        }
        page?.let { doc.finishPage(it) }
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
    }

    // --- DOCX (minimal Office Open XML, opens in Word, Google Docs, Pages) ---------------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun run(text: String, bold: Boolean = false, size: Int = 22, color: String? = null): String {
        val props = buildString {
            if (bold) append("<w:b/>")
            color?.let { append("<w:color w:val=\"$it\"/>") }
            append("<w:sz w:val=\"$size\"/>")
        }
        return "<w:r><w:rPr>$props</w:rPr><w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r>"
    }

    private fun para(vararg runs: String, spaceAfter: Int = 120, indent: Int = 0) =
        "<w:p><w:pPr><w:spacing w:after=\"$spaceAfter\"/>${if (indent > 0) "<w:ind w:left=\"$indent\"/>" else ""}</w:pPr>${runs.joinToString("")}</w:p>"

    private fun docx(r: Recording, out: File) {
        val body = StringBuilder()
        for (b in blocks(r)) body.append(
            when (b) {
                is Block.Title -> para(run(b.text, bold = true, size = 40), spaceAfter = 80)
                is Block.Meta -> para(run(b.text, size = 18, color = "808080"), spaceAfter = 40)
                is Block.Heading -> para(run(b.text.uppercase(), bold = true, size = 20, color = "DC464C"), spaceAfter = 100)
                is Block.Bullet -> para(run("•  " + b.text), indent = 240)
                is Block.Para -> if (b.label != null) para(run(b.label + "  ", bold = true, color = "606060"), run(b.text)) else para(run(b.text))
            }
        )
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>"""
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        ZipOutputStream(FileOutputStream(out)).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("word/document.xml", document)
        }
    }
}

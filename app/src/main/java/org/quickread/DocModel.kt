package org.quickread

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/** One piece of text with its formatting. Colours are "RRGGBB" strings. */
class Run(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val sizePt: Float = 0f,
    val color: String? = null,
    val highlight: String? = null,
    val sup: Int = 0
)

sealed class Inline {
    class T(val run: Run) : Inline()
    class Img(val file: File, val wPx: Int, val hPx: Int) : Inline()
    object Br : Inline()
}

sealed class Block

class Para(
    val items: List<Inline>,
    val align: String? = null,
    val heading: Int = 0,
    val listLevel: Int = -1,
    val ordered: Boolean = false,
    val listId: Int = 0,
    val indentPt: Float = 0f,
    val pageBreak: Boolean = false
) : Block()

class Cell(
    val blocks: List<Block>,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val bg: String? = null
)

class TableBlock(val rows: List<List<Cell>>) : Block()

/** Common model produced by the DOCX, ODT and RTF readers. Rendered to HTML (viewer) or PDF (tool). */
class DocModel(val blocks: List<Block>)

// ------------------------------------------------------------------ XML helpers

fun parseDom(stream: InputStream): Document {
    val f = DocumentBuilderFactory.newInstance()
    f.isNamespaceAware = false
    f.isValidating = false
    try {
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    } catch (_: Exception) {
    }
    return stream.use { f.newDocumentBuilder().parse(it) }
}

fun Element.elems(): List<Element> {
    val out = ArrayList<Element>()
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element) out.add(n)
        n = n.nextSibling
    }
    return out
}

fun Element.first(name: String): Element? {
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element && n.tagName == name) return n
        n = n.nextSibling
    }
    return null
}

fun Element.all(name: String): List<Element> = elems().filter { it.tagName == name }

fun Element.attr(name: String): String? = if (hasAttribute(name)) getAttribute(name) else null

fun Element.deep(name: String): List<Element> {
    val nl = getElementsByTagName(name)
    val out = ArrayList<Element>(nl.length)
    for (i in 0 until nl.length) {
        val n = nl.item(i)
        if (n is Element) out.add(n)
    }
    return out
}

fun escHtml(s: String): String {
    val sb = StringBuilder(s.length + 16)
    for (ch in s) {
        when (ch) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            '\u0000', '\u0001', '\u0002', '\u0003', '\u0004', '\u0005', '\u0006', '\u0007', '\u0008',
            '\u000B', '\u000C', '\u000E', '\u000F' -> {}
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

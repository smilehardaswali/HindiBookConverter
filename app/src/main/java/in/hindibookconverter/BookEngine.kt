package `in`.hindibookconverter

import android.content.ContentResolver
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ConvertedPage(val number: Int, val fontNames: List<String>, val detectedFont: String, val raw: String, val unicode: String, val warning: String?)
data class ConvertedBook(val title: String, val pages: List<ConvertedPage>) {
    val text: String get() = pages.joinToString("\n\n") { it.unicode }
    val rawText: String get() = pages.joinToString("\n\n") { it.raw }
    val warnings: List<String> get() = pages.filter { it.warning != null }.map { "Page ${it.number}: ${it.warning}" }
    val convertedPages: Int get() = pages.count { it.detectedFont != "Unicode / unchanged" && it.unicode != it.raw }
}

class BookEngine(private val resolver: ContentResolver, private val context: android.content.Context) {
    private val kruti by lazy { loadMap("krutidev.json") }
    private val chanakya by lazy { loadMap("chanakya.json") }
    private val walkman by lazy { loadMap("walkman.json") }

    private fun loadMap(name: String): Map<String, String> {
        val json = JSONObject(context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() })
        val map = linkedMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = json.getString(key)
        }
        return map
    }

    fun convertPdf(uri: Uri, requestedMode: String, onProgress: (Int, Int) -> Unit = { _, _ -> }): ConvertedBook {
        PDFBoxResourceLoader.init(context)
        resolver.openInputStream(uri)?.use { input ->
            PDDocument.load(input).use { document ->
                val pages = mutableListOf<ConvertedPage>()
                for (index in 0 until document.numberOfPages) {
                    val page = document.getPage(index)
                    val names = linkedSetOf<String>()
                    val resources = page.resources
                    if (resources != null) {
                        for (fontKey in resources.fontNames) {
                            val font = try { resources.getFont(fontKey) } catch (_: Exception) { null }
                            names.add((font?.name ?: fontKey.name).substringAfterLast("+"))
                        }
                    }
                    val stripper = PDFTextStripper()
                    stripper.startPage = index + 1
                    stripper.endPage = index + 1
                    stripper.sortByPosition = true
                    val raw = stripper.getText(document).trimEnd()
                    val font = detectFont(names, requestedMode)
                    val unicode = when (font) {
                        "Kruti Dev 010/020" -> convertLegacy(raw, kruti)
                        "Walkman Chanakya" -> convertLegacy(raw, kruti + walkman)
                        "Chanakya (partial)" -> convertLegacy(raw, chanakya, reorderI = false)
                        else -> raw
                    }
                    val warning = when {
                        raw.isBlank() -> "No selectable text found on this page; it may be scanned."
                        font == "Unicode / unchanged" && names.any { it.contains("DevLys", true) } -> "DevLys font found, but a validated mapping is not bundled."
                        font == "Unicode / unchanged" && names.any { it.contains("Chanakya", true) } -> "Chanakya font found but was not automatically selected."
                        names.count { isLegacyName(it) } > 1 -> "Multiple legacy fonts occur on this page. Page-level conversion may not correctly separate mixed-font text."
                        font == "Unicode / unchanged" && raw.any { it.code in 0x20..0x7e } && raw.count { it.code in 0x0900..0x097f } < 4 -> "No supported legacy font confidently identified; text kept unchanged."
                        else -> null
                    }
                    pages.add(ConvertedPage(index + 1, names.toList(), font, raw, unicode, warning))\n                    onProgress(index + 1, document.numberOfPages)
                }
                val title = document.documentInformation.title?.takeIf { it.isNotBlank() } ?: "Converted Hindi Book"
                return ConvertedBook(title, pages)
            }
        }
        error("Cannot open selected PDF")
    }

    private fun isLegacyName(name: String) = listOf("KrutiDev", "Walkman", "Chanakya", "DevLys").any { name.contains(it, true) }

    private fun detectFont(names: Set<String>, mode: String): String {
        if (mode != "Auto detect") return mode
        return when {
            names.any { it.contains("WalkmanChanakya", true) } -> "Walkman Chanakya"
            names.any { it.contains("KrutiDev010", true) || it.contains("KrutiDev020", true) } -> "Kruti Dev 010/020"
            names.any { it.contains("Chanakya", true) } -> "Chanakya (partial)"
            else -> "Unicode / unchanged"
        }
    }

    private fun convertLegacy(input: String, mapping: Map<String, String>, reorderI: Boolean = true): String {
        if (input.isEmpty()) return input
        val keys = mapping.keys.sortedByDescending { it.length }
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch.code in 0x0900..0x097f) {
                out.append(ch); i++; continue
            }
            val match = keys.firstOrNull { i + it.length <= input.length && input.regionMatches(i, it, 0, it.length) }
            if (match != null) {
                out.append(mapping[match])
                i += match.length
            } else {
                out.append(ch); i++
            }
        }
        var result = out.toString()
        if (reorderI) {
            // Move pre-base ि behind the following consonant cluster.
            val pattern = Regex("ि((?:[क-ह]्)*[क-ह])")
            result = pattern.replace(result) { m -> m.groupValues[1] + "ि" }
        }
        return result
    }

    fun writeTxt(book: ConvertedBook, out: OutputStream) {
        out.write(book.text.toByteArray(Charsets.UTF_8))
    }

    fun writeHtml(book: ConvertedBook, out: OutputStream) {
        val body = book.pages.joinToString("\n") { "<section><h2>Page ${it.number}</h2><pre>${html(it.unicode)}</pre></section>" }
        val doc = "<!doctype html><html lang=\"hi\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${html(book.title)}</title><style>body{font-family:serif;line-height:1.8;max-width:900px;margin:2rem auto;padding:0 1rem}pre{white-space:pre-wrap;font-family:inherit}</style></head><body><h1>${html(book.title)}</h1>$body</body></html>"
        out.write(doc.toByteArray(Charsets.UTF_8))
    }

    fun writeDocx(book: ConvertedBook, out: OutputStream) {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>".toByteArray())
            zip.closeEntry()
            val paragraphs = book.pages.joinToString("") { p ->
                "<w:p><w:pPr><w:keepNext/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>Page ${p.number}</w:t></w:r></w:p>" +
                p.unicode.split("\n").joinToString("") { line -> "<w:p><w:r><w:t xml:space=\"preserve\">${xml(line)}</w:t></w:r></w:p>" }
            }
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$paragraphs<w:sectPr/></w:body></w:document>").toByteArray())
            zip.closeEntry()
        }
        out.write(bytes.toByteArray())
    }

    fun writeEpub(book: ConvertedBook, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            val mimeBytes = "application/epub+zip".toByteArray()
            val mimeEntry = ZipEntry("mimetype")
            mimeEntry.method = java.util.zip.ZipEntry.STORED
            mimeEntry.size = mimeBytes.size.toLong()
            val crc = java.util.zip.CRC32().apply { update(mimeBytes) }
            mimeEntry.crc = crc.value
            zip.putNextEntry(mimeEntry)
            zip.write(mimeBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("META-INF/container.xml"))
            zip.write("<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("OEBPS/content.opf"))
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"bookid\">hbc-converted-book</dc:identifier><dc:title>${xml(book.title)}</dc:title><dc:language>hi</dc:language></metadata><manifest><item id=\"chapter\" href=\"chapter.xhtml\" media-type=\"application/xhtml+xml\"/></manifest><spine><itemref idref=\"chapter\"/></spine></package>").toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("OEBPS/chapter.xhtml"))
            val chapters = book.pages.joinToString("") { "<h2>Page ${it.number}</h2><pre>${xml(it.unicode)}</pre>" }
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"hi\"><head><title>${xml(book.title)}</title></head><body><h1>${xml(book.title)}</h1>$chapters</body></html>").toByteArray())
            zip.closeEntry()
        }
    }

    private fun html(s: String) = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
    private fun xml(s: String) = html(s).replace("'","&apos;")
}

package `in`.hindibookconverter

import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.cos.COSName

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ConverterHome(
                        getFileName = { uri -> queryDisplayName(uri) },
                        getPdfPageCount = { uri -> countPdfPages(uri) },
                        extractPdfText = { uri -> extractPdfText(uri) },
                        analyzePdfFonts = { uri -> analyzePdfFonts(uri) },
                        saveText = { uri, value -> contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(value) } ?: error("Cannot create output file") },
                        convertBook = { uri, mode, onProgress -> BookEngine(contentResolver, applicationContext).convertPdf(uri, mode, onProgress) },
                        exportBook = { uri, book, format ->
                            val output = contentResolver.openOutputStream(uri) ?: error("Cannot create output file")
                            output.use { stream ->
                                val engine = BookEngine(contentResolver, applicationContext)
                                when (format) {
                                    "TXT" -> engine.writeTxt(book, stream)
                                    "HTML" -> engine.writeHtml(book, stream)
                                    "DOCX" -> engine.writeDocx(book, stream)
                                    "EPUB" -> engine.writeEpub(book, stream)
                                }
                            }
                        }
                    )
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        var result = uri.lastPathSegment ?: "Selected PDF"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) result = cursor.getString(index) ?: result
            }
        }
        return result
    }

    private fun extractPdfText(uri: Uri): String {
        PDFBoxResourceLoader.init(applicationContext)
        contentResolver.openInputStream(uri)?.use { input ->
            PDDocument.load(input).use { document ->
                val stripper = PDFTextStripper()
                stripper.sortByPosition = true
                stripper.lineSeparator = "\n"
                stripper.pageStart = "\n\n--- PAGE START ---\n"
                stripper.pageEnd = "\n"
                return stripper.getText(document)
            }
        }
        error("Cannot read PDF text")
    }

    private fun analyzePdfFonts(uri: Uri): String {
        PDFBoxResourceLoader.init(applicationContext)
        contentResolver.openInputStream(uri)?.use { input ->
            PDDocument.load(input).use { document ->
                val counts = linkedMapOf<String, Int>()
                var pagesWithFonts = 0
                for (page in document.pages) {
                    val resources = page.resources ?: continue
                    val pageFonts = linkedSetOf<String>()
                    for (fontKey in resources.fontNames) {
                        val font = try { resources.getFont(fontKey) } catch (_: Exception) { null }
                        val fontName = font?.name ?: fontKey.name
                        pageFonts.add(fontName)
                    }
                    for (fontName in pageFonts) counts[fontName] = (counts[fontName] ?: 0) + 1
                    if (pageFonts.isNotEmpty()) pagesWithFonts++
                }
                val textStripper = PDFTextStripper()
                val extracted = textStripper.getText(document)
                val report = StringBuilder()
                report.append("PDF FONT ANALYSIS\n")
                report.append("Total pages: ").append(document.numberOfPages).append("\n")
                report.append("Pages with font resources: ").append(pagesWithFonts).append("\n")
                report.append("Extracted text characters: ").append(extracted.length).append("\n\n")
                report.append("FONT NAME | PAGES REFERENCING FONT\n")
                for ((name, count) in counts.toSortedMap()) report.append(name).append(" | ").append(count).append("\n")
                report.append("\nNOTE: These are page resource counts, not exact character usage. A font may be present on a page without being used for Hindi text. The report identifies candidate fonts; it does not prove a conversion mapping.\n")
                return report.toString()
            }
        }
        error("Cannot read PDF")
    }
    private fun countPdfPages(uri: Uri): Int {
        val descriptor: ParcelFileDescriptor =
            contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open this PDF")
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer -> return renderer.pageCount }
        }
    }
}

@Composable
private fun ConverterHome(
    getFileName: (Uri) -> String,
    getPdfPageCount: (Uri) -> Int,
    extractPdfText: (Uri) -> String,
    analyzePdfFonts: (Uri) -> String,
    saveText: (Uri, String) -> Unit,
    convertBook: (Uri, String, (Int, Int) -> Unit) -> ConvertedBook,
    exportBook: (Uri, ConvertedBook, String) -> Unit
) {
    var selectedName by remember { mutableStateOf<String?>(null) }
    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var extractedText by remember { mutableStateOf("") }
    var fontReport by remember { mutableStateOf("") }
    var convertedBook by remember { mutableStateOf<ConvertedBook?>(null) }
    var selectedMode by remember { mutableStateOf("Auto detect") }
    var modeExpanded by remember { mutableStateOf(false) }
    var pageCount by remember { mutableStateOf<Int?>(null) }
    var status by remember { mutableStateOf("Choose a PDF book or enter Kruti Dev text below.") }
    var busy by remember { mutableStateOf(false) }\n    var conversionProgress by remember { mutableFloatStateOf(0f) }\n    var progressLabel by remember { mutableStateOf("") }
    var sourceText by remember { mutableStateOf("") }
    var convertedText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val txtExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> uri?.let { target -> convertedBook?.let { book -> scope.launch { try { withContext(Dispatchers.IO) { exportBook(target, book, "TXT") }; status = "TXT exported." } catch (e: Exception) { status = "Export failed: " + (e.message ?: "unknown error") } } } } }
    val htmlExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri -> uri?.let { target -> convertedBook?.let { book -> scope.launch { try { withContext(Dispatchers.IO) { exportBook(target, book, "HTML") }; status = "HTML exported." } catch (e: Exception) { status = "Export failed: " + (e.message ?: "unknown error") } } } } }
    val docxExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) { uri -> uri?.let { target -> convertedBook?.let { book -> scope.launch { try { withContext(Dispatchers.IO) { exportBook(target, book, "DOCX") }; status = "DOCX exported." } catch (e: Exception) { status = "Export failed: " + (e.message ?: "unknown error") } } } } }
    val epubExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/epub+zip")) { uri -> uri?.let { target -> convertedBook?.let { book -> scope.launch { try { withContext(Dispatchers.IO) { exportBook(target, book, "EPUB") }; status = "EPUB exported." } catch (e: Exception) { status = "Export failed: " + (e.message ?: "unknown error") } } } } }
    val saveReportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try { withContext(Dispatchers.IO) { saveText(uri, fontReport) }; status = "Font report saved." }
            catch (e: Exception) { status = "Report save failed: " + (e.message ?: "unknown error") }
        }
    }
    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try { withContext(Dispatchers.IO) { saveText(uri, extractedText) }; status = "Text file saved successfully." }
            catch (e: Exception) { status = "Save failed: " + (e.message ?: "unknown error") }
        }
    }
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            selectedUri = uri
            extractedText = ""
            busy = true
            selectedName = null
            pageCount = null
            status = "Reading PDF information…"
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        getFileName(uri) to getPdfPageCount(uri)
                    }
                    selectedName = result.first
                    pageCount = result.second
                    status = "PDF opened. Page count verified. Tap Extract PDF Text to read selectable text."
                } catch (e: Exception) {
                    status = "Could not read this PDF: ${e.message ?: "unknown error"}"
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Text("Hindi Book Converter", style = MaterialTheme.typography.headlineMedium)
        Text("Version 2.0.0 • Offline", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(6.dp))
        Text("Offline • Native Android app")
        Spacer(Modifier.height(18.dp))
        Button(onClick = { picker.launch(arrayOf("application/pdf")) }, enabled = !busy) {
            Text(if (busy) "Please wait…" else "Select PDF")
        }
        Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                Text("Selected document", style = MaterialTheme.typography.titleMedium)
                Text(selectedName ?: "No PDF selected")
                pageCount?.let { Text("Pages: $it") }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)\n        if (busy && selectedName != null) {\n            Spacer(Modifier.height(8.dp))\n            LinearProgressIndicator(progress = { conversionProgress }, modifier = Modifier.fillMaxWidth())\n            Text(progressLabel, style = MaterialTheme.typography.bodySmall)\n        }
        if (selectedName != null) {
            Text("Whole-book conversion", style = MaterialTheme.typography.titleLarge)
            Text("Auto mode uses font names referenced by each page. Mixed-font pages are flagged for review.")
            Box {
                OutlinedButton(onClick = { modeExpanded = true }, enabled = !busy) { Text("Font mode: " + selectedMode) }
                DropdownMenu(expanded = modeExpanded, onDismissRequest = { modeExpanded = false }) {
                    listOf("Auto detect", "Kruti Dev 010/020", "Walkman Chanakya", "Chanakya (partial)", "Unicode / unchanged").forEach { option ->
                        DropdownMenuItem(text = { Text(option) }, onClick = { selectedMode = option; modeExpanded = false })
                    }
                }
            }
            Button(onClick = {
                busy = true
                status = "Converting every PDF page…"
                scope.launch {
                    try {
                        val uri = selectedUri ?: error("Select a PDF first")
                        convertedBook = withContext(Dispatchers.IO) { convertBook(uri, selectedMode) { page, total ->\n                            scope.launch(Dispatchers.Main) {\n                                conversionProgress = page.toFloat() / total.coerceAtLeast(1)\n                                progressLabel = "Page $page of $total"\n                            }\n                        } }\n                        conversionProgress = 1f\n                        progressLabel = "Conversion complete"
                        val book = convertedBook!!
                        status = "Finished: " + book.pages.size + " pages; " + book.convertedPages + " pages changed; " + book.warnings.size + " warnings."
                    } catch (e: Exception) { status = "Conversion failed: " + (e.message ?: "unknown error") }
                    finally { busy = false }
                }
            }, enabled = !busy) { Text("Convert Complete Book") }
            if (convertedBook != null) {
                val book = convertedBook!!
                Text("Converted " + book.pages.size + " pages • " + book.convertedPages + " pages changed • " + book.warnings.size + " warnings")
                Text("Export converted book", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { txtExport.launch("converted_book.txt") }) { Text("TXT") }
                    Button(onClick = { htmlExport.launch("converted_book.html") }) { Text("HTML") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { docxExport.launch("converted_book.docx") }) { Text("DOCX") }
                    Button(onClick = { epubExport.launch("converted_book.epub") }) { Text("EPUB") }
                }
                if (book.warnings.isNotEmpty()) {
                    OutlinedTextField(value = book.warnings.joinToString("\n"), onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), minLines = 4, label = { Text("Review warnings") })
                }
                OutlinedTextField(value = book.text.take(15000), onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), minLines = 8, label = { Text("Unicode preview — first 15,000 characters") })
            }
            Button(onClick = {
                busy = true
                status = "Inspecting PDF font resources…"
                scope.launch {
                    try {
                        val uri = selectedUri ?: error("Select a PDF first")
                        fontReport = withContext(Dispatchers.IO) { analyzePdfFonts(uri) }
                        status = "Font analysis complete. Save the report and share it for mapping validation."
                    } catch (e: Exception) { status = "Font analysis failed: " + (e.message ?: "unknown error") }
                    finally { busy = false }
                }
            }, enabled = !busy) { Text("Analyze PDF Fonts") }
            Button(onClick = {
                busy = true
                status = "Extracting selectable PDF text…"
                scope.launch {
                    try {
                        val uri = selectedUri ?: error("Select a PDF first")
                        extractedText = withContext(Dispatchers.IO) { extractPdfText(uri) }
                        status = "Extracted " + extractedText.length + " characters. Review and save the TXT file."
                    } catch (e: Exception) { status = "Text extraction failed: " + (e.message ?: "unknown error") }
                    finally { busy = false }
                }
            }, enabled = !busy) { Text("Extract PDF Text") }
            if (fontReport.isNotEmpty()) {
                Button(onClick = { saveReportPicker.launch((selectedName ?: "book").substringBeforeLast(".") + "_font_report.txt") }) { Text("Save Font Report") }
                OutlinedTextField(value = fontReport, onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), minLines = 4, label = { Text("Font analysis") })
            }
            if (extractedText.isNotEmpty()) {
                Text("Extracted " + extractedText.length + " characters")
                Button(onClick = { savePicker.launch((selectedName ?: "book").substringBeforeLast(".") + "_extracted.txt") }) { Text("Save extracted TXT") }
                OutlinedTextField(value = extractedText.take(12000), onValueChange = {}, readOnly = true, modifier = Modifier.fillMaxWidth(), minLines = 5, label = { Text("Preview — first 12,000 characters") })
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 18.dp))
        Text("Legacy font conversion is page-aware in this release. Mixed-font pages and unsupported fonts are listed as warnings. Scanned image-only pages require OCR, which is not included in this offline build.", style = MaterialTheme.typography.bodySmall)
        /* Text("Kruti Dev 010 → Unicode", style = MaterialTheme.typography.titleLarge)
        Text("Paste selectable Kruti Dev text here. This initial converter handles common sequences; check the result before using it in an official document.")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = sourceText,
            onValueChange = { sourceText = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            label = { Text("Kruti Dev 010 text") }
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = { convertedText = KrutiDev010.convert(sourceText) }, enabled = sourceText.isNotBlank()) {
            Text("Convert to Unicode")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = convertedText,
            onValueChange = { convertedText = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            label = { Text("Unicode Hindi result") }
        )
        TextButton(onClick = {
            sourceText = ""
            convertedText = ""
        }) { Text("Clear") }
        Spacer(Modifier.height(10.dp))
        Text("Important: This is a text-conversion preview, not yet automatic PDF conversion. DevLys, Chanakya and Walkman mappings are not included in this build.", style = MaterialTheme.typography.bodySmall) */
    }
}


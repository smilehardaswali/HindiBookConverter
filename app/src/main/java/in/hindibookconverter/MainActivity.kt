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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ConverterHome(
                        getFileName = { uri -> queryDisplayName(uri) },
                        getPdfPageCount = { uri -> countPdfPages(uri) }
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
    getPdfPageCount: (Uri) -> Int
) {
    var selectedName by remember { mutableStateOf<String?>(null) }
    var pageCount by remember { mutableStateOf<Int?>(null) }
    var status by remember { mutableStateOf("Choose a PDF book or enter Kruti Dev text below.") }
    var busy by remember { mutableStateOf(false) }
    var sourceText by remember { mutableStateOf("") }
    var convertedText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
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
                    status = "PDF opened. Page counting works; PDF text extraction and whole-book conversion are the next development step."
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
        Text(status, style = MaterialTheme.typography.bodyMedium)
        HorizontalDivider(Modifier.padding(vertical = 18.dp))
        Text("Kruti Dev 010 → Unicode", style = MaterialTheme.typography.titleLarge)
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
        Text("Important: This is a text-conversion preview, not yet automatic PDF conversion. DevLys, Chanakya and Walkman mappings are not included in this build.", style = MaterialTheme.typography.bodySmall)
    }
}

private object KrutiDev010 {
    private val replacements = listOf(
        "f=k" to "त्रि", "क्ष" to "क्ष", "K" to "ज्ञ", "J" to "श्र",
        "vks" to "ओ", "vkS" to "औ", "vk" to "आ", ",s" to "ऐ",
        "bZ" to "ई", "b" to "इ", "m" to "उ", "Å" to "ऊ",
        "[k" to "ख", "x" to "ग", "?k" to "घ", "³" to "ङ",
        "pk" to "च", "N" to "छ", "t" to "ज", ">" to "झ",
        ".k" to "ण", "r" to "त", "Fk" to "थ", "n" to "द",
        "/k" to "ध", "u" to "न", "i" to "प", "Q" to "फ",
        "c" to "ब", "Hk" to "भ", "e" to "म", ";“" to "य",
        "y" to "ल", "o" to "व", "'k" to "श", "'" to "श्",
        "\\\"k" to "ष", "l" to "स", "g" to "ह",
        "Dk" to "क", "D" to "क्", "Xk" to "ग", "X" to "ग्",
        "Ck" to "ब", "C" to "ब्", "H" to "भ्", "Ek" to "म",
        "M" to "ड", "<" to "ढ", "j" to "र", "k" to "ा",
        "h" to "ी", "q" to "ु", "w" to "ू", "s" to "े",
        "S" to "ै", "ks" to "ो", "kS" to "ौ", "a" to "ं",
        "¡" to "ँ", "~" to "्", "+" to "़", "A" to "।",
        "v" to "अ", "e" to "म", "p" to "च", "t" to "ज",
        "d" to "क", "x" to "ग", "n" to "द", "r" to "त",
        "u" to "न", "i" to "प", "c" to "ब", "y" to "ल",
        "o" to "व", "l" to "स", "g" to "ह", "j" to "र"
    )

    fun convert(input: String): String {
        if (input.isBlank()) return ""
        var text = input
        // Apply multi-character sequences before single-character mappings.
        for ((from, to) in replacements.sortedByDescending { it.first.length }) {
            text = text.replace(from, to)
        }
        // Kruti Dev types the short-i sign before its consonant.
        val chars = text.toCharArray().toMutableList()
        var i = 0
        while (i < chars.size - 1) {
            if (chars[i] == 'f' && chars[i + 1] in 'क'..'ह') {
                chars[i] = chars[i + 1]
                chars[i + 1] = 'ि'
            }
            i++
        }
        return chars.joinToString("")
    }
}

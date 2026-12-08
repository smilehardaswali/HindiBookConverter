package in.hindibookconverter

import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
            PdfRenderer(pfd).use { renderer ->
                return renderer.pageCount
            }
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
    var status by remember { mutableStateOf("Choose a PDF book to begin.") }
    var busy by remember { mutableStateOf(false) }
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
                    status = "PDF opened successfully. This starter build verifies file access and page count."
                } catch (e: Exception) {
                    status = "Could not read this PDF: ${e.message ?: "unknown error"}"
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Text("Hindi Book Converter", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Native Android app • Offline PDF file access")
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { picker.launch(arrayOf("application/pdf")) },
            enabled = !busy
        ) {
            Text(if (busy) "Please wait…" else "Select PDF")
        }
        Spacer(Modifier.height(16.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Selected document", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(selectedName ?: "No PDF selected")
                pageCount?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("Pages: $it")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        Text("Development status", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text("This first clean build checks installation, PDF selection and page counting. Legacy Hindi font conversion (Kruti Dev, DevLys, Chanakya and Walkman) is not yet implemented in this APK.")
    }
}

package org.quickread

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

enum class PdfTool(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color
) {
    MERGE("Merge PDF", "Combine files", Icons.Rounded.CallMerge, Color(0xFF2563EB)),
    SPLIT("Split PDF", "Extract pages", Icons.Rounded.CallSplit, Color(0xFF7C3AED)),
    COMPRESS("Compress PDF", "Reduce size", Icons.Rounded.Compress, Color(0xFF059669)),
    PDF_TO_WORD("PDF to Word", "Export .txt/.doc", Icons.Rounded.Description, Color(0xFF0284C7)),
    WORD_TO_PDF("Word to PDF", "DOCX to PDF", Icons.Rounded.PictureAsPdf, Color(0xFFDC2626)),
    JPG_TO_PDF("JPG to PDF", "Images to PDF", Icons.Rounded.Image, Color(0xFFD97706)),
    PDF_TO_JPG("PDF to JPG", "Pages to images", Icons.Rounded.Collections, Color(0xFFEA580C)),
    PROTECT("Protect PDF", "Add password", Icons.Rounded.Lock, Color(0xFF4F46E5)),
    UNLOCK("Unlock PDF", "Remove password", Icons.Rounded.LockOpen, Color(0xFF0D9488))
}

@Composable
fun PdfToolsScreen(
    onOpenSavedFile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTool by remember { mutableStateOf<PdfTool?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }

    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var showSplitDialog by remember { mutableStateOf(false) }
    var pageRangeInput by remember { mutableStateOf("1-1") }

    val multiPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.size >= 2) {
            isWorking = true
            scope.launch {
                val res = PdfToolsEngine.mergePdfs(context, uris)
                isWorking = false
                statusMessage = res.fold(
                    onSuccess = { "Saved: ${it.name}" },
                    onFailure = { "Error: ${it.localizedMessage}" }
                )
            }
        } else if (uris.size == 1) {
            statusMessage = "Select at least 2 PDFs to merge."
        }
    }

    val multiImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            isWorking = true
            scope.launch {
                val res = PdfToolsEngine.imagesToPdf(context, uris)
                isWorking = false
                statusMessage = res.fold(
                    onSuccess = { "Saved: ${it.name}" },
                    onFailure = { "Error: ${it.localizedMessage}" }
                )
            }
        }
    }

    val singleFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val tool = activeTool ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        when (tool) {
            PdfTool.SPLIT -> {
                pendingUri = uri
                showSplitDialog = true
            }
            PdfTool.PROTECT, PdfTool.UNLOCK -> {
                pendingUri = uri
                passwordInput = ""
                showPasswordDialog = true
            }
            PdfTool.COMPRESS -> {
                isWorking = true
                scope.launch {
                    val res = PdfToolsEngine.compressPdf(context, uri)
                    isWorking = false
                    statusMessage = res.fold(
                        onSuccess = { "Saved: ${it.name}" },
                        onFailure = { "Error: ${it.localizedMessage}" }
                    )
                }
            }
            PdfTool.PDF_TO_WORD -> {
                isWorking = true
                scope.launch {
                    val res = PdfToolsEngine.pdfToTextDoc(context, uri)
                    isWorking = false
                    statusMessage = res.fold(
                        onSuccess = { "Saved: ${it.name}" },
                        onFailure = { "Error: ${it.localizedMessage}" }
                    )
                }
            }
            PdfTool.WORD_TO_PDF -> {
                isWorking = true
                scope.launch {
                    val res = PdfToolsEngine.textOrDocxToPdf(context, uri)
                    isWorking = false
                    statusMessage = res.fold(
                        onSuccess = { "Saved: ${it.name}" },
                        onFailure = { "Error: ${it.localizedMessage}" }
                    )
                }
            }
            PdfTool.PDF_TO_JPG -> {
                isWorking = true
                scope.launch {
                    val res = PdfToolsEngine.pdfToImages(context, uri)
                    isWorking = false
                    statusMessage = res.fold(
                        onSuccess = { "Saved $it image(s) to Downloads/QuickRead" },
                        onFailure = { "Error: ${it.localizedMessage}" }
                    )
                }
            }
            else -> Unit
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "PDF Tools & Utilities",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "100% offline • Files never leave your device",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
        )
        Spacer(Modifier.height(16.dp))

        if (isWorking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
        }

        statusMessage?.let { msg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { statusMessage = null }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(PdfTool.values()) { tool ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                    tonalElevation = 2.dp,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .aspectRatio(0.92f)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            activeTool = tool
                            when (tool) {
                                PdfTool.MERGE -> multiPdfLauncher.launch(arrayOf("application/pdf"))
                                PdfTool.JPG_TO_PDF -> multiImageLauncher.launch(arrayOf("image/*"))
                                PdfTool.WORD_TO_PDF -> singleFileLauncher.launch(
                                    arrayOf(
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                        "text/plain"
                                    )
                                )
                                else -> singleFileLauncher.launch(arrayOf("application/pdf"))
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(tool.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = tool.icon,
                                contentDescription = tool.title,
                                tint = tool.accent,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = tool.title,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = tool.subtitle,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }
    }

    if (showPasswordDialog && pendingUri != null) {
        val isProtect = activeTool == PdfTool.PROTECT
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text(if (isProtect) "Protect PDF" else "Unlock PDF") },
            text = {
                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = { Text(if (isProtect) "Set password" else "Enter current password") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = pendingUri ?: return@TextButton
                    showPasswordDialog = false
                    isWorking = true
                    scope.launch {
                        val res = if (isProtect) {
                            PdfToolsEngine.protectPdf(context, uri, passwordInput)
                        } else {
                            PdfToolsEngine.unlockPdf(context, uri, passwordInput)
                        }
                        isWorking = false
                        statusMessage = res.fold(
                            onSuccess = { "Saved: ${it.name}" },
                            onFailure = { "Error: ${it.localizedMessage}" }
                        )
                    }
                }) { Text("Run") }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSplitDialog && pendingUri != null) {
        AlertDialog(
            onDismissRequest = { showSplitDialog = false },
            title = { Text("Split PDF") },
            text = {
                OutlinedTextField(
                    value = pageRangeInput,
                    onValueChange = { pageRangeInput = it },
                    label = { Text("Page range (e.g. 1-3)") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = pendingUri ?: return@TextButton
                    showSplitDialog = false
                    isWorking = true
                    scope.launch {
                        val res = PdfToolsEngine.splitPdf(context, uri, pageRangeInput)
                        isWorking = false
                        statusMessage = res.fold(
                            onSuccess = { "Saved: ${it.name}" },
                            onFailure = { "Error: ${it.localizedMessage}" }
                        )
                    }
                }) { Text("Extract") }
            },
            dismissButton = {
                TextButton(onClick = { showSplitDialog = false }) { Text("Cancel") }
            }
        )
    }
}

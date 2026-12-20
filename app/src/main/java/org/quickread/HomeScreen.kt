package org.quickread

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

enum class MainTab(val label: String) {
    LIBRARY("Library"),
    RECENT("Recent"),
    TOOLS("PDF Tools")
}

@Composable
fun HomeScreen(
    files: List<File>,
    recentFiles: List<File>,
    onOpenFile: (File) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(MainTab.LIBRARY) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }

    var fileForInfo by remember { mutableStateOf<File?>(null) }
    var fileForRename by remember { mutableStateOf<File?>(null) }
    var renameText by remember { mutableStateOf("") }
    var fileForEditInfo by remember { mutableStateOf<File?>(null) }
    var noteText by remember { mutableStateOf("") }
    val prefs = remember { context.getSharedPreferences("quickread_notes", Context.MODE_PRIVATE) }

    val filters = listOf("All", "PDF", "DOCX", "XLSX", "PPTX", "TXT", "HTML", "CSV", "RTF", "ODT")

    val filteredFiles = remember(files, searchQuery, selectedFilter) {
        files.filter { file ->
            val matchesQuery = searchQuery.isBlank() || file.name.contains(searchQuery, ignoreCase = true)
            val matchesFilter = selectedFilter == "All" || file.extension.equals(selectedFilter, ignoreCase = true)
            matchesQuery && matchesFilter
        }
    }

    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFFE0F2FE), Color(0xFFF3E8FF), Color(0xFFFFEDD5))
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .systemBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (selectedTab) {
                            MainTab.LIBRARY -> "QuickRead"
                            MainTab.RECENT -> "Recent"
                            MainTab.TOOLS -> "PDF Tools"
                        },
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                        color = Color(0xFF0F172A)
                    )
                    Text(
                        text = when (selectedTab) {
                            MainTab.LIBRARY -> "${files.size} documents"
                            MainTab.RECENT -> "${recentFiles.size} recent"
                            MainTab.TOOLS -> "9 offline utilities"
                        },
                        fontSize = 13.sp,
                        color = Color(0xFF475569)
                    )
                }

                if (selectedTab == MainTab.LIBRARY) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.78f))
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color(0xFF0F172A))
                    }
                    Spacer(Modifier.width(10.dp))
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.78f))
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Color(0xFF0F172A))
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    MainTab.LIBRARY -> {
                        LazyColumn(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("Search documents") },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(28.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = Color.White.copy(alpha = 0.85f),
                                        unfocusedContainerColor = Color.White.copy(alpha = 0.75f),
                                        focusedBorderColor = Color.Transparent,
                                        unfocusedBorderColor = Color.Transparent
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(10.dp))

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(filters) { filter ->
                                        val count = if (filter == "All") files.size
                                        else files.count { it.extension.equals(filter, ignoreCase = true) }
                                        if (filter == "All" || count > 0) {
                                            val selected = selectedFilter == filter
                                            Surface(
                                                shape = RoundedCornerShape(20.dp),
                                                color = if (selected) Color(0xFF0284C7) else Color.White.copy(alpha = 0.75f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .clickable { selectedFilter = filter }
                                            ) {
                                                Text(
                                                    text = "$filter $count",
                                                    color = if (selected) Color.White else Color(0xFF0F172A),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }

                            items(filteredFiles, key = { it.absolutePath }) { file ->
                                DocumentRow(
                                    file = file,
                                    note = prefs.getString(file.absolutePath, null),
                                    onClick = { onOpenFile(file) },
                                    onRename = {
                                        fileForRename = file
                                        renameText = file.nameWithoutExtension
                                    },
                                    onShare = { shareFile(context, file) },
                                    onInfo = { fileForInfo = file },
                                    onEditInfo = {
                                        fileForEditInfo = file
                                        noteText = prefs.getString(file.absolutePath, "") ?: ""
                                    }
                                )
                            }
                        }
                    }

                    MainTab.RECENT -> {
                        if (recentFiles.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("No recently opened documents yet.", color = Color(0xFF475569))
                            }
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 100.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(recentFiles, key = { it.absolutePath }) { file ->
                                    DocumentRow(
                                        file = file,
                                        note = prefs.getString(file.absolutePath, null),
                                        onClick = { onOpenFile(file) },
                                        onRename = {
                                            fileForRename = file
                                            renameText = file.nameWithoutExtension
                                        },
                                        onShare = { shareFile(context, file) },
                                        onInfo = { fileForInfo = file },
                                        onEditInfo = {
                                            fileForEditInfo = file
                                            noteText = prefs.getString(file.absolutePath, "") ?: ""
                                        }
                                    )
                                }
                            }
                        }
                    }

                    MainTab.TOOLS -> {
                        PdfToolsScreen()
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(32.dp),
            color = Color.White.copy(alpha = 0.88f),
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomBarItem(
                    icon = Icons.Rounded.Home,
                    label = "Library",
                    selected = selectedTab == MainTab.LIBRARY,
                    onClick = { selectedTab = MainTab.LIBRARY }
                )
                BottomBarItem(
                    icon = Icons.Rounded.History,
                    label = "Recent",
                    selected = selectedTab == MainTab.RECENT,
                    onClick = { selectedTab = MainTab.RECENT }
                )
                BottomBarItem(
                    icon = Icons.Rounded.GridView,
                    label = "PDF Tools",
                    selected = selectedTab == MainTab.TOOLS,
                    onClick = { selectedTab = MainTab.TOOLS }
                )
            }
        }
    }

    fileForInfo?.let { file ->
        val sdf = SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault())
        AlertDialog(
            onDismissRequest = { fileForInfo = null },
            title = { Text("File Info") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Name: ${file.name}")
                    Text("Type: ${file.extension.uppercase(Locale.getDefault())}")
                    Text("Size: ${formatSize(file.length())}")
                    Text("Modified: ${sdf.format(Date(file.lastModified()))}")
                    Text("Path: ${file.parent ?: ""}")
                    prefs.getString(file.absolutePath, null)?.takeIf { it.isNotBlank() }?.let {
                        Text("Note: $it")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fileForInfo = null }) { Text("Close") } }
        )
    }

    fileForRename?.let { file ->
        AlertDialog(
            onDismissRequest = { fileForRename = null },
            title = { Text("Rename File") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("New name (without extension)") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = renameText.trim()
                    if (clean.isNotEmpty()) {
                        val ext = if (file.extension.isNotEmpty()) ".${file.extension}" else ""
                        val target = File(file.parentFile, "$clean$ext")
                        if (file.renameTo(target)) onRefresh()
                    }
                    fileForRename = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { fileForRename = null }) { Text("Cancel") } }
        )
    }

    fileForEditInfo?.let { file ->
        AlertDialog(
            onDismissRequest = { fileForEditInfo = null },
            title = { Text("Edit Info") },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Add a private note or tag") },
                    maxLines = 3
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().putString(file.absolutePath, noteText.trim()).apply()
                    fileForEditInfo = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { fileForEditInfo = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun DocumentRow(
    file: File,
    note: String?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onInfo: () -> Unit,
    onEditInfo: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val sdf = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.White.copy(alpha = 0.80f),
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(badgeColor(file.extension)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = file.extension.take(4).uppercase(Locale.getDefault()).ifEmpty { "FILE" },
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = "${file.extension.uppercase(Locale.getDefault())} • ${formatSize(file.length())} • ${sdf.format(Date(file.lastModified()))}",
                    fontSize = 12.sp,
                    color = Color(0xFF64748B)
                )
                if (!note.isNullOrBlank()) {
                    Text(
                        text = note,
                        fontSize = 11.sp,
                        color = Color(0xFF0284C7),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Options", tint = Color(0xFF475569))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Share") },
                        leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("Info") },
                        leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                        onClick = { menuExpanded = false; onInfo() }
                    )
                    DropdownMenuItem(
                        text = { Text("Edit info") },
                        leadingIcon = { Icon(Icons.Rounded.NoteAlt, contentDescription = null) },
                        onClick = { menuExpanded = false; onEditInfo() }
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomBarItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (selected) Color(0xFF0284C7).copy(alpha = 0.14f) else Color.Transparent,
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .clickable { onClick() }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color(0xFF0284C7) else Color(0xFF475569),
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) Color(0xFF0284C7) else Color(0xFF475569)
            )
        }
    }
}

private fun badgeColor(ext: String): Color = when (ext.lowercase(Locale.getDefault())) {
    "pdf" -> Color(0xFFEF4444)
    "doc", "docx" -> Color(0xFF2563EB)
    "xls", "xlsx", "csv" -> Color(0xFF16A34A)
    "ppt", "pptx" -> Color(0xFFEA580C)
    "html", "htm" -> Color(0xFF9333EA)
    "rtf", "odt" -> Color(0xFF0D9488)
    else -> Color(0xFF64748B)
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

private fun shareFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "*/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
}

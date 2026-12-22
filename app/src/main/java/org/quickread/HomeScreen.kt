package org.quickread

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

enum class HomeTab(val title: String, val icon: ImageVector) {
    Library("Home", Icons.Rounded.Home),
    Tools("PDF Tools", Icons.Rounded.Build),
    Aes("AES-256", Icons.Rounded.Lock),
    Settings("Settings", Icons.Rounded.Settings)
}

@Composable
fun HomeScreen(
    vm: AppViewModel,
    onRequestAccess: () -> Unit,
    onPick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableStateOf(HomeTab.Library) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf(false) }
    val allDocs by vm.docs.collectAsStateWithLifecycle()
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = tab == HomeTab.Settings) { tab = HomeTab.Library }
    val openSettings = {
        vm.addLog("Opened Settings")
        tab = HomeTab.Settings
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { dir * it / 4 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -dir * it / 4 } + fadeOut(tween(160)))
                },
                label = "tabs",
                modifier = Modifier.fillMaxSize()
            ) { t ->
                Column(Modifier.fillMaxSize()) {
                    when (t) {
                        HomeTab.Library -> LibraryTab(vm, onRequestAccess, onPick, openSettings, selected) { selected = it }
                        HomeTab.Tools -> ToolsTab(vm) {
                            ScreenHeader("PDF Tools", "Free · offline · private") {
                                GlassIconButton(Icons.Rounded.Settings, "Settings", openSettings)
                            }
                        }
                        HomeTab.Aes -> AesTab(vm) {
                            ScreenHeader("AES-256", "Encrypt & decrypt · offline") {
                                GlassIconButton(Icons.Rounded.Settings, "Settings", openSettings)
                            }
                        }
                        HomeTab.Settings -> SettingsTab(vm, onRequestAccess)
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = selected.isEmpty(),
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            FloatingTabBar(
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            )
        }
        // the dustbin rises from the bottom centre while documents are selected
        AnimatedVisibility(
            visible = selected.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it * 2 },
            exit = fadeOut() + slideOutVertically { it * 2 },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
                    .size(72.dp)
                    .bounceClick { confirmDelete = true }
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFFF5C8A), Color(0xFFFF2D6F)))),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Delete, "Delete", tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }
        if (confirmDelete) {
            val n = selected.size
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDelete = false },
                containerColor = G.paper,
                title = { Text(if (n == 1) "Delete 1 document?" else "Delete $n documents?", color = G.text) },
                text = { Text("They will be deleted from your phone. This cannot be undone.", color = G.sub) },
                confirmButton = {
                    androidx.compose.material3.TextButton({
                        val list = allDocs.filter { it.key in selected }
                        confirmDelete = false
                        selected = emptySet()
                        vm.deleteDocs(list)
                    }) { Text("Delete", color = Color(0xFFFF2D6F), fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton({ confirmDelete = false }) { Text("Cancel") }
                }
            )
        }
    }
}

@Composable
private fun BrandTitle() {
    val g = G
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            "Quick", fontFamily = Fonts.Brand, fontSize = 31.sp, color = g.text,
            letterSpacing = (-1).sp, maxLines = 1
        )
        Text(
            "Read", fontFamily = Fonts.Brand, fontSize = 31.sp, letterSpacing = (-1).sp, maxLines = 1,
            style = androidx.compose.ui.text.TextStyle(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(g.accent, Color(0xFFBF5AF2), Color(0xFFFF375F)))
            )
        )
    }
}

@Composable
private fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    brand: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val g = G
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            if (brand) {
                BrandTitle()
            } else {
                Text(title, color = g.text, fontFamily = Fonts.Display, fontSize = 36.sp, fontWeight = FontWeight.Bold)
            }
            if (subtitle != null) {
                Text(subtitle, color = g.sub, fontSize = 13.sp)
            }
        }
        actions()
    }
}

@Composable
private fun LibraryTab(
    vm: AppViewModel,
    onRequestAccess: () -> Unit,
    onPick: () -> Unit,
    onSettings: () -> Unit,
    selected: Set<String>,
    setSelected: (Set<String>) -> Unit
) {
    val docs by vm.docs.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val hasAccess by vm.hasAccess.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(-1) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val types = remember { DocType.values().filter { it != DocType.IMAGE } }
    val counts = remember(docs) { docs.groupingBy { it.type }.eachCount() }

    val pins by vm.favorites.collectAsStateWithLifecycle()
    val filtered = remember(docs, query, filter, pins) {
        docs.filter {
            (filter < 0 || it.type == types[filter]) &&
                (query.isBlank() || it.name.contains(query, ignoreCase = true))
        }
    }
    LaunchedEffect(query) {
        if (query.isNotBlank()) {
            delay(1200)
            vm.addLog("Searched library: " + query.trim())
        }
    }

    val subtitle = when {
        !hasAccess -> "File access is off"
        scanning -> "Looking for documents… ${docs.size} found"
        else -> "${docs.size} documents"
    }

    if (selected.isNotEmpty()) {
        ScreenHeader(selected.size.toString() + " selected") {
            GlassTextButton("All", { setSelected(filtered.map { it.key }.toSet()) })
            Spacer(Modifier.width(8.dp))
            GlassIconButton(Icons.Rounded.Close, "Cancel", { setSelected(emptySet()) })
        }
    } else {
        ScreenHeader("QuickRead", subtitle, brand = true) {
            if (scanning) {
                CircularProgressIndicator(
                    color = G.accent,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.padding(end = 12.dp).size(22.dp)
                )
            }
            if (hasAccess) {
                GlassIconButton(Icons.Rounded.Refresh, "Refresh", {
                    vm.addLog("Refreshed file list")
                    vm.rescan()
                })
                Spacer(Modifier.width(8.dp))
            }
            GlassIconButton(Icons.Rounded.Settings, "Settings", onSettings)
        }


    }

    if (!hasAccess) {
        AccessCard(onRequestAccess, onPick)
        return
    }

    SearchField(query) { query = it }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 10.dp)
    ) {
        item { FilterChip("All  ${docs.size}", filter < 0) { filter = -1; vm.addLog("Filter: All") } }
        itemsIndexed(types) { i, t ->
            val n = counts[t] ?: 0
            if (n > 0) FilterChip("${t.title}  $n", filter == i) { filter = i; vm.addLog("Filter: " + t.title) }
        }
    }

    if (filtered.isEmpty() && !scanning) {
        if (docs.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No documents found yet.", color = G.sub, fontSize = 15.sp)
                Spacer(Modifier.height(14.dp))
                PillButton(if (scanning) "Scanning…" else "Scan again", {
                    vm.addLog("Scan again (empty list)")
                    vm.rescan()
                })
            }
        } else {
            EmptyState("Nothing matches your search.")
        }
    } else {
        DocList(filtered, vm, wide, selected, setSelected)
    }
}

@Composable
private fun DocList(list: List<DocItem>, vm: AppViewModel, wide: Boolean, selected: Set<String>, setSelected: (Set<String>) -> Unit) {
    val selecting = selected.isNotEmpty()
    fun toggle(d: DocItem) { setSelected(if (d.key in selected) selected - d.key else selected + d.key) }
    if (wide) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            gridItems(list, key = { it.key }) { d ->
                DocRow(d, vm, selecting, d.key in selected, { if (selecting) toggle(d) else vm.open(d) }, { toggle(d) })
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(list, key = { it.key }) { d ->
                DocRow(d, vm, selecting, d.key in selected, { if (selecting) toggle(d) else vm.open(d) }, { toggle(d) })
            }
        }
    }
}

@Composable
private fun DocRow(doc: DocItem, vm: AppViewModel, selecting: Boolean, isSel: Boolean, onOpen: () -> Unit, onLong: () -> Unit) {
    val g = G
    val date = remember(doc.modified) {
        if (doc.modified > 0) fullDate(doc.modified) else ""
    }
    val meta = listOf(doc.type.title, formatSize(doc.size), date).filter { it.isNotEmpty() }.joinToString("  ·  ")
    Row(
        Modifier
            .fillMaxWidth()
            .bounceClick(onOpen, onLong)
            .glass(RoundedCornerShape(22.dp))
            .background(if (isSel) g.accent.copy(alpha = 0.16f) else Color.Transparent)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(visible = selecting, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (isSel) g.accent else Color.Transparent)
                        .border(2.dp, if (isSel) g.accent else g.sub, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSel) Icon(Icons.Rounded.Check, "Selected", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
            }
        }
        FileBadge(doc.type, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                doc.name,
                color = g.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                meta,
                color = g.sub,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!selecting) DocMenuButton(doc, vm)
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    val g = G
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .glass(CircleShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, tint = g.sub, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text("Search documents", color = g.sub, fontSize = 16.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = g.text, fontSize = 16.sp),
                cursorBrush = SolidColor(g.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Rounded.Close,
                "Clear",
                tint = g.sub,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .clickable { onChange("") }
            )
        }
    }
}

@Composable
private fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val g = G
    val bg by animateColorAsState(
        targetValue = if (selected) g.accent else Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "chip"
    )
    Box(
        Modifier
            .bounceClick(onClick)
            .glass(CircleShape)
            .background(bg)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text,
            color = if (selected) Color.White else g.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = G.sub, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))
    }
}

@Composable
private fun AccessCard(onRequestAccess: () -> Unit, onPick: () -> Unit) {
    val g = G
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .padding(20.dp)
                .fillMaxWidth()
                .glass(RoundedCornerShape(30.dp))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Rounded.Lock, null, tint = g.accent, modifier = Modifier.size(46.dp))
            Spacer(Modifier.height(14.dp))
            Text(
                "Allow file access",
                color = g.text,
                fontFamily = Fonts.Display,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "QuickRead needs just one permission – access to files – so it can find your PDFs, " +
                    "Word, Excel, PowerPoint, HTML and text files on this device.\n\n" +
                    "The app has no internet permission at all. Nothing ever leaves your device.",
                color = g.sub,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            PillButton("Allow access", onRequestAccess)
            Spacer(Modifier.height(10.dp))
            PillButton("Open a single file instead", onPick, filled = false)
        }
    }
}

@Composable
private fun SettingsTab(vm: AppViewModel, onRequestAccess: () -> Unit) {
    val g = G
    val theme by vm.theme.collectAsStateWithLifecycle()
    val hasAccess by vm.hasAccess.collectAsStateWithLifecycle()
    val docs by vm.docs.collectAsStateWithLifecycle()

    ScreenHeader("Settings")
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsCard("Appearance") {
                Segmented(listOf("System", "Light", "Dark"), theme) { vm.setTheme(it) }
            }
            SettingsCard("File access") {
                Text(
                    if (hasAccess) "Granted – QuickRead can find documents on this device."
                    else "Not granted yet.",
                    color = g.sub,
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(12.dp))
                if (!hasAccess) {
                    PillButton("Allow access", onRequestAccess)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PillButton("Refresh list", {
                            vm.addLog("Refreshed file list (Settings)")
                            vm.rescan()
                        }, filled = false)
                        Spacer(Modifier.width(12.dp))
                        Text("${docs.size} found", color = g.sub, fontSize = 14.sp)
                    }
                }
            }
            SettingsCard("Privacy") {
                Text(
                    "• No internet\n" +
                        "• No ads\n" +
                        "• No third-party app sharing",
                    color = g.sub,
                    fontSize = 14.sp
                )
            }
            OpenSourceCard()
            AppLogsCard(vm)
        }
    }
}

private const val GITHUB_URL = "https://github.com/MetaVault-IN/QuickRead"

private val GitHubMark: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "GitHub", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 16f, viewportHeight = 16f
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.addPathNodes(
            "M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0 0 16 8c0-4.42-3.58-8-8-8z"
        ),
        fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black)
    ).build()
}

/** GitHub logo + "Open source": opens the project page in the phone's browser. */
@Composable
private fun OpenSourceCard() {
    val g = G
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(26.dp))
            .clip(RoundedCornerShape(26.dp))
            .clickable {
                try {
                    ctx.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(GITHUB_URL))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    Notice.show("No browser found")
                }
            }
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(GitHubMark, "GitHub", tint = g.text, modifier = Modifier.size(34.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Open source", color = g.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("github.com/MetaVault-IN/QuickRead", color = g.sub, fontSize = 12.sp, maxLines = 1)
        }
        Text("Open", color = g.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    val g = G
    Column(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(26.dp))
            .padding(18.dp)
    ) {
        Text(title, color = g.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun FloatingTabBar(selected: HomeTab, onSelect: (HomeTab) -> Unit, modifier: Modifier = Modifier) {
    val g = G
    val tabs = listOf(HomeTab.Library, HomeTab.Tools, HomeTab.Aes)
    val idx = tabs.indexOf(selected)
    BoxWithConstraints(
        modifier
            .width(340.dp)
            .glass(CircleShape)
            .padding(6.dp)
    ) {
        val tabW = maxWidth / tabs.size
        // one highlight pill that glides (with a little spring) from tab to tab
        val x by animateDpAsState(
            targetValue = tabW * (if (idx >= 0) idx else 0),
            animationSpec = spring(dampingRatio = 0.70f, stiffness = 380f),
            label = "pillX"
        )
        val show by animateFloatAsState(if (idx >= 0) 1f else 0f, label = "pillA")
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset(x = x)
                    .width(tabW)
                    .fillMaxHeight()
                    .alpha(show)
                    .clip(CircleShape)
                    .background(g.accent.copy(alpha = 0.22f))
            )
        }
        Row(Modifier.fillMaxWidth()) {
            tabs.forEach { t ->
                val sel = t == selected
                val tint by animateColorAsState(
                    targetValue = if (sel) g.accent else g.sub,
                    animationSpec = tween(220),
                    label = "tabTint"
                )
                val sc by animateFloatAsState(
                    targetValue = if (sel) 1.14f else 1f,
                    animationSpec = spring(dampingRatio = 0.45f, stiffness = 500f),
                    label = "tabScale"
                )
                Column(
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(t) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        t.icon, t.title, tint = tint,
                        modifier = Modifier.size(24.dp).graphicsLayer { scaleX = sc; scaleY = sc }
                    )
                    Text(t.title, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun AppLogsCard(vm: AppViewModel) {
    val g = G
    val logs by vm.logs.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    SettingsCard("App logs") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (show) "Hide" else "Show (${logs.size})",
                color = g.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { show = !show }.padding(vertical = 6.dp, horizontal = 2.dp)
            )
            if (show && logs.isNotEmpty()) {
                Spacer(Modifier.width(20.dp))
                Text(
                    "Clear",
                    color = Color(0xFFFF453A),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { vm.clearLogs() }.padding(vertical = 6.dp, horizontal = 2.dp)
                )
            }
        }
        if (show) {
            Spacer(Modifier.height(6.dp))
            if (logs.isEmpty()) {
                Text("Nothing yet.", color = g.sub, fontSize = 13.sp)
            }
            logs.forEach { e ->
                Text(e.second, color = if (e.second.startsWith("ERROR")) Color(0xFFFF453A) else g.text, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                Text(fmt.format(Date(e.first)), color = g.sub, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

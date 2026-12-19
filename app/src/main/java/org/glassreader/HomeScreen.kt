package org.glassreader

import android.os.Build
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import java.text.DateFormat
import java.util.Date

enum class HomeTab(val title: String, val icon: ImageVector) {
    Library("Library", Icons.Rounded.Home),
    Recent("Recent", Icons.Rounded.DateRange),
    Starred("Starred", Icons.Rounded.Star),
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
    val recents by vm.recents.collectAsStateWithLifecycle()
    val docs by vm.docs.collectAsStateWithLifecycle()
    val favs by vm.favorites.collectAsStateWithLifecycle()

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            when (tab) {
                HomeTab.Library -> LibraryTab(vm, onRequestAccess, onPick)
                HomeTab.Recent -> SimpleListTab(
                    title = "Recent",
                    list = recents,
                    empty = "Documents you open will appear here.",
                    vm = vm,
                    onPick = onPick
                )
                HomeTab.Starred -> {
                    val starred = (docs + recents).distinctBy { it.key }.filter { it.key in favs }
                    SimpleListTab(
                        title = "Starred",
                        list = starred,
                        empty = "Tap the star on any document to keep it here.",
                        vm = vm,
                        onPick = onPick
                    )
                }
                HomeTab.Settings -> SettingsTab(vm, onRequestAccess)
            }
        }
        FloatingTabBar(
            selected = tab,
            onSelect = { tab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        )
    }
}

@Composable
private fun BrandTitle() {
    val g = G
    Row(verticalAlignment = Alignment.Bottom) {
        Text("Quick", fontFamily = Fonts.Script, fontWeight = FontWeight.Bold, fontSize = 42.sp, color = g.text)
        Text("Read", fontFamily = Fonts.Script, fontWeight = FontWeight.Bold, fontSize = 42.sp, color = g.accent)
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
private fun LibraryTab(vm: AppViewModel, onRequestAccess: () -> Unit, onPick: () -> Unit) {
    val docs by vm.docs.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val hasAccess by vm.hasAccess.collectAsStateWithLifecycle()
    val recents by vm.recents.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(-1) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val types = remember { DocType.values().filter { it != DocType.IMAGE } }
    val counts = remember(docs) { docs.groupingBy { it.type }.eachCount() }

    val filtered = remember(docs, query, filter) {
        docs.filter {
            (filter < 0 || it.type == types[filter]) &&
                (query.isBlank() || it.name.contains(query, ignoreCase = true))
        }
    }

    val subtitle = when {
        !hasAccess -> "File access is off"
        scanning -> "Looking for documents… ${docs.size} found"
        else -> "${docs.size} documents"
    }

    ScreenHeader("QuickRead", subtitle, brand = true) {
        if (scanning) {
            CircularProgressIndicator(
                color = G.accent,
                strokeWidth = 2.5.dp,
                modifier = Modifier.padding(end = 12.dp).size(22.dp)
            )
        }
        if (hasAccess) {
            GlassIconButton(Icons.Rounded.Refresh, "Refresh", { vm.rescan() })
            Spacer(Modifier.width(8.dp))
        }
        GlassIconButton(Icons.Rounded.Add, "Open a file", onPick)
    }

    if (!hasAccess) {
        AccessCard(onRequestAccess, onPick)
        return
    }

    if (query.isBlank() && filter < 0 && recents.isNotEmpty()) {
        ContinueCard(recents.first()) { vm.open(recents.first()) }
    }

    SearchField(query) { query = it }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 10.dp)
    ) {
        item { FilterChip("All  ${docs.size}", filter < 0) { filter = -1 } }
        itemsIndexed(types) { i, t ->
            val n = counts[t] ?: 0
            if (n > 0) FilterChip("${t.title}  $n", filter == i) { filter = i }
        }
    }

    if (filtered.isEmpty() && !scanning) {
        EmptyState(if (docs.isEmpty()) "No documents found yet." else "Nothing matches your search.")
    } else {
        DocList(filtered, vm, wide)
    }
}

@Composable
private fun SimpleListTab(
    title: String,
    list: List<DocItem>,
    empty: String,
    vm: AppViewModel,
    onPick: () -> Unit
) {
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    ScreenHeader(title, "${list.size} documents") {
        GlassIconButton(Icons.Rounded.Add, "Open a file", onPick)
    }
    if (list.isEmpty()) EmptyState(empty) else DocList(list, vm, wide)
}

@Composable
private fun DocList(list: List<DocItem>, vm: AppViewModel, wide: Boolean) {
    val favs by vm.favorites.collectAsStateWithLifecycle()
    if (wide) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(340.dp),
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            gridItems(list, key = { it.key }) { d ->
                DocRow(d, d.key in favs, { vm.open(d) }, { vm.toggleFavorite(d) })
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(list, key = { it.key }) { d ->
                DocRow(d, d.key in favs, { vm.open(d) }, { vm.toggleFavorite(d) })
            }
        }
    }
}

@Composable
private fun ContinueCard(doc: DocItem, onOpen: () -> Unit) {
    val g = G
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 12.dp)
            .fillMaxWidth()
            .bounceClick(onOpen)
            .glass(RoundedCornerShape(26.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(g.accent.copy(alpha = 0.22f), g.accent2.copy(alpha = 0.22f))
                )
            )
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileBadge(doc.type, 54.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "CONTINUE READING",
                color = g.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Text(
                doc.name,
                color = g.text,
                fontFamily = Fonts.Reading,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                listOf(doc.type.title, formatSize(doc.size)).filter { it.isNotEmpty() }.joinToString("  ·  "),
                color = g.sub,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun DocRow(doc: DocItem, fav: Boolean, onOpen: () -> Unit, onFav: () -> Unit) {
    val g = G
    val date = remember(doc.modified) {
        if (doc.modified > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(doc.modified)) else ""
    }
    val meta = listOf(doc.type.title, formatSize(doc.size), date).filter { it.isNotEmpty() }.joinToString("  ·  ")
    Row(
        Modifier
            .fillMaxWidth()
            .bounceClick(onOpen)
            .glass(RoundedCornerShape(22.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
        Icon(
            Icons.Rounded.Star,
            contentDescription = "Star",
            tint = if (fav) Color(0xFFFFD60A) else g.sub.copy(alpha = 0.45f),
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .clickable(onClick = onFav)
                .padding(10.dp)
        )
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
                        PillButton("Refresh list", { vm.rescan() }, filled = false)
                        Spacer(Modifier.width(12.dp))
                        Text("${docs.size} found", color = g.sub, fontSize = 14.sp)
                    }
                }
            }
            SettingsCard("Privacy") {
                Text(
                    "• No internet permission – the app cannot go online.\n" +
                        "• No accounts, no ads, no analytics.\n" +
                        "• Password-protected PDFs are unlocked on-device; the password is never stored.\n" +
                        "• HTML pages are shown with scripts and network loads turned off.",
                    color = g.sub,
                    fontSize = 14.sp
                )
            }
            SettingsCard("About") {
                Text(
                    "QuickRead 1.1 · MIT licensed, open source.\n" +
                        "Created by MetaVault-IN · Designed with Claude (Anthropic).\n" +
                        "PDF unlock uses PdfBox-Android (Apache-2.0).\n" +
                        "Android ${Build.VERSION.RELEASE}",
                    color = g.sub,
                    fontSize = 14.sp
                )
            }
        }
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
    Row(
        modifier
            .fillMaxWidth(0.92f)
            .widthIn(max = 520.dp)
            .glass(CircleShape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        HomeTab.values().forEach { t ->
            val sel = t == selected
            val bg by animateColorAsState(
                targetValue = if (sel) g.accent.copy(alpha = 0.22f) else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "tabBg"
            )
            val tint by animateColorAsState(
                targetValue = if (sel) g.accent else g.sub,
                label = "tabTint"
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(t) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(t.icon, t.title, tint = tint, modifier = Modifier.size(24.dp))
                Text(t.title, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

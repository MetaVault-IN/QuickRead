package org.quickread

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** AES-256 tab: encrypt any file (up to 30 MB) or decrypt a ".aes" file. */
@Composable
fun AesTab(vm: AppViewModel, header: @Composable () -> Unit) {
    val g = G
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<File?>(null) }
    var decrypt by remember { mutableStateOf(false) }
    var needKey by remember { mutableStateOf(false) }   // decrypt: file was locked with a key
    var useKey by remember { mutableStateOf(false) }    // encrypt: random key instead of password
    var genKey by remember { mutableStateOf(AesVault.randomKey()) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ToolResult?>(null) }
    var usedKey by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val f = withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "tools")
                dir.listFiles()?.forEach { runCatching { it.delete() } }
                copyPickedToCache(ctx, uri, dir)
            }
            if (f == null) { error = "Could not read this file."; return@launch }
            error = null; result = null; usedKey = null; pw = ""; pw2 = ""
            file = f
            val mode = withContext(Dispatchers.IO) { AesVault.modeOf(f) }
            decrypt = f.name.endsWith(".aes", true) && mode >= 0
            needKey = mode == 1
            if (!decrypt) genKey = AesVault.randomKey()
        }
    }

    fun run() {
        val f = file ?: return
        val secret = if (decrypt) pw else if (useKey) genKey else pw
        val isKey = useKey
        busy = true; error = null; result = null; progress = 0f
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    val p: Progress = { x -> progress = x }
                    Result.success(
                        if (decrypt) AesVault.decrypt(ctx, f, secret, p)
                        else AesVault.encrypt(ctx, f, secret, isKey, p)
                    )
                } catch (e: ToolException) {
                    Result.failure(e)
                } catch (e: OutOfMemoryError) {
                    Result.failure(ToolException("This file is too large for the phone's memory."))
                } catch (e: Throwable) {
                    AppLog.error("AES-256", e)
                    Result.failure(e)
                }
            }
            busy = false
            r.onSuccess {
                result = it
                usedKey = if (!decrypt && isKey) genKey else null
                it.files.forEach { x -> vm.addFile(x) }
                vm.addLog((if (decrypt) "AES-256 decrypted: " else "AES-256 encrypted: ") + f.name)
            }.onFailure {
                error = it.message ?: "Something went wrong."
                vm.addLog("ERROR [AES-256] " + error)
            }
        }
    }

    val ready = file != null && !busy && when {
        decrypt -> pw.isNotEmpty()
        useKey -> true
        else -> pw.isNotEmpty() && pw == pw2
    }

    Column(Modifier.fillMaxSize()) {
        header()
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OptionCard("1. Choose a file") {
                Text(
                    file?.let { it.name + "  ·  " + formatSize(it.length()) } ?: "Any file type, up to 30 MB. Choose a .aes file to decrypt it.",
                    color = g.sub, fontSize = 14.sp
                )
                Spacer(Modifier.height(10.dp))
                PillButton(if (file == null) "Choose file" else "Choose another file", { picker.launch(arrayOf("*/*")) })
            }

            if (file != null && !decrypt) {
                OptionCard("2. Lock it with") {
                    ModePicker(useKey) { useKey = it }
                    Spacer(Modifier.height(14.dp))
                    if (useKey) {
                        KeyVault(genKey)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton("Copy key", { copyText(ctx, "QuickRead key", AesVault.rows(genKey).joinToString("\n")); vm.addLog("AES-256 key copied") }, Modifier.weight(1f))
                            PillButton("New key", { genKey = AesVault.randomKey() }, Modifier.weight(1f), filled = false)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x26FFB800)).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("!", color = Color(0xFFB27C00), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Save this key somewhere private before you encrypt. Lost key = lost file. Nobody can recover it, not even us.",
                                color = g.text, fontSize = 12.sp
                            )
                        }
                    } else {
                        PwField(pw, { pw = it }, "Password")
                        Spacer(Modifier.height(8.dp))
                        PwField(pw2, { pw2 = it }, "Repeat password")
                        Spacer(Modifier.height(12.dp))
                        StrengthBar(pw)
                        if (pw2.isNotEmpty() && pw != pw2) {
                            Spacer(Modifier.height(6.dp))
                            Text("Passwords are not the same.", color = Color(0xFFFF453A), fontSize = 12.sp)
                        }
                    }
                }
            }

            if (file != null && decrypt) {
                OptionCard("2. " + if (needKey) "Type the 64-character key" else "Type the password") {
                    TextBox(pw, { pw = it }, if (needKey) "64-character key" else "Password", KeyboardType.Password, !needKey)
                }
            }

            if (file != null) {
                PillButton(
                    if (busy) "Please wait…" else if (decrypt) "Decrypt" else "Encrypt with AES-256",
                    { if (ready) run() },
                    Modifier.fillMaxWidth(),
                    filled = ready
                )
            }
            if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = Color(0xFFFF453A), fontSize = 14.sp) }
            result?.let { r ->
                ResultCard(r, vm)
                usedKey?.let { k ->
                    OptionCard("Your key") {
                        KeyBlock(k)
                        Spacer(Modifier.height(10.dp))
                        PillButton("Copy key", { copyText(ctx, "QuickRead key", AesVault.rows(k).joinToString("\n")) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

private fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
private fun KeyBlock(key: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AesVault.rows(key).forEach {
            Text(
                it, color = G.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1
            )
        }
    }
}

private val KeyIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "Key", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
    ).addPath(
        pathData = androidx.compose.ui.graphics.vector.addPathNodes(
            "M12.65,10C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H17v4h4v-4h2v-4H12.65zM7,14c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z"
        ),
        fill = androidx.compose.ui.graphics.SolidColor(Color.Black)
    ).build()
}

/** Two big choice cards with one gradient pill that glides between them. */
@Composable
private fun ModePicker(useKey: Boolean, onChange: (Boolean) -> Unit) {
    val g = G
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(4.dp)
    ) {
        val w = maxWidth / 2
        val x by androidx.compose.animation.core.animateDpAsState(
            targetValue = if (useKey) w else 0.dp,
            animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 380f),
            label = "modeX"
        )
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset(x = x)
                    .width(w)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(g.accent, g.accent2)))
            )
        }
        Row(Modifier.fillMaxWidth()) {
            for (k in 0..1) {
                val sel = (k == 1) == useKey
                val main by androidx.compose.animation.animateColorAsState(if (sel) Color.White else g.text, label = "m1")
                val sub by androidx.compose.animation.animateColorAsState(if (sel) Color(0xCCFFFFFF) else g.sub, label = "m2")
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onChange(k == 1) }
                        .padding(vertical = 14.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    androidx.compose.material3.Icon(
                        if (k == 0) Icons.Rounded.Lock else KeyIcon,
                        null, tint = main, modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(if (k == 0) "Password" else "Secret key", color = main, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(if (k == 0) "You choose it" else "64 random characters", color = sub, fontSize = 11.sp, maxLines = 1)
                }
            }
        }
    }
}

/** The generated key shown like a vault card: dark, monospace, 4 rows. */
@Composable
private fun KeyVault(key: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF16163A), Color(0xFF2B1B52))))
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(KeyIcon, null, tint = Color(0xFFFFC400), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("YOUR SECRET KEY", color = Color(0xFFFFC400), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AesVault.rows(key).forEach {
                Text(
                    it, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun PwField(value: String, onChange: (String) -> Unit, hint: String) {
    val g = G
    var show by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, color = g.sub, fontSize = 15.sp)
            androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None
                else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                textStyle = androidx.compose.ui.text.TextStyle(color = g.text, fontSize = 16.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(g.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Text(
            if (show) "Hide" else "Show",
            color = g.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { show = !show }.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun StrengthBar(p: String) {
    val g = G
    var score = 0
    if (p.length >= 8) score++
    if (p.length >= 12) score++
    if (p.any { it.isUpperCase() } && p.any { it.isLowerCase() }) score++
    if (p.any { it.isDigit() } && p.any { !it.isLetterOrDigit() }) score++
    if (p.isEmpty()) score = 0
    val colors = listOf(Color(0xFFFF453A), Color(0xFFFF9F0A), Color(0xFF0A84FF), Color(0xFF30D158))
    val names = listOf("Too short", "Weak", "Okay", "Good", "Strong")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        for (i in 0 until 4) {
            val c by androidx.compose.animation.animateColorAsState(
                if (i < score) colors[(score - 1).coerceAtLeast(0)] else g.sub.copy(alpha = 0.22f),
                label = "str"
            )
            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c))
        }
    }
    Spacer(Modifier.height(4.dp))
    Text("Password strength: " + names[score], color = g.sub, fontSize = 12.sp)
}

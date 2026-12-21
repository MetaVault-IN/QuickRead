package org.quickread

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
                OptionCard("2. How to lock it") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton("My password", { useKey = false }, Modifier.weight(1f), filled = !useKey)
                        PillButton("64-character key", { useKey = true }, Modifier.weight(1f), filled = useKey)
                    }
                    Spacer(Modifier.height(12.dp))
                    if (useKey) {
                        KeyBlock(genKey)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Copy this key (4 rows) and keep it in a private safe place. Without it nobody can open the file again, not even us.",
                            color = g.sub, fontSize = 12.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton("Copy key", { copyText(ctx, "QuickRead key", AesVault.rows(genKey).joinToString("\n")); vm.addLog("AES-256 key copied") }, Modifier.weight(1f))
                            PillButton("New key", { genKey = AesVault.randomKey() }, Modifier.weight(1f), filled = false)
                        }
                    } else {
                        TextBox(pw, { pw = it }, "Password", KeyboardType.Password, true)
                        Spacer(Modifier.height(8.dp))
                        TextBox(pw2, { pw2 = it }, "Repeat password", KeyboardType.Password, true)
                        if (pw2.isNotEmpty() && pw != pw2) {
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

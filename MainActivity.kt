package com.nikkilink.app

import android.Manifest
import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder

private val BgDark = Color(0xFF07080D)
private val CardDark = Color(0xFF11131C)
private val CardDark2 = Color(0xFF171A26)
private val BorderSubtle = Color(0x18FFFFFF)
private val Indigo = Color(0xFF6366F1)
private val Cyan = Color(0xFF06B6D4)
private val Emerald = Color(0xFF10B981)
private val Amber = Color(0xFFF59E0B)
private val Rose = Color(0xFFF43F5E)
private val TextMain = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
        val svcIntent = Intent(this, BridgeService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Indigo,
                    background = BgDark,
                    surface = CardDark,
                    onBackground = TextMain,
                    onSurface = TextMain
                )
            ) {
                NikkiLinkApp()
            }
        }
    }
}

@Composable
fun NikkiLinkApp() {
    val ui by BridgeState.ui.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(Indigo, Cyan))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("NL", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("NikkiLink", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (ui.connected) Emerald.copy(alpha = 0.16f) else Amber.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    if (ui.connected) "● Connected" else "● Searching",
                                    color = if (ui.connected) Emerald else Amber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Text(ui.pcName, color = TextMuted, fontSize = 11.sp)
                    }
                }
                FilledTonalButton(
                    onClick = {
                        BridgeService.sendJson(JSONObject().apply {
                            put("type", if (ui.isLocked) "pc_unlock" else "pc_lock")
                        })
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (ui.isLocked) Emerald else CardDark2,
                        contentColor = if (ui.isLocked) Color.Black else Rose
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(if (ui.isLocked) "Unlock PC" else "Lock PC", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0D0F18)) {
                val items = listOf(
                    Triple("Remote", Icons.Default.DesktopWindows, 0),
                    Triple("Agents", Icons.Default.Bolt, 1),
                    Triple("AI Eye", Icons.Default.Visibility, 2),
                    Triple("AirHub", Icons.Default.Send, 3),
                    Triple("Setup", Icons.Default.Settings, 4)
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = tab == idx,
                        onClick = { tab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 10.sp) }
                    )
                }
            }
        }
    ) { pad ->
        Box(modifier = Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> RemotePcTab(ui)
                1 -> AgentsTab(ui)
                2 -> AiEyeTab(ui)
                3 -> AirHubTab(ui)
                4 -> SetupTab(ui)
            }
        }
    }
}

@Composable
fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardDark)
            .border(1.dp, BorderSubtle, RoundedCornerShape(20.dp))
            .padding(16.dp),
        content = content
    )
}

@Composable
fun RemotePcTab(ui: UiBridgeState) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    var showTheater by remember { mutableStateOf(false) }
    var showTypeDialog by remember { mutableStateOf(false) }
    var typeText by remember { mutableStateOf("") }
    val http = remember { OkHttpClient() }

    LaunchedEffect(ui.connected, ui.pcBaseUrl) {
        while (isActive && ui.connected && ui.pcBaseUrl.isNotBlank()) {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    val req = Request.Builder().url("${ui.pcBaseUrl}/api/pc/screenshot?t=${System.currentTimeMillis()}").build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
                        } else null
                    }
                } catch (_: Exception) { null }
            }
            if (bmp != null) bitmap = bmp
            delay(180)
        }
    }

    if (showTheater) {
        Dialog(
            onDismissRequest = { showTheater = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var fullSize by remember { mutableStateOf(IntSize(1, 1)) }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = "Fullscreen Laptop",
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { fullSize = it }
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val xPct = (offset.x / fullSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val yPct = (offset.y / fullSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    BridgeService.sendJson(JSONObject().apply {
                                        put("type", "pc_click")
                                        put("x", xPct)
                                        put("y", yPct)
                                    })
                                }
                            },
                        contentScale = ContentScale.Fit
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallBtn("Type") { showTypeDialog = true }
                    SmallBtn("R-Click") { sendQuick("right_click") }
                    SmallBtn("Close") { showTheater = false }
                }
            }
        }
    }

    if (showTypeDialog) {
        AlertDialog(
            onDismissRequest = { showTypeDialog = false },
            title = { Text("Type on Laptop") },
            text = {
                OutlinedTextField(
                    value = typeText,
                    onValueChange = { typeText = it },
                    placeholder = { Text("Enter text...") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (typeText.isNotBlank()) {
                        BridgeService.sendJson(JSONObject().apply {
                            put("type", "pc_agent")
                            put("command", "type $typeText")
                        })
                        typeText = ""
                    }
                    showTypeDialog = false
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { showTypeDialog = false }) { Text("Cancel") } }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Live Laptop Screen", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Tap anywhere to click on laptop", color = TextMuted, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallBtn("Type") { showTypeDialog = true }
                    SmallBtn("Full") { showTheater = true }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .onSizeChanged { boxSize = it }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val xPct = (offset.x / boxSize.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val yPct = (offset.y / boxSize.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            BridgeService.sendJson(JSONObject().apply {
                                put("type", "pc_click")
                                put("x", xPct)
                                put("y", yPct)
                            })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap!!.asImageBitmap(),
                        contentDescription = "Laptop Screen",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds
                    )
                } else {
                    Text(ui.statusNote, color = TextMuted, fontSize = 12.sp)
                }
            }
        }

        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Touch Trackpad", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallBtn("L") { sendQuick("left_click") }
                    SmallBtn("R") { sendQuick("right_click") }
                    SmallBtn("▲") { sendQuick("scroll_up") }
                    SmallBtn("▼") { sendQuick("scroll_down") }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(118.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardDark2)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                    .pointerInput(Unit) { detectTapGestures { sendQuick("left_click") } }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            BridgeService.sendJson(JSONObject().apply {
                                put("type", "pc_move")
                                put("dx", (dragAmount.x * 1.9f).toInt())
                                put("dy", (dragAmount.y * 1.9f).toInt())
                            })
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Slide finger to move cursor • Tap to click", color = TextMuted, fontSize = 12.sp)
            }
        }

        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("Vol -", Modifier.weight(1f)) { sendQuick("vol_down") }
                SmallBtn("Vol +", Modifier.weight(1f)) { sendQuick("vol_up") }
                SmallBtn("Mute", Modifier.weight(1f)) { sendQuick("mute") }
                SmallBtn("Play", Modifier.weight(1f)) { sendQuick("play_pause") }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("Desktop", Modifier.weight(1f)) { sendQuick("desktop") }
                SmallBtn("Switch", Modifier.weight(1f)) { sendQuick("alt_tab") }
                SmallBtn("Snap", Modifier.weight(1f)) { sendQuick("screenshot") }
                SmallBtn("Enter", Modifier.weight(1f)) { sendQuick("enter") }
            }
        }
    }
}

@Composable
fun AgentsTab(ui: UiBridgeState) {
    var cmd by remember { mutableStateOf("") }
    var shellCmd by remember { mutableStateOf("") }
    var shellOut by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient() }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) cmd = spoken
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Laptop Neural Agent", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Apps, Notepad writer, YouTube play, WhatsApp", color = TextMuted, fontSize = 11.sp)
                }
                IconButton(onClick = {
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    }
                    try { voiceLauncher.launch(i) } catch (_: Exception) {}
                }) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice", tint = Cyan)
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                placeholder = { Text("Open Notepad and write JEE Formulas...") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallBtn("Notepad + Write") { runPcCommand("Open Notepad and write Newton Laws of Motion") }
                SmallBtn("Play YouTube") { runPcCommand("Play lofi beats on YouTube") }
                SmallBtn("Downloads") { runPcCommand("Open Downloads") }
                SmallBtn("Calculator") { runPcCommand("Open Calculator") }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    if (cmd.isNotBlank()) { runPcCommand(cmd); cmd = "" }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Execute on Laptop", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF05060B)).padding(12.dp)) {
                Text(ui.pcAgentLog, color = Emerald, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }

        GlassCard {
            Text("Direct Windows CMD Terminal", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = shellCmd,
                    onValueChange = { shellCmd = it },
                    placeholder = { Text("ipconfig, dir...") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                )
                Button(onClick = {
                    val c = shellCmd.trim()
                    if (c.isNotEmpty() && ui.pcBaseUrl.isNotBlank()) {
                        shellCmd = ""
                        scope.launch(Dispatchers.IO) {
                            try {
                                val body = JSONObject().put("cmd", c).toString()
                                    .toRequestBody("application/json".toMediaTypeOrNull())
                                val req = Request.Builder().url("${ui.pcBaseUrl}/api/pc/shell").post(body).build()
                                http.newCall(req).execute().use { r ->
                                    val txt = JSONObject(r.body?.string() ?: "{}").optString("output", "Done.")
                                    withContext(Dispatchers.Main) { shellOut = txt }
                                }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) { shellOut = "Error: ${e.message}" }
                            }
                        }
                    }
                }) { Text("Run") }
            }
            if (shellOut.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF05060B)).padding(10.dp)) {
                    Text(shellOut, color = TextMain, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
fun AiEyeTab(ui: UiBridgeState) {
    val ctx = LocalContext.current
    var prompt by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("AI Screen Eye (Gemini)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("Scans your laptop screen to solve JEE problems or debug code", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = { Text("Optional: Solve Q4 with shortcut...") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    BridgeService.sendJson(JSONObject().apply {
                        put("type", "vision_solve")
                        put("prompt", prompt)
                    })
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Scan Laptop Screen & Solve", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("AI Solution", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    BridgeService.sendJson(JSONObject().apply {
                        put("type", "clipboard")
                        put("text", ui.visionAnswer)
                    })
                    Toast.makeText(ctx, "Copied to Laptop Clipboard", Toast.LENGTH_SHORT).show()
                }) { Text("Copy to PC", fontSize = 11.sp) }
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF05060B)).padding(12.dp)) {
                Text(ui.visionAnswer, color = TextMain, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun AirHubTab(ui: UiBridgeState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var clip by remember(ui.clipboardText) { mutableStateOf(ui.clipboardText) }
    var pcFiles by remember { mutableStateOf<List<Pair<String, Double>>>(emptyList()) }
    val http = remember { OkHttpClient() }

    fun refreshFiles() {
        if (ui.pcBaseUrl.isBlank()) return
        scope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder().url("${ui.pcBaseUrl}/api/files").build()
                http.newCall(req).execute().use { r ->
                    val arr = JSONObject(r.body?.string() ?: "{}").optJSONArray("files")
                    val list = mutableListOf<Pair<String, Double>>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            list.add(o.optString("name") to o.optDouble("size_kb", 0.0))
                        }
                    }
                    withContext(Dispatchers.Main) { pcFiles = list }
                }
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(ui.connected, ui.pcBaseUrl) { refreshFiles() }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && ui.pcBaseUrl.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                try {
                    val name = queryFileName(ctx, uri) ?: "phone_file"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.readBytes() ?: return@launch
                    val body = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("files", name, bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                        .build()
                    val req = Request.Builder().url("${ui.pcBaseUrl}/api/upload").post(body).build()
                    http.newCall(req).execute().close()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(ctx, "Sent $name to Laptop!", Toast.LENGTH_SHORT).show()
                        refreshFiles()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("Two-Way Clipboard", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = clip,
                onValueChange = { clip = it },
                placeholder = { Text("Paste text to send to laptop...") },
                modifier = Modifier.fillMaxWidth().height(100.dp),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        BridgeService.sendJson(JSONObject().apply { put("type", "clipboard"); put("text", clip) })
                        Toast.makeText(ctx, "Sent to Laptop", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                ) { Text("Send to PC") }
                OutlinedButton(
                    onClick = {
                        if (ui.pcBaseUrl.isNotBlank()) {
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val req = Request.Builder().url("${ui.pcBaseUrl}/api/clipboard").build()
                                    http.newCall(req).execute().use { r ->
                                        val t = JSONObject(r.body?.string() ?: "{}").optString("text", "")
                                        withContext(Dispatchers.Main) {
                                            clip = t
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("NikkiLink", t))
                                            Toast.makeText(ctx, "Pulled from Laptop", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)
                ) { Text("Pull PC") }
            }
        }

        GlassCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("AirHub File Transfer", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("Downloads/NikkiLink_Drop", color = TextMuted, fontSize = 11.sp)
                }
                TextButton(onClick = { refreshFiles() }) { Text("Refresh") }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { filePicker.launch("*/*") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Pick File & Send to Laptop", fontWeight = FontWeight.Bold) }

            if (pcFiles.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                pcFiles.take(12).forEach { (name, kb) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$name (${kb} KB)", fontSize = 12.sp, color = TextMain, modifier = Modifier.weight(1f))
                        SmallBtn("Get") {
                            val enc = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                            val req = DownloadManager.Request(Uri.parse("${ui.pcBaseUrl}/api/download/$enc")).apply {
                                setTitle(name)
                                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "NikkiLink/$name")
                            }
                            dm.enqueue(req)
                            Toast.makeText(ctx, "Downloading $name...", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SetupTab(ui: UiBridgeState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val http = remember { OkHttpClient() }
    var apiKey by remember { mutableStateOf("") }
    var passcode by remember { mutableStateOf("2026") }
    var cName by remember { mutableStateOf("") }
    var cPhone by remember { mutableStateOf("") }
    var manualIp by remember { mutableStateOf(ui.manualIp) }

    LaunchedEffect(ui.connected, ui.pcBaseUrl) {
        if (ui.pcBaseUrl.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url("${ui.pcBaseUrl}/api/settings").build()
                http.newCall(req).execute().use { r ->
                    val j = JSONObject(r.body?.string() ?: "{}")
                    withContext(Dispatchers.Main) {
                        apiKey = j.optString("gemini_api_key", "")
                        passcode = j.optString("passcode", "2026")
                    }
                }
            } catch (_: Exception) {}
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassCard {
            Text("Phone Control Permission", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                if (ui.accessibilityEnabled) "Accessibility Service is ON — Laptop can control this phone."
                else "Turn ON NikkiLink in Accessibility Settings so your laptop can tap, swipe, and type on this phone.",
                color = TextMuted, fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
            ) { Text(if (ui.accessibilityEnabled) "Accessibility Enabled ✓" else "Enable Phone Control") }
        }

        GlassCard {
            Text("Gemini API Key & Vault PIN", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = apiKey, onValueChange = { apiKey = it }, placeholder = { Text("AIzaSy...") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = passcode, onValueChange = { passcode = it }, placeholder = { Text("Lock PIN (2026)") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Button(onClick = {
                if (ui.pcBaseUrl.isBlank()) return@Button
                scope.launch(Dispatchers.IO) {
                    val body = JSONObject().put("gemini_api_key", apiKey).put("passcode", passcode).toString()
                        .toRequestBody("application/json".toMediaTypeOrNull())
                    http.newCall(Request.Builder().url("${ui.pcBaseUrl}/api/settings").post(body).build()).execute().close()
                    withContext(Dispatchers.Main) { Toast.makeText(ctx, "Saved!", Toast.LENGTH_SHORT).show() }
                }
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("Save Settings") }
        }

        GlassCard {
            Text("Add WhatsApp Contact", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = cName, onValueChange = { cName = it }, placeholder = { Text("father") }, modifier = Modifier.weight(0.4f))
                OutlinedTextField(value = cPhone, onValueChange = { cPhone = it }, placeholder = { Text("919876543210") }, modifier = Modifier.weight(0.6f))
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                if (ui.pcBaseUrl.isBlank() || cName.isBlank() || cPhone.isBlank()) return@Button
                val n = cName.trim(); val p = cPhone.trim()
                cName = ""; cPhone = ""
                scope.launch(Dispatchers.IO) {
                    val body = JSONObject().put("contact_name", n).put("contact_phone", p).toString()
                        .toRequestBody("application/json".toMediaTypeOrNull())
                    http.newCall(Request.Builder().url("${ui.pcBaseUrl}/api/settings").post(body).build()).execute().close()
                    withContext(Dispatchers.Main) { Toast.makeText(ctx, "Contact Saved!", Toast.LENGTH_SHORT).show() }
                }
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("+ Save Contact") }
        }

        GlassCard {
            Text("Fallback Laptop IP (Optional)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text("Leave blank for automatic Wi-Fi discovery. Only set if your router blocks broadcasts.", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = manualIp, onValueChange = { manualIp = it }, placeholder = { Text("Auto (Recommended)") }, modifier = Modifier.weight(1f))
                SmallBtn("Apply") {
                    BridgeState.update { it.copy(manualIp = manualIp.trim()) }
                    Toast.makeText(ctx, "Updated connection target", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
fun SmallBtn(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun sendQuick(action: String) {
    BridgeService.sendJson(JSONObject().apply {
        put("type", "pc_quick")
        put("action", action)
    })
}

private fun runPcCommand(command: String) {
    BridgeService.sendJson(JSONObject().apply {
        put("type", "pc_agent")
        put("command", command)
    })
}

private fun queryFileName(ctx: Context, uri: Uri): String? {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
    }
    return null
}

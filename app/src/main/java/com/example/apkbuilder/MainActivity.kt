package com.example.apkbuilder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Root() } } }
    }
}

fun install(ctx: Context, apk: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", apk)
    ctx.startActivity(Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun Root() {
    var splash by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(1500); splash = false }
    if (splash) Splash() else App()
}

@Composable
fun Splash() {
    Box(Modifier.fillMaxSize().background(Color(0xFF1E3A8A)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_logo_fg), null, Modifier.size(200.dp))
            Text("APK Builder", color = Color.White, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences("cfg", 0) }
    var url by remember { mutableStateOf(sp.getString("u", "")!!) }
    var ready by remember { mutableStateOf(Local.ready(ctx)) }
    var licensed by remember { mutableStateOf(Local.licensed(ctx)) }
    var showTools by remember { mutableStateOf(false) }
    var zip by remember { mutableStateOf<Uri?>(null) }
    var release by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var apk by remember { mutableStateOf<File?>(null) }
    val log = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { zip = it ?: zip }
    val addLog: (String) -> Unit = { log.add(it); if (log.size > 300) log.removeAt(0) }
    fun run(block: () -> Unit) {
        busy = true
        scope.launch(Dispatchers.IO) {
            try { block() } catch (e: Exception) { addLog("خطأ: ${e.message}") }
            busy = false
        }
    }

    val pickTc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) run { Local.installToolchainFrom(ctx, u, addLog); ready = Local.ready(ctx); licensed = Local.licensed(ctx); showTools = false }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("1) الأدوات: " + if (ready) "جاهزة ✓" + (if (licensed) " (الترخيص مقبول ✓)" else "") else "غير مثبتة")
        if (ready) TextButton({ showTools = !showTools }) { Text(if (showTools) "إخفاء" else "تغيير الأدوات") }
        if (!ready || showTools) {
        OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(),
            label = { Text("رابط ZIP للأدوات (jdk / gradle / sdk)") }, singleLine = true)
        Button(enabled = !busy && url.startsWith("http"), modifier = Modifier.fillMaxWidth(), onClick = {
            sp.edit().putString("u", url).apply()
            run { Local.installToolchain(ctx, url.trim(), addLog); ready = Local.ready(ctx); licensed = Local.licensed(ctx); showTools = false }
        }) { Text("تثبيت الأدوات") }

        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(),
            onClick = { pickTc.launch(arrayOf("application/zip", "application/octet-stream")) }) {
            Text("أو: اختيار ZIP الأدوات من الهاتف")
        }

        }
        if (ready && !licensed) OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(),
            onClick = { run { Local.acceptLicenses(ctx, addLog); licensed = Local.licensed(ctx) } }) { Text("قبول ترخيص Android SDK") }

        Text("2) المشروع")
        OutlinedButton({ pick.launch(arrayOf("application/zip", "application/octet-stream")) }, Modifier.fillMaxWidth()) {
            Text(zip?.lastPathSegment ?: "اختيار مشروع Kotlin (ZIP)")
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(offline, { offline = it }); Text("بدون إنترنت (يستخدم الكاش)")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!release, { release = false }, { Text("Debug") })
            FilterChip(release, { release = true }, { Text("Release (موقّع)") })
        }
        Button(enabled = !busy && ready && zip != null, modifier = Modifier.fillMaxWidth(), onClick = {
            apk = null; log.clear()
            run {
                addLog("استيراد المشروع...")
                val proj = Local.importProject(ctx, zip!!)
                apk = Local.build(ctx, proj, offline, release, addLog)
                addLog("تم! APK جاهز ✓")
            }
        }) { Text(if (busy) "جارٍ العمل..." else "ابنِ APK") }
        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(),
            onClick = { run { Local.clean(ctx, addLog) } }) { Text("مسح الكاش") }
        apk?.let { f -> Button({ install(ctx, f) }, Modifier.fillMaxWidth()) { Text("تثبيت التطبيق") } }
        log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

package com.shamroukh.filekeeper

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.*
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.io.File

class Main : ComponentActivity() {
    private var allowed by mutableStateOf(false)
    private var resumes by mutableIntStateOf(0)
    override fun onResume() {
        super.onResume()
        allowed = Environment.isExternalStorageManager()
        resumes++
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            MaterialTheme(darkColorScheme(primary = Gold, secondary = Teal, onPrimary = Color(0xFF1B1405),
                background = Color(0xFF0E1320), surface = Color(0xFF0E1320),
                surfaceContainer = Color(0xFF141B2C), secondaryContainer = Color(0xFF2A3350))) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) {
                        if (!allowed) Permission() else {
                            var page by remember { mutableIntStateOf(0) }
                            Column(Modifier.statusBarsPadding()) {
                                TabRow(page) {
                                    listOf("الأساسي", "أدوات", "الأمان", "المزيد").forEachIndexed { i, t ->
                                        Tab(page == i, { page = i }, text = { Text(t) })
                                    }
                                }
                                when (page) {
                                    0 -> App()
                                    1 -> Tools(resumes)
                                    2 -> Security(resumes)
                                    else -> More()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun More() {
    var mode by remember { mutableIntStateOf(0) }
    Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp)) {
        TabRow(mode) {
            listOf("الجهاز", "ضغط الصور", "قديم", "نسخ APK").forEachIndexed { i, t ->
                Tab(mode == i, { mode = i }, text = { Text(t) })
            }
        }
        when (mode) {
            0 -> Device()
            3 -> Backup()
            else -> key(mode) { Picker(mode == 1) }
        }
    }
}

@Composable
fun Device() {
    val c = LocalContext.current
    var info by remember { mutableStateOf(listOf<String>()) }
    var screen by remember { mutableIntStateOf(-1) }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    LaunchedEffect(Unit) {
        while (true) {
            val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val memory = ActivityManager.MemoryInfo()
            c.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
            val health = when (b?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "كويسة"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "سخونة زيادة"
                BatteryManager.BATTERY_HEALTH_DEAD -> "تالفة"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "جهد زايد"
                else -> "غير معروفة"
            }
            info = listOf(
                "الموبايل: ${Build.MANUFACTURER} ${Build.MODEL}",
                "أندرويد: ${Build.VERSION.RELEASE}",
                "البطارية: ${b?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)}%",
                "حالتها: $health",
                "الحرارة: ${(b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f} مئوية",
                "الجهد: ${b?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)} mV",
                "الرام الفاضية: ${Formatter.formatFileSize(c, memory.availMem)} من ${Formatter.formatFileSize(c, memory.totalMem)}")
            delay(2000)
        }
    }
    LazyColumn {
        items(info) { Text(it, Modifier.padding(vertical = 8.dp)) }
        item {
            Button({ screen = 0 }, Modifier.fillMaxWidth()) { Text("اختبار الشاشة") }
            Button({ c.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE)) },
                Modifier.fillMaxWidth()) { Text("اختبار الاهتزاز") }
            Button({ tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 800) }, Modifier.fillMaxWidth()) { Text("اختبار السماعة") }
        }
    }
    val colors = listOf(Color.Red, Color.Green, Color.Blue, Color.White, Color.Black)
    if (screen in colors.indices) Dialog({ screen = -1 }, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(colors[screen]).clickable { screen++ })
    }
}

fun shrink(c: Context, f: File): Boolean = runCatching {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
    val out = File(f.parentFile, "${f.nameWithoutExtension}_small_${System.currentTimeMillis()}.jpg")
    out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 70, it) }
    bitmap.recycle()
    if (out.length() < f.length()) {
        out.setLastModified(f.lastModified())
        toTrash(c, listOf(f)) == 0
    } else {
        out.delete()
        false
    }
}.getOrDefault(false)

@Composable
fun Picker(images: Boolean) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<File>()) }
    val list by produceState<List<File>?>(null, version) {
        value = null
        value = withContext(Dispatchers.IO) {
            if (images) listOf("DCIM", "Pictures", "Download").flatMap { walk(File(root, it)).toList() }
                .filter { it.extension.lowercase() in listOf("jpg", "jpeg") && it.length() > 1_000_000 && "_small_" !in it.name }
                .sortedByDescending { it.length() }
            else walk(root).filter { !it.path.startsWith("${root.path}/Android/") && System.currentTimeMillis() - it.lastModified() > 365L * 86_400_000 }
                .sortedByDescending { it.length() }.take(500).toList()
        }
    }
    Button({
        busy = true
        scope.launch {
            val done = withContext(Dispatchers.IO) { if (images) picked.count { shrink(c, it) } else picked.size - toTrash(c, picked) }
            toast(c, "تم $done من ${picked.size}")
            picked = emptySet()
            busy = false
            version++
        }
    }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty() && !busy) {
        Text(if (busy) "جاري التنفيذ" else if (images) "اضغط المحدد (${picked.size})" else "للسلة (${picked.size})")
    }
    if (images) Text("الأصل بيروح السلة، والنسخة المضغوطة بتفقد بيانات التصوير زي المكان", style = MaterialTheme.typography.bodySmall)
    val files = list
    if (files == null) CircularProgressIndicator() else LazyColumn {
        items(files, key = { it.path }) { f ->
            FileRow(f, f in picked, { picked = if (it) picked + f else picked - f }) { open(c, f) }
        }
    }
}

@Composable
fun Backup() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps = remember { c.packageManager.getInstalledApplications(0).filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 } }
    Text("النسخ بتتحفظ في Download/APK", style = MaterialTheme.typography.bodySmall)
    LazyColumn {
        items(apps) { a ->
            val name = remember(a) { appName(c, a.packageName) }
            TextButton({
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { File(a.sourceDir).copyTo(File(root, "Download/APK/${a.packageName}.apk"), true) }.isSuccess
                    }
                    toast(c, if (!ok) "فشل النسخ" else if (a.splitSourceDirs == null) "اتحفظت" else "اتحفظ الملف الأساسي بس، وممكن مايتثبتش لوحده")
                }
            }) { Text(name) }
        }
    }
}

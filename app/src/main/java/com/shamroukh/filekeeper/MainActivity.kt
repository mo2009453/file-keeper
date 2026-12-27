package com.shamroukh.filekeeper

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.*
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

val Gold = Color(0xFFE3B766)
val Teal = Color(0xFF5EC2B7)
val root: File = Environment.getExternalStorageDirectory()
val trash = File(root, ".FileKeeperTrash")

data class Scan(val types: Map<String, Long>, val big: List<File>, val junk: List<File>)

fun scan(): Scan {
    val types = linkedMapOf("صور" to 0L, "فيديو" to 0L, "صوت" to 0L, "مستندات" to 0L, "ملفات APK" to 0L)
    val big = mutableListOf<File>()
    val junk = mutableListOf<File>()
    root.walkTopDown().onEnter { it != trash && it != File(root, "Android") }.forEach { f ->
        if (f.isDirectory) {
            if (f != root && f.list()?.isEmpty() == true) junk += f
        } else {
            val ext = f.extension.lowercase()
            val type = when (ext) {
                "jpg", "jpeg", "png", "gif", "webp", "heic" -> "صور"
                "mp4", "mkv", "mov", "3gp", "webm" -> "فيديو"
                "mp3", "m4a", "opus", "ogg", "wav", "aac" -> "صوت"
                "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt" -> "مستندات"
                "apk" -> "ملفات APK"
                else -> null
            }
            if (type != null) types[type] = types.getValue(type) + f.length()
            if (ext in listOf("apk", "tmp", "temp", "log")) junk += f
            if (f.length() > 100L * 1024 * 1024) big += f
        }
    }
    return Scan(types, big.sortedByDescending { it.length() }, junk)
}

fun prefs(c: Context) = c.getSharedPreferences("trash", Context.MODE_PRIVATE)

fun toTrash(c: Context, files: Collection<File>): Int {
    trash.mkdirs()
    File(trash, ".nomedia").createNewFile()
    return files.count { f ->
        val t = File(trash, "${System.nanoTime()}_${f.name}")
        val ok = f != root && f.renameTo(t)
        if (ok) prefs(c).edit().putString(t.name, f.absolutePath).apply()
        !ok
    }
}

fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

fun open(c: Context, f: File) {
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
    runCatching {
        val uri = FileProvider.getUriForFile(c, "com.shamroukh.filekeeper.files", f)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }.onFailure { toast(c, "مفيش تطبيق يفتح الملف ده") }
}

class MainActivity : ComponentActivity() {
    private var allowed by mutableStateOf(false)
    override fun onResume() {
        super.onResume()
        allowed = Environment.isExternalStorageManager()
    }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContent {
            MaterialTheme(darkColorScheme(primary = Gold, secondary = Teal, onPrimary = Color(0xFF1B1405),
                background = Color(0xFF0E1320), surface = Color(0xFF0E1320), surfaceVariant = Color(0xFF182033),
                surfaceContainer = Color(0xFF141B2C), secondaryContainer = Color(0xFF2A3350))) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize()) { if (allowed) App() else Permission() }
                }
            }
        }
    }
}

@Composable
fun Permission() {
    val c = LocalContext.current
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("محتاجين إذن الوصول لكل الملفات علشان نقدر ندير الذاكرة")
        Spacer(Modifier.height(20.dp))
        Button(onClick = {
            c.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${c.packageName}")))
        }) { Text("اسمح بالوصول") }
    }
}

@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    val result by produceState<Scan?>(null, version) { value = null; value = withContext(Dispatchers.IO) { scan() } }
    val tabs = listOf("الرئيسية" to Icons.Default.Home, "الملفات" to Icons.Default.Menu,
        "التنظيف" to Icons.Default.Search, "السلة" to Icons.Default.Delete)
    Scaffold(bottomBar = {
        NavigationBar {
            tabs.forEachIndexed { i, t ->
                NavigationBarItem(tab == i, { tab = i }, { Icon(t.second, null) }, label = { Text(t.first) })
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            Text(tabs[tab].first, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 12.dp))
            when (tab) {
                0 -> Home(result) { version++ }
                1 -> Files { version++ }
                2 -> Clean(result) { version++ }
                else -> Trash { version++ }
            }
        }
    }
}

@Composable
fun Home(scan: Scan?, refresh: () -> Unit) {
    val c = LocalContext.current
    val stat = remember(scan) { StatFs(root.path) }
    val used = stat.totalBytes - stat.availableBytes
    val ratio = used.toFloat() / stat.totalBytes
    fun format(n: Long) = Formatter.formatFileSize(c, n)
    val cache = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    LazyColumn(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Box(Modifier.size(220.dp), Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(12.dp)) {
                    val s = Stroke(18.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(Color(0xFF2A3350), 135f, 270f, false, style = s)
                    drawArc(Brush.linearGradient(listOf(Teal, Gold)), 135f, 270f * ratio, false, style = s)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${(ratio * 100).toInt()}%", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                    Text("مستخدم ${format(used)}")
                    Text("فاضي ${format(stat.availableBytes)}", color = Teal)
                }
            }
        }
        item {
            Button({
                runCatching { cache.launch(Intent(StorageManager.ACTION_CLEAR_APP_CACHE)) }
                    .onFailure { toast(c, "موبايلك مش بيدعم المسح المباشر للكاش") }
            }, Modifier.fillMaxWidth().height(54.dp)) { Text("مسح كاش كل التطبيقات") }
            TextButton(refresh) { Text("إعادة الفحص") }
        }
        if (scan == null) item { CircularProgressIndicator() }
        else items(scan.types.toList()) { (name, bytes) ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(18.dp)) {
                    Text(name, Modifier.weight(1f))
                    Text(format(bytes), color = Gold)
                }
            }
        }
    }
}

@Composable
fun FileRow(f: File, checked: Boolean, check: (Boolean) -> Unit, label: String = f.name, click: () -> Unit) {
    val c = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, check)
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 2, color = if (f.isDirectory) Gold else Color.Unspecified)
            Text(if (f.isDirectory) "فولدر" else Formatter.formatFileSize(c, f.length()), style = MaterialTheme.typography.bodySmall)
        }
    }
    HorizontalDivider()
}

@Composable
fun Files(changed: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf(root) }
    var picked by remember { mutableStateOf(setOf<File>()) }
    var clip by remember { mutableStateOf(setOf<File>()) }
    var moving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var newName by remember { mutableStateOf<String?>(null) }
    val list = remember(dir, version) {
        dir.listFiles().orEmpty().filter { it != trash }.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
    }
    fun done() { picked = emptySet(); version++; changed() }
    BackHandler(dir != root) { dir = dir.parentFile ?: root; picked = emptySet() }
    Text(dir.path.removePrefix(root.path).ifEmpty { "الذاكرة الداخلية" }, color = Teal)
    Row {
        if (picked.isNotEmpty()) {
            TextButton({ clip = picked; moving = false; picked = emptySet() }) { Text("نسخ") }
            TextButton({ clip = picked; moving = true; picked = emptySet() }) { Text("نقل") }
            TextButton({
                val failed = toTrash(c, picked)
                if (failed > 0) toast(c, "تعذر حذف $failed")
                done()
            }) { Text("للسلة") }
            if (picked.size == 1) TextButton({ newName = picked.first().name }) { Text("تسمية") }
        }
        if (clip.isNotEmpty()) TextButton(enabled = !busy, onClick = {
            busy = true
            val target = dir
            scope.launch {
                val failed = withContext(Dispatchers.IO) {
                    clip.count { src ->
                        val dest = File(target, src.name)
                        val inside = (target.path + "/").startsWith(src.path + "/")
                        if (dest.exists() || inside) true
                        else if (moving) !src.renameTo(dest)
                        else !runCatching { src.copyRecursively(dest) }.getOrDefault(false)
                    }
                }
                if (failed > 0) toast(c, "تعذر لصق $failed (ممكن الاسم موجود)")
                clip = emptySet()
                busy = false
                done()
            }
        }) { Text(if (busy) "جاري اللصق" else "لصق هنا") }
    }
    LazyColumn {
        items(list, key = { it.path }) { f ->
            FileRow(f, f in picked, { picked = if (it) picked + f else picked - f }) {
                if (f.isDirectory) { dir = f; picked = emptySet() } else open(c, f)
            }
        }
    }
    newName?.let { name ->
        AlertDialog(onDismissRequest = { newName = null },
            title = { Text("إعادة تسمية") },
            text = { OutlinedTextField(name, { newName = it }) },
            confirmButton = {
                TextButton({
                    val src = picked.firstOrNull()
                    val ok = src != null && name.isNotBlank() && '/' !in name &&
                        !File(src.parentFile, name).exists() && src.renameTo(File(src.parentFile, name))
                    if (!ok) toast(c, "الاسم مش مناسب")
                    newName = null
                    done()
                }) { Text("حفظ") }
            })
    }
}

@Composable
fun Clean(scan: Scan?, changed: () -> Unit) {
    val c = LocalContext.current
    var picked by remember(scan) { mutableStateOf(setOf<File>()) }
    if (scan == null) { CircularProgressIndicator(); return }
    Button({
        val failed = toTrash(c, picked)
        toast(c, if (failed > 0) "تعذر حذف $failed" else "اتنقلوا للسلة، فضيها علشان المساحة تفضى")
        changed()
    }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty()) { Text("انقل المحدد للسلة (${picked.size})") }
    LazyColumn {
        listOf("مخلفات وملفات APK وفولدرات فاضية" to scan.junk, "ملفات أكبر من 100 ميجا" to scan.big.filter { it !in scan.junk })
            .forEach { (title, files) ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton({ picked = picked + files }) { Text("تحديد الكل") }
                    }
                }
                items(files) { f ->
                    FileRow(f, f in picked, { picked = if (it) picked + f else picked - f }, f.path.removePrefix(root.path)) {
                        if (f.isFile) open(c, f)
                    }
                }
            }
    }
}

@Composable
fun Trash(changed: () -> Unit) {
    val c = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val list = remember(version) { trash.listFiles().orEmpty().filter { it.name != ".nomedia" } }
    Button({ confirm = true }, enabled = list.isNotEmpty()) { Text("تفريغ السلة نهائيا") }
    LazyColumn {
        items(list, key = { it.path }) { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.name.substringAfter('_'), Modifier.weight(1f))
                TextButton({
                    val old = prefs(c).getString(f.name, null)?.let { File(it) }
                    old?.parentFile?.mkdirs()
                    if (old == null || old.exists() || !f.renameTo(old)) toast(c, "تعذر الاسترجاع")
                    version++
                    changed()
                }) { Text("استرجاع") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("حذف نهائي؟") },
        text = { Text("مش هتقدر تسترجع الملفات دي بعد كده") },
        confirmButton = {
            TextButton({
                list.forEach { it.deleteRecursively() }
                confirm = false
                version++
                changed()
            }) { Text("احذف") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("إلغاء") } })
}

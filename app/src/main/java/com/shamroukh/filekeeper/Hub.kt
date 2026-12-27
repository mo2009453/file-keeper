package com.shamroukh.filekeeper

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.io.File
import java.security.MessageDigest
import java.util.zip.*

class Hub : ComponentActivity() {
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
                                    listOf("الأساسي", "أدوات متقدمة").forEachIndexed { i, t ->
                                        Tab(page == i, { page = i }, text = { Text(t) })
                                    }
                                }
                                if (page == 0) App() else Tools(resumes)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Tools(resumes: Int) {
    var mode by remember { mutableIntStateOf(0) }
    Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp)) {
        TabRow(mode) {
            listOf("التطبيقات", "المكرر", "واتساب", "بحث").forEachIndexed { i, t ->
                Tab(mode == i, { mode = i }, text = { Text(t) })
            }
        }
        if (mode == 0) Apps(resumes) else key(mode) { FileTool(mode) }
    }
}

data class AppItem(val name: String, val pkg: String, val cache: Long)

fun apps(c: Context): List<AppItem> {
    val pm = c.packageManager
    val stats = c.getSystemService(StorageStatsManager::class.java)
    return pm.getInstalledApplications(0)
        .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != c.packageName }
        .map {
            val size = runCatching { stats.queryStatsForPackage(it.storageUuid, it.packageName, Process.myUserHandle()).cacheBytes }.getOrDefault(0L)
            AppItem(pm.getApplicationLabel(it).toString(), it.packageName, size)
        }.sortedByDescending { it.cache }
}

@Composable
fun Apps(resumes: Int) {
    val c = LocalContext.current
    val ops = c.getSystemService(AppOpsManager::class.java)
    val usage = remember(resumes) {
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }
    if (!usage) {
        Button({ c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("فعّل إذن بيانات الاستخدام") }
        return
    }
    val list by produceState(emptyList<AppItem>(), resumes) { value = withContext(Dispatchers.IO) { apps(c) } }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var queue by remember { mutableStateOf(listOf<String>()) }
    fun settings(p: String) = c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p")))
    Button({
        val q = queue.ifEmpty { picked.toList() }
        queue = q.drop(1)
        if (queue.isEmpty()) picked = emptySet()
        settings(q.first())
    }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty()) {
        Text(if (queue.isEmpty()) "نظّف كاش المحدد (${picked.size})" else "التطبيق التالي (باقي ${queue.size})")
    }
    Text("في كل صفحة: التخزين ثم مسح ذاكرة التخزين المؤقت، وارجع", style = MaterialTheme.typography.bodySmall)
    LazyColumn {
        items(list, key = { it.pkg }) { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(a.pkg in picked, { picked = if (it) picked + a.pkg else picked - a.pkg; queue = emptyList() })
                Column(Modifier.weight(1f).clickable { settings(a.pkg) }) {
                    Text(a.name)
                    Text("الكاش " + Formatter.formatFileSize(c, a.cache), color = Teal)
                }
                TextButton({ c.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}"))) }) { Text("إزالة") }
            }
        }
    }
}

fun walk(from: File) = from.walkTopDown().onEnter { it != trash && it != File(root, "Android/data") && it != File(root, "Android/obb") }.filter { it.isFile }

fun hash(f: File): String {
    val md = MessageDigest.getInstance("MD5")
    f.inputStream().use { s ->
        val buf = ByteArray(65536)
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

// Returns only the extra copies; the first file of each group is kept.
fun duplicates() = walk(root).filter { it.length() > 50_000 && !it.path.startsWith("${root.path}/Android/") }
    .groupBy { it.length() }.values.filter { it.size > 1 }
    .flatMap { same -> same.groupBy { runCatching { hash(it) }.getOrDefault(it.path) }.values.flatMap { it.sortedBy { f -> f.lastModified() }.drop(1) } }

fun zip(files: Collection<File>) {
    val out = File(root, "Download/archive_${System.currentTimeMillis()}.zip")
    out.parentFile?.mkdirs()
    ZipOutputStream(out.outputStream()).use { z ->
        files.forEachIndexed { i, f ->
            z.putNextEntry(ZipEntry("${i}_${f.name}"))
            f.inputStream().use { it.copyTo(z) }
        }
    }
}

fun unzip(f: File) {
    val dir = File(f.parentFile, "${f.nameWithoutExtension}_${System.currentTimeMillis()}")
    ZipInputStream(f.inputStream()).use { z ->
        while (true) {
            val e = z.nextEntry ?: break
            val t = File(dir, e.name)
            require(t.canonicalPath.startsWith(dir.canonicalPath + "/"))
            if (e.isDirectory) t.mkdirs() else {
                t.parentFile?.mkdirs()
                t.outputStream().use { z.copyTo(it) }
            }
        }
    }
}

@Composable
fun FileTool(mode: Int) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(listOf<File>()) }
    var picked by remember { mutableStateOf(setOf<File>()) }
    var busy by remember { mutableStateOf(false) }
    fun run(work: () -> List<File>) {
        busy = true
        picked = emptySet()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { work() } }.onSuccess { list = it }.onFailure { toast(c, "العملية فشلت") }
            busy = false
        }
    }
    val find: () -> List<File> = {
        when (mode) {
            1 -> duplicates()
            2 -> walk(File(root, "Android/media/com.whatsapp/WhatsApp/Media")).filter { it.name != ".nomedia" }.sortedByDescending { it.length() }.toList()
            else -> if (query.isBlank()) emptyList() else walk(root).filter { it.name.contains(query, true) }.take(500).toList()
        }
    }
    if (mode == 3) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("اسم الملف") })
    Row {
        Button({ run(find) }, enabled = !busy) { Text(if (busy) "جاري" else "ابحث") }
        TextButton({ picked = list.toSet() }) { Text("تحديد الكل") }
        TextButton({ toTrash(c, picked); list = list.filter { it.exists() }; picked = emptySet() }, enabled = picked.isNotEmpty() && !busy) { Text("للسلة") }
        if (mode == 3) TextButton({ val s = picked; run { zip(s); find() } }, enabled = picked.isNotEmpty() && !busy) { Text("ضغط") }
    }
    Text("${list.size} ملف، " + Formatter.formatFileSize(c, list.sumOf { it.length() }), color = Teal)
    LazyColumn {
        items(list, key = { it.path }) { f ->
            Column {
                FileRow(f, f in picked, { picked = if (it) picked + f else picked - f }, f.path.removePrefix(root.path)) { open(c, f) }
                if (f.extension.equals("zip", true)) TextButton({ run { unzip(f); find() } }, enabled = !busy) { Text("فك الضغط") }
            }
        }
    }
}

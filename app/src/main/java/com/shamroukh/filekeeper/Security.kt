package com.shamroukh.filekeeper

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.format.Formatter
import android.view.accessibility.AccessibilityManager
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import java.io.File

class Shell : ComponentActivity() {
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
                                    listOf("الأساسي", "أدوات", "الأمان والنت").forEachIndexed { i, t ->
                                        Tab(page == i, { page = i }, text = { Text(t) })
                                    }
                                }
                                when (page) {
                                    0 -> App()
                                    1 -> Tools(resumes)
                                    else -> Security(resumes)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

data class Line(val title: String, val detail: String, val pkg: String? = null, val file: File? = null, val score: Long = 0)

fun appName(c: Context, pkg: String) = runCatching {
    c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

fun audit(c: Context): List<Line> {
    val pm = c.packageManager
    val access = c.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).map { it.resolveInfo.serviceInfo.packageName }
    val admins = c.getSystemService(DevicePolicyManager::class.java).activeAdmins?.map { it.packageName }.orEmpty()
    val listeners = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
    val stores = listOf("com.android.vending", "com.sec.android.app.samsungapps")
    val device = mutableListOf<Line>()
    if (!c.getSystemService(KeyguardManager::class.java).isDeviceSecure) device += Line("مفيش قفل شاشة", "فعّل رقم سري أو بصمة", score = 100)
    if (Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1) device += Line("تصحيح USB شغال", "اقفله لو مش محتاجه", score = 99)
    device += Line("آخر تحديث أمان", Build.VERSION.SECURITY_PATCH, score = 98)
    val apps = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).mapNotNull { p ->
        val info = p.applicationInfo ?: return@mapNotNull null
        val pkg = p.packageName
        if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0 || pkg == c.packageName) return@mapNotNull null
        val granted = p.requestedPermissions.orEmpty().filterIndexed { i, _ ->
            (p.requestedPermissionsFlags?.get(i) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        }
        val why = mutableListOf<String>()
        var score = 0L
        fun flag(on: Boolean, points: Int, text: String) { if (on) { why += text; score += points } }
        flag(pkg in access, 5, "إمكانية الوصول (يقرا الشاشة)")
        flag(pkg in admins, 4, "مسؤول جهاز")
        flag("$pkg/" in listeners, 2, "يقرا الإشعارات")
        flag(runCatching { pm.getInstallSourceInfo(pkg).installingPackageName }.getOrNull() !in stores, 3, "من بره المتجر")
        flag(granted.any { it.endsWith("_SMS") }, 2, "الرسائل")
        flag(granted.any { it.endsWith("RECORD_AUDIO") }, 1, "الميكروفون")
        flag(granted.any { it.endsWith("CAMERA") }, 1, "الكاميرا")
        flag(granted.any { it.endsWith("_LOCATION") }, 1, "الموقع")
        if (score < 3) null else Line(appName(c, pkg), why.joinToString("، "), pkg, score = score)
    }
    return device + apps.sortedByDescending { it.score }
}

fun usage(c: Context): List<Line> {
    val manager = c.getSystemService(NetworkStatsManager::class.java)
    val now = System.currentTimeMillis()
    val totals = mutableMapOf<Int, Long>()
    @Suppress("DEPRECATION")
    listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE).forEach { type ->
        runCatching {
            manager.querySummary(type, null, now - 30L * 86_400_000, now).use { s ->
                val bucket = NetworkStats.Bucket()
                while (s.hasNextBucket()) {
                    s.getNextBucket(bucket)
                    totals[bucket.uid] = (totals[bucket.uid] ?: 0L) + bucket.rxBytes + bucket.txBytes
                }
            }
        }
    }
    return totals.entries.sortedByDescending { it.value }.take(30).map { (uid, bytes) ->
        val pkg = c.packageManager.getPackagesForUid(uid)?.firstOrNull()
        Line(pkg?.let { appName(c, it) } ?: "النظام وغيره", Formatter.formatFileSize(c, bytes), pkg)
    }
}

fun downloads(c: Context): List<Line> = File(root, "Download").walkTopDown().filter { it.isFile }
    .sortedByDescending { it.lastModified() }.take(200).map { f ->
        val ext = f.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        val note = when {
            ext == "apk" -> {
                val pkg = c.packageManager.getPackageArchiveInfo(f.path, 0)?.packageName
                val installed = pkg != null && runCatching { c.packageManager.getPackageInfo(pkg, 0) }.isSuccess
                if (installed) "APK متثبت خلاص، تقدر تمسحه" else "APK مش متثبت، خلي بالك من مصدره"
            }
            mime == null || c.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW).setType(mime), 0).isEmpty() -> "مفيش تطبيق معروف يفتحه"
            else -> Formatter.formatFileSize(c, f.length())
        }
        Line(f.name, note, file = f)
    }.toList()

@Composable
fun Security(resumes: Int) {
    val c = LocalContext.current
    var mode by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    var speed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = TrafficStats.getTotalRxBytes()
        while (true) {
            delay(1000)
            val now = TrafficStats.getTotalRxBytes()
            speed = now - last
            last = now
        }
    }
    val allowed = remember(resumes) {
        c.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }
    val list by produceState<List<Line>?>(null, mode, resumes, version) {
        value = null
        value = withContext(Dispatchers.IO) { when (mode) { 0 -> audit(c); 1 -> usage(c); else -> downloads(c) } }
    }
    Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp)) {
        TabRow(mode) {
            listOf("فحص الأمان", "استهلاك النت", "التنزيلات").forEachIndexed { i, t ->
                Tab(mode == i, { mode = i }, text = { Text(t) })
            }
        }
        Text("سرعة التحميل الحالية: ${Formatter.formatFileSize(c, speed)}/ث", color = Teal)
        if (mode == 0) Text("التطبيقات دي ليها صلاحيات تستاهل المراجعة، وده مش معناه إنها تجسس", style = MaterialTheme.typography.bodySmall)
        if (mode == 1 && !allowed) Button({ c.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("فعّل إذن بيانات الاستخدام") }
        if (mode == 1) Text("آخر 30 يوم، واي فاي وبيانات", style = MaterialTheme.typography.bodySmall)
        val lines = list
        if (lines == null) CircularProgressIndicator() else LazyColumn {
            items(lines) { line ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                    if (line.file != null) open(c, line.file)
                    else if (line.pkg != null) c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${line.pkg}")))
                }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(line.title)
                        Text(line.detail, color = Gold, style = MaterialTheme.typography.bodySmall)
                        line.file?.let { f -> TextButton({ toTrash(c, listOf(f)); version++ }) { Text("للسلة") } }
                    }
                }
            }
        }
    }
}

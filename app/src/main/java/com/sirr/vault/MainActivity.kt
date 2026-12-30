package com.sirr.vault

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        cleanupOldExports(this)
        val store = VaultStore(this)
        setContent { SirrApp(store) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SirrApp(store: VaultStore) {
    val passwordState = remember { mutableStateOf("") }
    var password by passwordState
    val sessionPasswordState = remember { mutableStateOf<CharArray?>(null) }
    var sessionPassword by sessionPasswordState
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var pickerOpen by remember { mutableStateOf(false) }
    val pickerOpenState = rememberUpdatedState(pickerOpen)
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as ComponentActivity
    val launcherComponent = remember(context) {
        ComponentName(context.packageName, "${context.packageName}.LauncherAlias")
    }

    fun lockSession() {
        sessionPasswordState.value?.fill('\\u0000')
        sessionPasswordState.value = null
        passwordState.value = ""
    }

    // Read the latest picker state and clear the actual state holders on backgrounding.
    // The system document picker is the only external activity allowed to keep this session open.
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !pickerOpenState.value) {
                lockSession()
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        pickerOpen = false
        val activePassword = sessionPasswordState.value
        if (uri != null && activePassword != null) {
            try {
                val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else "private_file"
                } ?: "private_file"
                context.contentResolver.openInputStream(uri)?.use { input ->
                    store.importFile(name, input, activePassword.copyOf())
                } ?: error("تعذر قراءة الملف")
                message = "تم استيراد الملف وتشفيره"
                refresh++
            } catch (e: Exception) {
                message = "تعذر الاستيراد: ${e.message}"
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF4D9DFF),
        background = androidx.compose.ui.graphics.Color(0xFF071426),
        surface = androidx.compose.ui.graphics.Color(0xFF10243D)
    )) {
        Scaffold(topBar = {
            CenterAlignedTopAppBar(title = { Text("الأدوات") })
        }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (sessionPassword == null) {
                    Icon(Icons.Default.Lock, null, Modifier.size(52.dp).align(Alignment.CenterHorizontally))
                    Text(
                        if (store.hasPassword()) "أدخل كلمة المرور لفتح الخزنة" else "أنشئ كلمة مرور الخزنة",
                        style = MaterialTheme.typography.titleLarge
                    )
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("كلمة المرور") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            val chars = password.toCharArray()
                            try {
                                if (store.hasPassword()) {
                                    if (store.verifyPassword(chars.copyOf())) {
                                        sessionPassword = chars
                                        message = "تم فتح الخزنة"
                                    } else {
                                        chars.fill('\\u0000')
                                        message = "كلمة المرور غير صحيحة"
                                    }
                                } else {
                                    store.setPassword(chars.copyOf())
                                    sessionPassword = chars
                                    message = "تم إنشاء الخزنة"
                                }
                            } catch (e: Exception) {
                                chars.fill('\\u0000')
                                message = e.message ?: "تعذر إنشاء كلمة المرور"
                            } finally {
                                password = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (store.hasPassword()) "فتح الخزنة" else "إنشاء الخزنة") }
                    Text("تشفير محلي • لا يتطلب اتصالاً بالإنترنت", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("ملفاتك محفوظة داخل مساحة خاصة مشفرة.")
                    Text(
                        "قبل إخفاء الأيقونة: أضف أداة «مساحة شفافة» من قائمة الأدوات في الشاشة الرئيسية. حجمها الافتراضي 1×1 ويمكن تكبيرها إذا سمح المشغّل.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            pickerOpen = true
                            try {
                                picker.launch(arrayOf("*/*"))
                            } catch (e: Exception) {
                                pickerOpen = false
                                message = "تعذر فتح منتقي الملفات: ${e.message}"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text("إضافة صورة أو ملف أو APK")
                    }
                    val files = remember(refresh) { store.listFiles() }
                    if (files.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("الخزنة فارغة حالياً")
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f)) {
                            items(files, key = { it.name }) { file ->
                                VaultFileRow(
                                    file = file,
                                    name = store.displayName(file),
                                    onDelete = {
                                        if (store.remove(file)) {
                                            message = "تم حذف الملف"
                                            refresh++
                                        } else {
                                            message = "تعذر حذف الملف"
                                        }
                                    },
                                    onExport = {
                                        try {
                                            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                                            cleanupOldExports(context)
                                            val out = File(
                                                exportDir,
                                                "${UUID.randomUUID()}_${store.displayName(file)}"
                                            )
                                            store.exportToFile(file, out, sessionPasswordState.value!!.copyOf())
                                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                                context, context.packageName + ".provider", out
                                            )
                                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(uri, "*/*")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "فتح الملف"))
                                        } catch (e: Exception) {
                                            message = "تعذر فتح الملف: ${e.message}"
                                        }
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val widgetIds = AppWidgetManager.getInstance(context)
                                .getAppWidgetIds(SecretWidgetProvider.component(context))
                            if (widgetIds.isEmpty()) {
                                message = "أضف أداة «مساحة شفافة» إلى الشاشة الرئيسية أولاً"
                            } else {
                                lockSession()
                                File(context.cacheDir, "exports").listFiles()?.forEach { it.delete() }
                                context.packageManager.setComponentEnabledSetting(
                                    launcherComponent,
                                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                    PackageManager.DONT_KILL_APP
                                )
                                activity.finishAndRemoveTask()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.VisibilityOff, null)
                        Spacer(Modifier.width(8.dp))
                        Text("إخفاء الخزنة وتسجيل الخروج")
                    }
                    TextButton(
                        onClick = {
                            context.packageManager.setComponentEnabledSetting(
                                launcherComponent,
                                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                                PackageManager.DONT_KILL_APP
                            )
                            message = "تمت استعادة أيقونة «الأدوات»"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("استعادة أيقونة التطبيق") }
                    OutlinedButton(
                        onClick = { lockSession() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("قفل الخزنة") }
                }
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun VaultFileRow(file: File, name: String, onDelete: () -> Unit, onExport: () -> Unit) {
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = { Text("مشفّر داخل الخزنة") },
        leadingContent = { Icon(Icons.Default.InsertDriveFile, null) },
        trailingContent = {
            Row {
                IconButton(onClick = onExport) { Icon(Icons.Default.Visibility, "فتح") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "حذف") }
            }
        }
    )
    HorizontalDivider()
}

/**
 * Plaintext exports are temporary files needed by external viewer apps.
 * Keep recent files available, and remove stale files after 24 hours.
 */
private fun cleanupOldExports(context: Context) {
    val exportDir = File(context.cacheDir, "exports")
    if (!exportDir.isDirectory) return

    val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
    exportDir.listFiles()?.forEach { cached ->
        val abandonedDecryptStaging = cached.isFile &&
            cached.name.startsWith(".") &&
            cached.name.contains(".decrypt-") &&
            cached.name.endsWith(".tmp")
        if (abandonedDecryptStaging || (cached.isFile && cached.lastModified() < cutoff)) {
            cached.delete()
        }
    }
}

package com.sirr.vault

import android.content.Intent
import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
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
import java.io.File
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cleanupOldExports(this)
        val store = VaultStore(this)
        setContent { SirrApp(store) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SirrApp(store: VaultStore) {
    var password by remember { mutableStateOf("") }
    var sessionPassword by remember { mutableStateOf<CharArray?>(null) }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcherComponent = remember(context) {
        ComponentName(context.packageName, "${context.packageName}.LauncherAlias")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && sessionPassword != null) {
            try {
                val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else "private_file"
                } ?: "private_file"
                context.contentResolver.openInputStream(uri)?.use { input ->
                    store.importFile(name, input, sessionPassword!!.copyOf())
                } ?: error("تعذر قراءة الملف")
                message = "تم استيراد الملف وتشفيره"
                refresh++
            } catch (e: Exception) { message = "تعذر الاستيراد: ${e.message}" }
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
                                        chars.fill('\u0000')
                                        message = "كلمة المرور غير صحيحة"
                                    }
                                } else {
                                    store.setPassword(chars.copyOf())
                                    sessionPassword = chars
                                    message = "تم إنشاء الخزنة"
                                }
                            } catch (e: Exception) {
                                chars.fill('\u0000')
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
                        onClick = { picker.launch(arrayOf("*/*")) },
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
                                            store.exportToFile(file, out, sessionPassword!!.copyOf())
                                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                                context, context.packageName + ".provider", out
                                            )
                                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(uri, "*/*")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "فتح الملف"))
                                        } catch (e: Exception) { message = "تعذر فتح الملف: ${e.message}" }
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            // Clear the in-memory session before concealing the launcher entry.
                            sessionPassword?.fill('\u0000')
                            sessionPassword = null
                            password = ""
                            // Disable only the launcher alias. Keep the application,
                            // widget receiver and transparent gate enabled for widget access.
                            val packageManager = context.packageManager
                            packageManager.setComponentEnabledSetting(
                                launcherComponent,
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                                PackageManager.DONT_KILL_APP
                            )
                            val launcherState =
                                packageManager.getComponentEnabledSetting(launcherComponent)
                            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                                addCategory(Intent.CATEGORY_LAUNCHER)
                                setPackage(context.packageName)
                            }
                            val remainingLauncherEntries =
                                packageManager.queryIntentActivities(launcherIntent, 0)
                            val hidden = launcherState ==
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
                                remainingLauncherEntries.none {
                                    it.activityInfo.name == launcherComponent.className
                                }
                            message = if (hidden) {
                                "تم قفل الخزنة وتعطيل مدخل الأيقونة من قائمة التشغيل."
                            } else {
                                "تعذر تأكيد إزالة مدخل الأيقونة؛ بقي مدخل تشغيل مسجل."
                            }
                            (context as? ComponentActivity)?.finishAndRemoveTask()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.VisibilityOff, null)
                        Spacer(Modifier.width(8.dp))
                        Text("إخفاء الخزنة وتسجيل الخروج")
                    }
                    OutlinedButton(
                        onClick = { sessionPassword?.fill('\u0000'); sessionPassword = null },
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
 * Keep recent files available, and remove stale exports after 24 hours.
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

        // Staging files are never shared with other apps. If the process was
        // interrupted during decryption, remove the leftover plaintext on startup.
        if (abandonedDecryptStaging || (cached.isFile && cached.lastModified() < cutoff)) {
            cached.delete()
        }
    }
}

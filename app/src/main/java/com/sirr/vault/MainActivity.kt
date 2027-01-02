package com.sirr.vault

import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.appwidget.AppWidgetManager
import android.widget.VideoView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.layout.ContentScale
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.media.ThumbnailUtils
import android.provider.MediaStore
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Screenshots are allowed for user feedback and troubleshooting.
        cleanupOldExports(this)
        val store = VaultStore(this)
        setContent { SirrApp(store) }
    }
}

private val CATEGORIES = listOf(
    "الكل" to emptySet<String>(),
    "الصور" to setOf("jpg", "jpeg", "png", "gif", "webp", "heic"),
    "الفيديو" to setOf("mp4", "mkv", "mov", "3gp", "webm"),
    "الصوت" to setOf("mp3", "m4a", "wav", "ogg", "opus", "aac"),
    "المستندات" to setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv"),
    "المضغوطة" to setOf("zip", "rar", "7z", "tar", "gz"),
    "APK" to setOf("apk")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SirrApp(store: VaultStore) {
    var password by remember { mutableStateOf("") }
    var sessionPassword by remember { mutableStateOf<CharArray?>(null) }
    var message by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val fileManager: VaultFileRepository = remember(store) { LocalVaultFileManager(store) }
    val launcherComponent = remember(context) {
        ComponentName(context.packageName, "com.sirr.vault.LauncherAlias")
    }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableIntStateOf(0) }
    var gridView by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var previewFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    val guard = remember { context.getSharedPreferences("guard", Context.MODE_PRIVATE) }
    var favoriteIds by remember {
        mutableStateOf(guard.getStringSet("favorite_file_ids", emptySet())?.toSet() ?: emptySet())
    }
    var showFavoritesOnly by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var externalRootUri by remember { mutableStateOf<Uri?>(null) }
    var externalBrowserOpen by remember { mutableStateOf(false) }
    var pendingExportFile by remember { mutableStateOf<File?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmSelectedDelete by remember { mutableStateOf(false) }
    var currentFolder by remember { mutableStateOf<File?>(null) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var folderToRename by remember { mutableStateOf<File?>(null) }
    var folderRenameName by remember { mutableStateOf("") }
    var showTrashDialog by remember { mutableStateOf(false) }
    var trashFileToDelete by remember { mutableStateOf<File?>(null) }

    fun lock() {
        sessionPassword?.fill('\u0000')
        sessionPassword = null
        password = ""
    }

    // Lock whenever the vault leaves the screen, except while the system file picker is open.
    DisposableEffect(context) {
        val lifecycle = (context as ComponentActivity).lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !pickerOpen) lock()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        pickerOpen = false
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            externalRootUri = uri
            externalBrowserOpen = true
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        pickerOpen = false
        val key = sessionPassword?.copyOf()
        if (uris.isNotEmpty() && key != null) {
            busy = true
            scope.launch {
                val done = withContext(Dispatchers.IO) {
                    uris.count { uri ->
                        runCatching {
                            val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                            } ?: "private_file"
                            context.contentResolver.openInputStream(uri)!!.use {
                                fileManager.importFile(name, it, key.copyOf(), currentFolder ?: store.rootFolder())
                            }
                        }.isSuccess
                    }
                }
                key.fill('\u0000')
                message = "تم استيراد $done من ${uris.size}"
                busy = false
                refresh++
            }
        }
    }

    // Export a single stored file through Android's system save-location picker.
    // The source remains untouched; bytes are streamed instead of loaded into memory.
    val singleFileExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val source = pendingExportFile
        pendingExportFile = null
        if (uri != null && source != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        check(source.isFile && source.name.endsWith(".vault")) { "الملف لم يعد موجوداً داخل الخزنة" }
                        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                            source.inputStream().buffered().use { input -> input.copyTo(output) }
                        } ?: error("تعذر فتح مكان الحفظ الذي اخترته")
                    }
                }
                message = result.fold(
                    { "تم نسخ «${fileManager.displayName(source)}» إلى المكان الذي اخترته. بقي الأصل داخل الخزنة." },
                    { "تعذر نسخ الملف: ${it.message ?: "خطأ غير معروف"}" }
                )
                busy = false
            }
        } else if (source != null) {
            message = "أُلغيت عملية النسخ؛ لم يتغير الملف الأصلي."
        }
    }

    val backupSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val temp = File(context.cacheDir, "sirr-backup-" + UUID.randomUUID().toString() + ".zip")
                        try {
                            fileManager.createBackup(temp)
                            context.contentResolver.openOutputStream(uri)?.use { output ->
                                temp.inputStream().use { it.copyTo(output) }
                            } ?: error("تعذر فتح وجهة النسخ الاحتياطي")
                            fileManager.listAllFiles().size
                        } finally {
                            // Always remove the temporary archive, including on export failure.
                            temp.delete()
                        }
                    }
                }
                message = result.fold({ "تم إنشاء نسخة احتياطية تضم " + it + " ملف" }, { "فشل إنشاء النسخة: " + it.message })
                busy = false
            }
        }
    }
    val selectedBackupSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            val chosen = fileManager.listAllFiles().filter { it.name in selectedFiles }
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val temp = File(context.cacheDir, "sirr-selected-" + UUID.randomUUID().toString() + ".zip")
                        try {
                            fileManager.createBackup(temp, chosen)
                            context.contentResolver.openOutputStream(uri)?.use { output ->
                                temp.inputStream().use { input -> input.copyTo(output) }
                            } ?: error("تعذر فتح وجهة التصدير")
                            chosen.size
                        } finally {
                            // Always remove the temporary archive, including on export failure.
                            temp.delete()
                        }
                    }
                }
                message = result.fold(
                    { count ->
                        selectedFiles = emptySet()
                        selectionMode = false
                        "تم تصدير $count ملفاً إلى ملف ZIP الذي اخترته؛ بقيت الملفات الأصلية داخل الخزنة."
                    },
                    { "تعذر التصدير: ${it.message ?: "خطأ غير معروف"}" }
                )
                busy = false
            }
        }
    }

    val backupRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { fileManager.restoreBackup(it) }
                            ?: error("تعذر قراءة ملف النسخة الاحتياطية")
                    }
                }
                message = result.fold({ "تمت استعادة " + it + " ملف" }, { "فشلت الاستعادة: " + it.message })
                busy = false
                refresh++
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF36A9FF),
        onPrimary = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
        secondary = androidx.compose.ui.graphics.Color(0xFF27D5F2),
        tertiary = androidx.compose.ui.graphics.Color(0xFF21C987),
        background = androidx.compose.ui.graphics.Color(0xFF050F22),
        surface = androidx.compose.ui.graphics.Color(0xFF10264A),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFF173765),
        onSurface = androidx.compose.ui.graphics.Color(0xFFF3F7FF),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFB9C9E5)
    )) {
        Scaffold(topBar = {
            CenterAlignedTopAppBar(title = { Text("الأدوات") })
        }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (sessionPassword == null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            Icons.Default.Security,
                            contentDescription = null,
                            modifier = Modifier.size(72.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text("Sirr", style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary)
                        Text("خزنتك الآمنة في مكان واحد",
                            style = MaterialTheme.typography.titleMedium)
                    }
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
                        onClick = unlock@{
                            val wait = (guard.getLong("until", 0) - System.currentTimeMillis()) / 1000
                            if (wait > 0) { message = "انتظر $wait ثانية"; return@unlock }
                            if (!store.hasPassword() && password.length < 8) {
                                message = "الرمز أو كلمة السر 8 خانات على الأقل"
                                return@unlock
                            }
                            val chars = password.toCharArray()
                            try {
                                if (store.hasPassword()) {
                                    if (store.verifyPassword(chars.copyOf())) {
                                        guard.edit().clear().apply()
                                        sessionPassword = chars
                                        message = "تم فتح الخزنة"
                                    } else {
                                        chars.fill('\u0000')
                                        val fails = guard.getInt("fails", 0) + 1
                                        val until = if (fails >= 5) System.currentTimeMillis() + 30_000L * (fails - 4) else 0L
                                        guard.edit().putInt("fails", fails).putLong("until", until).apply()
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
                    Text("حفظ محلي دون تشفير • كلمة المرور لقفل الدخول فقط", style = MaterialTheme.typography.bodySmall)
                } else {
                    val activeFolder = currentFolder ?: store.rootFolder()
                    val all = remember(refresh, currentFolder) { fileManager.list(folder = activeFolder).map { it.file } }
                    val vaultAll = remember(refresh) { fileManager.listAllFiles() }
                    val folders = remember(refresh, currentFolder) { fileManager.listFolders(activeFolder) }
                    val usedBytes = vaultAll.sumOf { it.length() }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = androidx.compose.ui.graphics.Color(0xFF102B58)
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(
                                Icons.Default.Security,
                                contentDescription = null,
                                modifier = Modifier.size(58.dp),
                                tint = androidx.compose.ui.graphics.Color(0xFF48C9FF)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "خزنتك الآمنة",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = androidx.compose.ui.graphics.Color.White
                                )
                                Text(
                                    "ملفاتك ومجلداتك في مساحة محلية خاصة",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = androidx.compose.ui.graphics.Color.White
                                )
                                Text(
                                    "Sirr  •  مساحة خاصة على جهازك",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = androidx.compose.ui.graphics.Color(0xFF142F5D)
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Folder, null, tint = androidx.compose.ui.graphics.Color(0xFFFFC247))
                                Text("العناصر المحفوظة", style = MaterialTheme.typography.labelMedium)
                                Text("${vaultAll.size} ملف", style = MaterialTheme.typography.titleLarge)
                            }
                            Box(
                                Modifier.width(1.dp).height(48.dp).background(
                                    androidx.compose.ui.graphics.Color(0xFF4A8BCB)
                                )
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.Storage, null, tint = androidx.compose.ui.graphics.Color(0xFF35C9F5))
                                Text("المساحة المستخدمة", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    android.text.format.Formatter.formatShortFileSize(context, usedBytes),
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                        }
                    }
                    Button(
                        onClick = {
                            pickerOpen = true
                            picker.launch(arrayOf("*/*"))
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (busy) "جارٍ الحفظ…" else "إضافة ملفات")
                    }
                    OutlinedButton(onClick = { pickerOpen = true; folderPicker.launch(externalRootUri) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.FolderOpen, null)
                        Spacer(Modifier.width(8.dp))
                        Text("تصفح ملفات الهاتف وبطاقة الذاكرة")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("المجلد الحالي", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(currentFolder?.name ?: "الرئيسية", style = MaterialTheme.typography.titleMedium)
                        }
                        if (currentFolder != null) {
                            TextButton(onClick = {
                                val parent = currentFolder?.parentFile
                                currentFolder = if (parent == store.rootFolder()) null else parent
                                selectedFiles = emptySet()
                                selectionMode = false
                            }) {
                                Icon(Icons.Default.ArrowUpward, null)
                                Spacer(Modifier.width(4.dp))
                                Text("للأعلى")
                            }
                        }
                        TextButton(onClick = { newFolderName = ""; showCreateFolder = true }, enabled = !busy) {
                            Icon(Icons.Default.CreateNewFolder, null)
                            Spacer(Modifier.width(4.dp))
                            Text("مجلد")
                        }
                    }
                    val folderPath = generateSequence(activeFolder) { it.parentFile }
                        .takeWhile { it.canonicalFile != store.rootFolder().canonicalFile }
                        .toList()
                        .asReversed()
                    if (folderPath.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                currentFolder = null
                                selectedFiles = emptySet()
                                selectionMode = false
                            }) { Text("الرئيسية") }
                            folderPath.forEach { folder ->
                                Icon(
                                    Icons.Default.ChevronLeft,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = {
                                    currentFolder = folder
                                    selectedFiles = emptySet()
                                    selectionMode = false
                                }) { Text(folder.name, maxLines = 1) }
                            }
                        }
                    }
                    if (folders.isNotEmpty()) {
                        Text(
                            if (selectionMode && selectedFiles.isNotEmpty())
                                "اختر مجلداً لنقل الملفات المحددة إليه"
                            else "المجلدات",
                            style = MaterialTheme.typography.titleSmall
                        )
                        folders.forEach { folder ->
                            var folderMenuExpanded by remember(folder) { mutableStateOf(false) }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    if (selectionMode && selectedFiles.isNotEmpty()) {
                                        val targets = fileManager.listAllFiles().filter { it.name in selectedFiles }
                                        val moved = targets.count { file ->
                                            runCatching { fileManager.moveFile(file, folder) }.isSuccess
                                        }
                                        selectedFiles = emptySet()
                                        selectionMode = false
                                        refresh++
                                        message = "تم نقل $moved من ${targets.size} ملفاً إلى «${folder.name}»."
                                    } else {
                                        currentFolder = folder
                                        query = ""
                                        tab = 0
                                        selectedFiles = emptySet()
                                        selectionMode = false
                                    }
                                },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Folder, null, tint = androidx.compose.ui.graphics.Color(0xFFFFC247))
                                    Spacer(Modifier.width(10.dp))
                                    Text(folder.name, modifier = Modifier.weight(1f), maxLines = 1)
                                    Box {
                                        IconButton(onClick = { folderMenuExpanded = true }, enabled = !busy) {
                                            Icon(Icons.Default.MoreVert, "خيارات المجلد")
                                        }
                                        DropdownMenu(
                                            expanded = folderMenuExpanded,
                                            onDismissRequest = { folderMenuExpanded = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("إعادة تسمية") },
                                                leadingIcon = { Icon(Icons.Default.Edit, null) },
                                                onClick = {
                                                    folderMenuExpanded = false
                                                    folderToRename = folder
                                                    folderRenameName = folder.name
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("حذف المجلد الفارغ") },
                                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null) },
                                                onClick = {
                                                    folderMenuExpanded = false
                                                    if (fileManager.deleteEmptyFolder(folder)) {
                                                        refresh++
                                                        message = "تم حذف المجلد الفارغ."
                                                    } else {
                                                        message = "لم يُحذف المجلد: يجب أن يكون فارغاً. لم تُحذف أي ملفات."
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    Icon(Icons.Default.ChevronLeft, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { showTrashDialog = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DeleteSweep, null)
                        Spacer(Modifier.width(7.dp))
                        Text("سلة المحذوفات (${fileManager.listTrash().size})")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { backupSave.launch("Sirr-backup.zip") }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Backup, null); Spacer(Modifier.width(5.dp)); Text("نسخ احتياطي")
                        }
                        OutlinedButton(onClick = { backupRestore.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Restore, null); Spacer(Modifier.width(5.dp)); Text("استعادة")
                        }
                    }
                    val categoryCounts = CATEGORIES.map { (_, categoryExtensions) ->
                        if (categoryExtensions.isEmpty()) all.size
                        else all.count { file ->
                            fileManager.displayName(file).substringAfterLast('.', "").lowercase() in categoryExtensions
                        }
                    }
                    ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                        CATEGORIES.forEachIndexed { i, c ->
                            Tab(
                                selected = tab == i,
                                onClick = { tab = i },
                                text = { Text("${c.first} (${categoryCounts[i]})") }
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selectionMode = !selectionMode; selectedFiles = emptySet() }, enabled = !busy) {
                            Icon(if (selectionMode) Icons.Default.Close else Icons.Default.Checklist, null)
                            Spacer(Modifier.width(5.dp))
                            Text(if (selectionMode) "إلغاء التحديد" else "تحديد ملفات متعددة")
                        }
                        if (selectionMode) Text("تم تحديد ${selectedFiles.size}", style = MaterialTheme.typography.labelLarge)
                    }
                    if (selectionMode && selectedFiles.isNotEmpty()) {
                        OutlinedButton(onClick = { selectedBackupSave.launch("Sirr-selected-files.zip") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Archive, null); Spacer(Modifier.width(6.dp)); Text("تصدير ${selectedFiles.size} ملفات إلى ZIP")
                        }
                    }
                    if (selectionMode && selectedFiles.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { confirmSelectedDelete = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, null)
                            Spacer(Modifier.width(6.dp))
                            Text("حذف ${selectedFiles.size} ملفات محددة")
                        }
                    }
                    OutlinedTextField(query, { query = it }, label = { Text("بحث") },                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { sort = (sort + 1) % 3 }) {
                            Icon(Icons.Default.Sort, null)
                            Spacer(Modifier.width(5.dp))
                            Text("الفرز: " + listOf("الأحدث", "الاسم", "الحجم")[sort])
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showFavoritesOnly = !showFavoritesOnly }) {
                                Icon(
                                    if (showFavoritesOnly) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = if (showFavoritesOnly) "عرض كل الملفات" else "عرض المفضلة",
                                    tint = if (showFavoritesOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { gridView = true }, enabled = !gridView) {
                                Icon(Icons.Default.GridView, "عرض شبكي")
                            }
                            IconButton(onClick = { gridView = false }, enabled = gridView) {
                                Icon(Icons.Default.ViewList, "عرض قائمة")
                            }
                        }
                    }
                    val extensions = CATEGORIES[tab].second
                    val searchableFiles = if (query.isNotBlank() || showFavoritesOnly) vaultAll else all
                    val files = searchableFiles.filter {
                        val n = fileManager.displayName(it)
                        val favoriteMatch = !showFavoritesOnly || it.name.substringBefore("_") in favoriteIds
                        favoriteMatch && n.contains(query, true) &&
                            (extensions.isEmpty() || n.substringAfterLast('.', "").lowercase() in extensions)
                    }.let { list ->
                        when (sort) {
                            1 -> list.sortedBy { fileManager.displayName(it).lowercase() }
                            2 -> list.sortedByDescending { it.length() }
                            else -> list
                        }
                    }
                    if (files.isEmpty()) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 180.dp), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    if (query.isNotBlank()) Icons.Default.SearchOff else Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    when {
                                        query.isNotBlank() -> "لا توجد نتائج تطابق «" + query + "»"
                                        showFavoritesOnly -> "لم تضف ملفات إلى المفضلة بعد"
                                        tab != 0 -> "لا توجد ملفات في قسم " + CATEGORIES[tab].first
                                        else -> "الخزنة فارغة"
                                    },
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    if (query.isNotBlank()) "جرّب كلمة بحث أخرى أو امسح البحث"
                                    else "أضف ملفاتك لتظهر هنا بعد حفظها بأمان",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (query.isNotBlank()) {
                                    TextButton(onClick = { query = "" }) {
                                        Text("مسح البحث")
                                    }
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (gridView) 2 else 1),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(files, key = { it.name }) { file ->
                                VaultFileTile(
                                    file = file,
                                    name = fileManager.displayName(file),
                                    onOpen = { if (selectionMode) selectedFiles = if (file.name in selectedFiles) selectedFiles - file.name else selectedFiles + file.name else previewFile = file },
                                    selected = file.name in selectedFiles,
                                    selectionMode = selectionMode,
                                    isFavorite = file.name.substringBefore("_") in favoriteIds,
                                    onToggleFavorite = {
                                        val id = file.name.substringBefore("_")
                                        favoriteIds = if (id in favoriteIds) favoriteIds - id else favoriteIds + id
                                        guard.edit().putStringSet("favorite_file_ids", favoriteIds).apply()
                                    },
                                    onToggleSelection = { selectedFiles = if (file.name in selectedFiles) selectedFiles - file.name else selectedFiles + file.name },
                                    gridView = gridView,
                                    onExport = {
                                        pendingExportFile = file
                                        singleFileExport.launch(fileManager.displayName(file))
                                    },
                                    onCopy = {
                                        runCatching { fileManager.copyFile(file) }
                                            .onSuccess {
                                                message = "تم إنشاء نسخة داخل الخزنة باسم «${fileManager.displayName(it)}»"
                                                refresh++
                                            }
                                            .onFailure { message = "تعذر نسخ الملف: ${it.message ?: "خطأ غير معروف"}" }
                                    },
                                    onRename = { newName ->
                                        runCatching { fileManager.renameFile(file, newName) }
                                            .onSuccess {
                                                message = "تمت إعادة تسمية الملف إلى «${fileManager.displayName(it)}»"
                                                refresh++
                                            }
                                            .onFailure { message = "تعذرت إعادة التسمية: ${it.message ?: "خطأ غير معروف"}" }
                                    },
                                    onDelete = {
                                        if (fileManager.moveFileToTrash(file)) {
                                            message = "تم حذف الملف"
                                            refresh++
                                        } else message = "تعذر حذف الملف"
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            // Without a widget there would be no way back into the vault.
                            val widgets = AppWidgetManager.getInstance(context)
                                .getAppWidgetIds(SecretWidgetProvider.component(context))
                            if (widgets.isEmpty()) {
                                message = "أضف أداة «مساحة شفافة» إلى الشاشة الرئيسية أولاً"
                            } else {
                                lock()
                                File(context.cacheDir, "exports").listFiles()?.forEach { it.delete() }
                                // DONT_KILL_APP: let finishAndRemoveTask() run; the system
                                // still notifies the launcher of the change.
                                context.packageManager.setComponentEnabledSetting(
                                    launcherComponent,
                                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                    PackageManager.DONT_KILL_APP
                                )
                                (context as ComponentActivity).finishAndRemoveTask()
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
                        onClick = { lock() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("قفل الخزنة") }
                }
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (folderToRename != null) {
        AlertDialog(
            onDismissRequest = { folderToRename = null },
            title = { Text("إعادة تسمية المجلد") },
            text = {
                OutlinedTextField(
                    value = folderRenameName,
                    onValueChange = { folderRenameName = it },
                    label = { Text("الاسم الجديد") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedFolder = folderToRename
                        if (selectedFolder != null) {
                            runCatching { fileManager.renameFolder(selectedFolder, folderRenameName) }
                                .onSuccess {
                                    folderToRename = null
                                    refresh++
                                    message = "تمت إعادة تسمية المجلد."
                                }
                                .onFailure {
                                    message = "تعذرت إعادة تسمية المجلد: ${it.message ?: "خطأ غير معروف"}"
                                }
                        }
                    },
                    enabled = folderRenameName.isNotBlank()
                ) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { folderToRename = null }) { Text("إلغاء") }
            }
        )
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("إنشاء مجلد جديد") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("اسم المجلد") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        runCatching {
                            fileManager.createFolder(currentFolder ?: store.rootFolder(), newFolderName)
                        }.onSuccess {
                            showCreateFolder = false
                            newFolderName = ""
                            refresh++
                            message = "تم إنشاء المجلد."
                        }.onFailure {
                            message = "تعذر إنشاء المجلد: ${it.message ?: "خطأ غير معروف"}"
                        }
                    },
                    enabled = newFolderName.isNotBlank()
                ) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text("إلغاء") }
            }
        )
    }

    if (confirmSelectedDelete) {
        AlertDialog(
            onDismissRequest = { confirmSelectedDelete = false },
            title = { Text("تأكيد حذف الملفات") },
            text = { Text("سيتم نقل ${selectedFiles.size} ملفاً إلى سلة المحذوفات. يمكنك استعادتها أو حذفها نهائياً لاحقاً.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = fileManager.listAllFiles().filter { it.name in selectedFiles }
                        val deleted = targets.count { fileManager.moveFileToTrash(it) }
                        selectedFiles = emptySet()
                        selectionMode = false
                        confirmSelectedDelete = false
                        refresh++
                        message = "تم حذف $deleted من ${targets.size} ملفاً محدداً."
                    }
                ) { Text("نقل إلى السلة") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSelectedDelete = false }) { Text("إلغاء") }
            }
        )
    }

    if (showTrashDialog) {
        val trashFiles = fileManager.listTrash()
        AlertDialog(
            onDismissRequest = { showTrashDialog = false },
            title = { Text("سلة المحذوفات (${trashFiles.size})") },
            text = {
                if (trashFiles.isEmpty()) {
                    Text("سلة المحذوفات فارغة.")
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(trashFiles, key = { it.name }) { file ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(fileManager.displayName(file), maxLines = 2)
                                    Text(
                                        android.text.format.Formatter.formatShortFileSize(context, file.length()),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        if (fileManager.restoreFromTrash(file)) {
                                            message = "تمت استعادة الملف إلى مجلده الأصلي."
                                            refresh++
                                        } else {
                                            message = "تعذرت الاستعادة؛ تحقق من المسار أو وجود ملف بالاسم نفسه."
                                        }
                                    }
                                ) { Text("استعادة") }
                                IconButton(onClick = { trashFileToDelete = file }) {
                                    Icon(Icons.Default.DeleteForever, "حذف نهائي")
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTrashDialog = false }) { Text("إغلاق") }
            }
        )
    }

    if (trashFileToDelete != null) {
        val file = trashFileToDelete
        AlertDialog(
            onDismissRequest = { trashFileToDelete = null },
            title = { Text("حذف نهائي") },
            text = { Text("سيُحذف الملف «${file?.let(store::displayName).orEmpty()}» نهائياً ولا يمكن استعادته. هل تريد المتابعة؟") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selected = trashFileToDelete
                        if (selected != null && fileManager.deletePermanently(selected)) {
                            message = "تم حذف الملف نهائياً."
                            refresh++
                        } else {
                            message = "تعذر حذف الملف نهائياً."
                        }
                        trashFileToDelete = null
                    }
                ) { Text("حذف نهائي") }
            },
            dismissButton = {
                TextButton(onClick = { trashFileToDelete = null }) { Text("إلغاء") }
            }
        )
    }

    if (externalBrowserOpen && externalRootUri != null && sessionPassword != null) {
        ExternalFileBrowserDialog(
            rootUri = externalRootUri!!,
            onDismiss = { externalBrowserOpen = false },
            onImport = { document ->
                val key = sessionPassword?.copyOf()
                if (key != null) {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val displayName = document.name ?: "private_file"
                                context.contentResolver.openInputStream(document.uri)?.use { input ->
                                    fileManager.importFile(displayName, input, key, currentFolder ?: store.rootFolder())
                                }
                                    ?: error("تعذر قراءة الملف المحدد")
                                displayName
                            }
                        }
                        key.fill('\u0000')
                        message = result.fold({ "تم استيراد الملف «" + it + "» إلى الخزنة دون تغيير محتواه." }, { "تعذر الاستيراد: " + (it.message ?: "خطأ غير معروف") })
                        busy = false
                        refresh++
                    }
                }
            }
        )
    }

    previewFile?.let { selected ->
        FullscreenPreviewDialog(
            file = selected,
            imageFiles = fileManager.listAllFiles().filter { file ->
                fileManager.displayName(file).substringAfterLast(".", "").lowercase() in
                    setOf("jpg", "jpeg", "png", "webp", "bmp", "heic")
            },
            name = fileManager.displayName(selected),
            onNavigate = { previewFile = it },
            onDismiss = { previewFile = null }
        )
    }

}

@Composable
private fun VaultFileTile(
    file: File,
    name: String,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onCopy: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    isFavorite: Boolean = false,
    onToggleFavorite: () -> Unit = {},
    onToggleSelection: () -> Unit = {},
    gridView: Boolean = true
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var showDetails by remember(file.absolutePath) { mutableStateOf(false) }
    var showRename by remember(file.absolutePath) { mutableStateOf(false) }
    var editedName by remember(file.absolutePath, name) { mutableStateOf(name) }
    val extension = name.substringAfterLast('.', "").lowercase()
    val isImage = extension in setOf("jpg", "jpeg", "png", "gif", "webp", "heic")
    val isVideo = extension in setOf("mp4", "mkv", "mov", "3gp", "webm")
    val bitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        key1 = file.absolutePath,
        key2 = file.lastModified()
    ) {
        value = withContext(Dispatchers.IO) {
            when {
                isImage -> runCatching { decodePreviewBitmap(file) }.getOrNull()
                isVideo -> runCatching {
                    ThumbnailUtils.createVideoThumbnail(file.absolutePath, MediaStore.Images.Thumbnails.MINI_KIND)
                }.getOrNull()
                else -> null
            }
        }
    }
    val icon = when (extension) {
        "mp4", "mkv", "mov", "3gp", "webm" -> Icons.Default.Movie
        "mp3", "m4a", "wav", "ogg", "opus", "aac" -> Icons.Default.MusicNote
        "pdf" -> Icons.Default.PictureAsPdf
        "zip", "rar", "7z", "tar", "gz" -> Icons.Default.FolderZip
        "apk" -> Icons.Default.Android
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv" -> Icons.Default.Description
        else -> Icons.Default.InsertDriveFile
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        if (gridView) {
            Box(
                modifier = Modifier.fillMaxWidth().height(154.dp),
                contentAlignment = Alignment.Center
            ) {
                bitmap?.let { thumbnail ->
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } ?: Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(54.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                if (selectionMode) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelection() },
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                } else {
                    IconButton(onClick = onDelete, modifier = Modifier.align(Alignment.TopEnd)) {
                        Icon(Icons.Default.Delete, contentDescription = "نقل إلى سلة المحذوفات",
                            tint = MaterialTheme.colorScheme.error)
                    }
                }
                if (isFavorite) {
                    Icon(
                        Icons.Default.Star,
                        contentDescription = "في المفضلة",
                        tint = androidx.compose.ui.graphics.Color(0xFFFFC247),
                        modifier = Modifier.align(Alignment.TopStart).padding(9.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(name, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${extension.ifBlank { "ملف" }.uppercase()} • ${android.text.format.Formatter.formatShortFileSize(context, file.length())}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onExport, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                        Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تصدير")
                    }
                    IconButton(onClick = onCopy) {
                        Icon(Icons.Default.ContentCopy, "نسخ داخل الخزنة")
                    }
                    IconButton(onClick = onToggleFavorite) {
                        Icon(if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                            if (isFavorite) "إزالة من المفضلة" else "إضافة إلى المفضلة",
                            tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editedName = name; showRename = true }) {
                        Icon(Icons.Default.Edit, "إعادة تسمية")
                    }
                    IconButton(onClick = { showDetails = true }) {
                        Icon(Icons.Default.Info, "تفاصيل الملف")
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(modifier = Modifier.size(78.dp), contentAlignment = Alignment.Center) {
                    bitmap?.let { thumbnail ->
                        Image(
                            bitmap = thumbnail.asImageBitmap(),
                            contentDescription = name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } ?: Icon(icon, null, modifier = Modifier.size(38.dp),
                        tint = MaterialTheme.colorScheme.primary)
                    if (selectionMode) {
                        Checkbox(checked = selected, onCheckedChange = { onToggleSelection() })
                    } else {
                        IconButton(onClick = onDelete, modifier = Modifier.align(Alignment.TopEnd).size(30.dp)) {
                            Icon(Icons.Default.Delete, "نقل إلى سلة المحذوفات",
                                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, modifier = Modifier.weight(1f), maxLines = 2,
                            style = MaterialTheme.typography.bodyMedium)
                        if (isFavorite) Icon(Icons.Default.Star, "في المفضلة",
                            tint = androidx.compose.ui.graphics.Color(0xFFFFC247), modifier = Modifier.size(17.dp))
                    }
                    Text(
                        "${extension.ifBlank { "ملف" }.uppercase()} • ${android.text.format.Formatter.formatShortFileSize(context, file.length())}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = onExport) {
                            Icon(Icons.Default.FileDownload, "تصدير")
                        }
                        IconButton(onClick = onCopy) {
                            Icon(Icons.Default.ContentCopy, "نسخ داخل الخزنة")
                        }
                        IconButton(onClick = onToggleFavorite) {
                            Icon(if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                if (isFavorite) "إزالة من المفضلة" else "إضافة إلى المفضلة",
                                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editedName = name; showRename = true }) {
                            Icon(Icons.Default.Edit, "إعادة تسمية")
                        }
                        IconButton(onClick = { showDetails = true }) {
                            Icon(Icons.Default.Info, "تفاصيل الملف")
                        }
                    }
                }
            }
        }
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("إعادة تسمية الملف") },
            text = {
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    singleLine = true,
                    label = { Text("الاسم الجديد") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val requestedName = editedName.trim()
                        if (requestedName.isNotBlank()) {
                            onRename(requestedName)
                            showRename = false
                        }
                    },
                    enabled = editedName.isNotBlank() && editedName.trim() != name
                ) { Text("حفظ") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("إلغاء") } }
        )
    }
    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text("تفاصيل الملف") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الاسم: $name")
                    Text("النوع: ${extension.ifBlank { "غير محدد" }.uppercase()}")
                    Text("الحجم: ${android.text.format.Formatter.formatFileSize(context, file.length())}")
                    Text("آخر تعديل: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))}")
                    Text("الموقع: داخل خزنة Sirr المحلية")
                }
            },
            confirmButton = { TextButton(onClick = { showDetails = false }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun FullscreenPreviewDialog(
    file: File,
    imageFiles: List<File>,
    name: String,
    onNavigate: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val extension = name.substringAfterLast('.', "").lowercase()

    val imageTypes = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic")
    val imageIndex = imageFiles.indexOfFirst { it.absolutePath == file.absolutePath }
    var imageScale by remember(file.absolutePath) { mutableFloatStateOf(1f) }
    var imageOffsetX by remember(file.absolutePath) { mutableFloatStateOf(0f) }
    var imageOffsetY by remember(file.absolutePath) { mutableFloatStateOf(0f) }
    val imageTransform = rememberTransformableState { zoomChange, panChange, _ ->
        imageScale = (imageScale * zoomChange).coerceIn(1f, 5f)
        if (imageScale == 1f) {
            imageOffsetX = 0f
            imageOffsetY = 0f
        } else {
            imageOffsetX += panChange.x
            imageOffsetY += panChange.y
        }
    }
    val videoTypes = setOf("mp4", "mkv", "mov", "3gp", "webm")
    var activeVideoView by remember(file.absolutePath) { mutableStateOf<VideoView?>(null) }
    val textTypes = setOf("txt", "csv", "json", "xml", "log", "md")
    var textContent by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var textFailed by remember(file.absolutePath) { mutableStateOf(false) }
    var pdfBitmap by remember(file.absolutePath) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var pdfPage by remember(file.absolutePath) { mutableIntStateOf(0) }
    var pdfPageCount by remember(file.absolutePath) { mutableIntStateOf(0) }
    var pdfFailed by remember(file.absolutePath) { mutableStateOf(false) }

    LaunchedEffect(file.absolutePath) {
        if (extension in textTypes) {
            val result = withContext(Dispatchers.IO) {
                runCatching { file.inputStream().bufferedReader().use { it.readText().take(1000000) } }
            }
            textContent = result.getOrNull()
            textFailed = result.isFailure
        }
    }

    DisposableEffect(file.absolutePath) {
        onDispose {
            pdfBitmap?.recycle()
            pdfBitmap = null
        }
    }

    DisposableEffect(file.absolutePath) {
        onDispose {
            activeVideoView?.stopPlayback()
            activeVideoView = null
        }
    }

    LaunchedEffect(file.absolutePath, pdfPage) {
        if (extension == "pdf") {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                        PdfRenderer(descriptor).use { renderer ->
                            require(renderer.pageCount > 0) { "ملف PDF لا يحتوي صفحات" }
                            val index = pdfPage.coerceIn(0, renderer.pageCount - 1)
                            renderer.openPage(index).use { page ->
                                val targetWidth = 1400
                                val targetHeight = (targetWidth.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                                val bitmap = android.graphics.Bitmap.createBitmap(
                                    targetWidth, targetHeight, android.graphics.Bitmap.Config.ARGB_8888
                                )
                                bitmap.eraseColor(android.graphics.Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Triple(bitmap, renderer.pageCount, index)
                            }
                        }
                    }
                }
            }
            result.fold(
                { (bitmap, count, index) ->
                    pdfBitmap?.recycle()
                    pdfBitmap = bitmap
                    pdfPageCount = count
                    pdfPage = index
                    pdfFailed = false
                },
                {
                    pdfFailed = true
                    pdfBitmap?.recycle()
                    pdfBitmap = null
                }
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(0xFF030914)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF10264A)).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "إغلاق المعاينة") }
                    Text(name, Modifier.weight(1f), maxLines = 1, color = androidx.compose.ui.graphics.Color.White)
                    TextButton(onClick = onDismiss) { Text("تم") }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        extension in imageTypes -> {
                            val bitmap by produceState<android.graphics.Bitmap?>(
                                initialValue = null,
                                key1 = file.absolutePath,
                                key2 = file.lastModified()
                            ) {
                                value = withContext(Dispatchers.IO) {
                                    runCatching { decodePreviewBitmap(file) }.getOrNull()
                                }
                            }
                            DisposableEffect(bitmap) {
                                onDispose { bitmap?.recycle() }
                            }
                            bitmap?.let { preview ->
                                Image(
                                    bitmap = preview.asImageBitmap(),
                                    contentDescription = name,
                                    modifier = Modifier.fillMaxSize()
                                        .transformable(imageTransform)
                                        .graphicsLayer(
                                            scaleX = imageScale,
                                            scaleY = imageScale,
                                            translationX = imageOffsetX,
                                            translationY = imageOffsetY
                                        ),
                                    contentScale = ContentScale.Fit
                                )
                                Row(
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .background(androidx.compose.ui.graphics.Color(0xCC10264A))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = { if (imageIndex > 0) onNavigate(imageFiles[imageIndex - 1]) },
                                        enabled = imageIndex > 0
                                    ) { Text("السابقة", color = androidx.compose.ui.graphics.Color.White) }
                                    TextButton(onClick = {
                                        imageScale = 1f
                                        imageOffsetX = 0f
                                        imageOffsetY = 0f
                                    }) { Text("إعادة ضبط", color = androidx.compose.ui.graphics.Color.White) }
                                    Text(
                                        if (imageIndex >= 0) "${imageIndex + 1} / ${imageFiles.size}" else "صورة",
                                        color = androidx.compose.ui.graphics.Color.White
                                    )
                                    TextButton(
                                        onClick = { if (imageIndex >= 0 && imageIndex < imageFiles.lastIndex) onNavigate(imageFiles[imageIndex + 1]) },
                                        enabled = imageIndex >= 0 && imageIndex < imageFiles.lastIndex
                                    ) { Text("التالية", color = androidx.compose.ui.graphics.Color.White) }
                                }
                            } ?: Text("تعذر عرض الصورة", color = androidx.compose.ui.graphics.Color.White)
                        }
                        extension in videoTypes -> AndroidView(
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    activeVideoView = this
                                    setVideoPath(file.absolutePath)
                                    setOnPreparedListener { it.isLooping = false; start() }
                                }
                            },
                            update = { view -> activeVideoView = view }
                        )
                        extension in textTypes -> when {
                            textFailed -> Text("تعذرت قراءة الملف النصي", color = androidx.compose.ui.graphics.Color.White)
                            textContent == null -> CircularProgressIndicator()
                            else -> LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                                item { Text(textContent!!, color = androidx.compose.ui.graphics.Color(0xFFEAF2FF)) }
                            }
                        }
                        extension == "pdf" -> Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                when {
                                    pdfFailed -> Text(
                                        "تعذرت معاينة ملف PDF. قد يكون الملف تالفاً أو محمياً.",
                                        color = androidx.compose.ui.graphics.Color.White
                                    )
                                    pdfBitmap == null -> CircularProgressIndicator()
                                    else -> Image(
                                        bitmap = pdfBitmap!!.asImageBitmap(),
                                        contentDescription = "صفحة PDF ${pdfPage + 1}",
                                        modifier = Modifier.fillMaxSize().padding(8.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                            }
                            if (pdfPageCount > 0) {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { pdfPage = (pdfPage - 1).coerceAtLeast(0) },
                                        enabled = pdfPage > 0
                                    ) { Text("السابقة") }
                                    Text(
                                        "صفحة ${pdfPage + 1} من $pdfPageCount",
                                        color = androidx.compose.ui.graphics.Color.White
                                    )
                                    OutlinedButton(
                                        onClick = { pdfPage = (pdfPage + 1).coerceAtMost(pdfPageCount - 1) },
                                        enabled = pdfPage < pdfPageCount - 1
                                    ) { Text("التالية") }
                                }
                            }
                        }
                        else -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.InsertDriveFile, null, Modifier.size(72.dp),
                                tint = androidx.compose.ui.graphics.Color(0xFF48C9FF))
                            Text(name, color = androidx.compose.ui.graphics.Color.White)
                            Text("لا تتوفر معاينة داخلية لهذا النوع حالياً.",
                                color = androidx.compose.ui.graphics.Color(0xFFB9C9E5))
                            OutlinedButton(onClick = { openStoredFileExternally(context, file, name) }) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("فتح بتطبيق آخر")
                            }
                        }
                    }
                }
            }
        }
    }
}


/** Opens a temporary unchanged copy through Android's document viewer. */
private fun openStoredFileExternally(context: Context, source: File, displayName: String) {
    try {
        check(source.isFile && source.name.endsWith(".vault")) { "الملف غير موجود داخل الخزنة" }
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val safeName = displayName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(120).ifBlank { "document" }
        val copy = File(exportDir, UUID.randomUUID().toString() + "_" + safeName)
        source.inputStream().buffered().use { input ->
            copy.outputStream().buffered().use { output -> input.copyTo(output) }
        }
        val extension = safeName.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: when (extension) {
                "doc" -> "application/msword"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "xls" -> "application/vnd.ms-excel"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                "ppt" -> "application/vnd.ms-powerpoint"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "apk" -> "application/vnd.android.package-archive"
                else -> "*/*"
            }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", copy)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "فتح الملف باستخدام"))
    } catch (e: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "لا يوجد تطبيق مثبت لفتح هذا النوع من الملفات", android.widget.Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "تعذر فتح الملف: ${e.message ?: "خطأ غير معروف"}", android.widget.Toast.LENGTH_LONG).show()
    }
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


@Composable
private fun ExternalImagePreviewDialog(document: DocumentFile, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var bitmap by remember(document.uri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember(document.uri) { mutableStateOf(true) }
    var failed by remember(document.uri) { mutableStateOf(false) }
    var imageScale by remember(document.uri) { mutableFloatStateOf(1f) }
    var imageOffsetX by remember(document.uri) { mutableFloatStateOf(0f) }
    var imageOffsetY by remember(document.uri) { mutableFloatStateOf(0f) }
    val imageTransform = rememberTransformableState { zoomChange, panChange, _ ->
        imageScale = (imageScale * zoomChange).coerceIn(1f, 5f)
        if (imageScale == 1f) {
            imageOffsetX = 0f
            imageOffsetY = 0f
        } else {
            imageOffsetX += panChange.x
            imageOffsetY += panChange.y
        }
    }

    LaunchedEffect(document.uri) {
        loading = true
        failed = false
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val boundsStream = context.contentResolver.openInputStream(document.uri)
                    ?: error("تعذر فتح الصورة")
                boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
                check(bounds.outWidth > 0 && bounds.outHeight > 0) { "صيغة الصورة غير مدعومة" }
                var sample = 1
                while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1) }
                context.contentResolver.openInputStream(document.uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                    ?: error("تعذر قراءة الصورة")
            }.getOrNull()
        }
        failed = bitmap == null
        loading = false
    }
    DisposableEffect(bitmap) {
        onDispose { bitmap?.recycle() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(0xFF030914)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFF10264A)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "إغلاق المعاينة") }
                    Text(document.name ?: "معاينة الصورة", Modifier.weight(1f), color = androidx.compose.ui.graphics.Color.White, maxLines = 1)
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        loading -> CircularProgressIndicator()
                        failed -> Text("تعذرت معاينة هذه الصورة.", color = androidx.compose.ui.graphics.Color.White)
                        bitmap != null -> Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = document.name,
                            modifier = Modifier.fillMaxSize().padding(8.dp)
                                .transformable(imageTransform)
                                .graphicsLayer(
                                    scaleX = imageScale,
                                    scaleY = imageScale,
                                    translationX = imageOffsetX,
                                    translationY = imageOffsetY
                                ),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
            }
        }
    }
}

/** Opens a selected phone/SD-card document with an installed viewer without copying or modifying it. */
private fun openExternalDocument(context: Context, document: DocumentFile) {
    try {
        check(document.isFile) { "العنصر المحدد ليس ملفاً" }
        val extension = document.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val mime = context.contentResolver.getType(document.uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(document.uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "فتح الملف باستخدام"))
    } catch (_: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "لا يوجد تطبيق مثبت لفتح هذا النوع من الملفات", android.widget.Toast.LENGTH_LONG).show()
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "تعذر فتح الملف: ${error.message ?: "خطأ غير معروف"}", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun ExternalFileBrowserDialog(
    rootUri: Uri,
    onDismiss: () -> Unit,
    onImport: (DocumentFile) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val root = remember(rootUri) { DocumentFile.fromTreeUri(context, rootUri) }
    var navigationStack by remember(rootUri) { mutableStateOf(listOf(rootUri)) }
    val currentUri = navigationStack.last()
    var refresh by remember { mutableIntStateOf(0) }
    val current = remember(currentUri) {
        if (currentUri == rootUri) root else DocumentFile.fromTreeUri(context, currentUri)
    }
    var entries by remember(currentUri, refresh) { mutableStateOf<List<DocumentFile>?>(null) }
    var loadError by remember(currentUri, refresh) { mutableStateOf<String?>(null) }
    var previewDocument by remember { mutableStateOf<DocumentFile?>(null) }
    var previewPdfDocument by remember { mutableStateOf<DocumentFile?>(null) }

    // Storage providers can be slow, especially on SD cards and large folders.
    // Enumerate off the main thread so the dialog remains responsive.
    LaunchedEffect(currentUri, refresh) {
        entries = null
        loadError = null
        try {
            entries = withContext(Dispatchers.IO) {
                current?.listFiles()
                    ?.sortedWith(compareBy<DocumentFile>({ !it.isDirectory }, { it.name?.lowercase() ?: "" }))
                    ?: emptyList()
            }
        } catch (error: Exception) {
            loadError = error.message ?: "تعذر قراءة المجلد"
            entries = emptyList()
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(12.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "إغلاق") }
                    Text("متصفح ملفات الجهاز", style = MaterialTheme.typography.titleLarge)
                }
                Text(root?.name ?: "ملفات الجهاز", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { navigationStack = listOf(rootUri); refresh++ }, enabled = currentUri != rootUri) { Text("الجذر") }
                    Text(" / ")
                    Text(current?.name ?: "المجلد الحالي", maxLines = 1)
                }
                HorizontalDivider()
                when {
                    entries == null -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator()
                                Text("جارٍ قراءة محتويات المجلد…")
                            }
                        }
                    }
                    loadError != null -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("تعذرت قراءة المجلد: $loadError")
                        }
                    }
                    entries!!.isEmpty() -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("هذا المجلد فارغ.")
                        }
                    }
                    else -> {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 6.dp)) {
                        items(entries!!, key = { it.uri.toString() }) { entry ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (entry.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile, null)
                                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                    Text(entry.name ?: "بدون اسم", maxLines = 2)
                                    Text(if (entry.isDirectory) "مجلد" else android.text.format.Formatter.formatShortFileSize(context, entry.length()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (entry.isDirectory) {
                                    IconButton(onClick = { navigationStack = navigationStack + entry.uri; refresh++ }) { Icon(Icons.Default.ChevronRight, "فتح المجلد") }
                                } else {
                                    val entryName = entry.name.orEmpty()
                                    val entryExtension = entryName.substringAfterLast('.', "").lowercase()
                                    val isImage = entry.type?.startsWith("image/") == true ||
                                        entryExtension in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
                                    if (isImage) {
                                        IconButton(onClick = { previewDocument = entry }) {
                                            Icon(Icons.Default.Image, "معاينة الصورة")
                                        }
                                    } else if (entry.type == "application/pdf" || entryExtension == "pdf") {
                                        IconButton(onClick = { previewPdfDocument = entry }) {
                                            Icon(Icons.Default.PictureAsPdf, "معاينة PDF")
                                        }
                                    }
                                    IconButton(onClick = { openExternalDocument(context, entry) }) {
                                        Icon(Icons.Default.OpenInNew, "فتح الملف")
                                    }
                                    IconButton(onClick = { onImport(entry) }) {
                                        Icon(Icons.Default.FileDownload, "استيراد إلى الخزنة")
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(onClick = {
                        if (navigationStack.size > 1) {
                            navigationStack = navigationStack.dropLast(1)
                            refresh++
                        }
                    }, enabled = navigationStack.size > 1) { Text("المجلد السابق") }
                    TextButton(onClick = { refresh++ }) { Text("تحديث") }
                }
                Text("التصفح للقراءة والاستيراد فقط؛ لا تُحذف أو تُعدّل ملفات الهاتف.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    previewDocument?.let { document ->
        ExternalImagePreviewDialog(document = document, onDismiss = { previewDocument = null })
    }
    previewPdfDocument?.let { document ->
        ExternalPdfPreviewDialog(document = document, onDismiss = { previewPdfDocument = null })
    }
    }
}

/** Renders a phone/SD-card PDF directly from its read-only content URI. */
@Composable
private fun ExternalPdfPreviewDialog(document: DocumentFile, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pageIndex by remember(document.uri) { mutableIntStateOf(0) }
    var pageCount by remember(document.uri) { mutableIntStateOf(0) }
    var bitmap by remember(document.uri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember(document.uri) { mutableStateOf(true) }
    var failed by remember(document.uri) { mutableStateOf(false) }

    LaunchedEffect(document.uri, pageIndex) {
        loading = true
        failed = false
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val descriptor = context.contentResolver.openFileDescriptor(document.uri, "r")
                    ?: error("تعذر فتح ملف PDF")
                descriptor.use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        require(renderer.pageCount > 0) { "ملف PDF لا يحتوي صفحات" }
                        val safeIndex = pageIndex.coerceIn(0, renderer.pageCount - 1)
                        renderer.openPage(safeIndex).use { page ->
                            val targetWidth = 1600
                            val targetHeight = (targetWidth.toFloat() * page.height / page.width)
                                .toInt().coerceAtLeast(1)
                            val rendered = android.graphics.Bitmap.createBitmap(
                                targetWidth, targetHeight, android.graphics.Bitmap.Config.ARGB_8888
                            )
                            rendered.eraseColor(android.graphics.Color.WHITE)
                            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            Triple(rendered, renderer.pageCount, safeIndex)
                        }
                    }
                }
            }
        }
        result.fold(
            { (rendered, count, safeIndex) ->
                bitmap?.recycle()
                bitmap = rendered
                pageCount = count
                pageIndex = safeIndex
                failed = false
            },
            {
                bitmap?.recycle()
                bitmap = null
                failed = true
            }
        )
        loading = false
    }

    DisposableEffect(document.uri) {
        onDispose {
            bitmap?.recycle()
            bitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(0xFF030914)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Color(0xFF10264A))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "إغلاق المعاينة") }
                    Text(
                        document.name ?: "معاينة PDF",
                        Modifier.weight(1f),
                        color = androidx.compose.ui.graphics.Color.White,
                        maxLines = 1
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        loading -> CircularProgressIndicator()
                        failed -> Text(
                            "تعذرت معاينة ملف PDF. قد يكون الملف تالفاً أو محمياً أو غير مدعوم.",
                            color = androidx.compose.ui.graphics.Color.White
                        )
                        bitmap != null -> Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = "صفحة PDF ${pageIndex + 1}",
                            modifier = Modifier.fillMaxSize().padding(8.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                }
                if (pageCount > 0 && !failed) {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { pageIndex = (pageIndex - 1).coerceAtLeast(0) },
                            enabled = !loading && pageIndex > 0
                        ) { Text("السابقة") }
                        Text(
                            "صفحة ${pageIndex + 1} من $pageCount",
                            color = androidx.compose.ui.graphics.Color.White
                        )
                        OutlinedButton(
                            onClick = { pageIndex = (pageIndex + 1).coerceAtMost(pageCount - 1) },
                            enabled = !loading && pageIndex < pageCount - 1
                        ) { Text("التالية") }
                    }
                }
            }
        }
    }
}

/**
 * Decode a bounded preview bitmap instead of loading a full-resolution photo into memory.
 * This avoids large-image OutOfMemory crashes while keeping the original vault file untouched.
 */
private fun decodePreviewBitmap(file: File): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (bounds.outWidth / sampleSize > 2560 || bounds.outHeight / sampleSize > 2560) {
        sampleSize *= 2
    }
    return BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply {
            inSampleSize = sampleSize.coerceAtLeast(1)
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
    )
}
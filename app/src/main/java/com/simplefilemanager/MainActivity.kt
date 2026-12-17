package com.simplefilemanager

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.launch
import java.io.File

private val Blue = Color(0xFF2563EB)

private fun findFilesRecursively(directory: DocumentFile, query: String): List<DocumentFile> {
    val results = mutableListOf<DocumentFile>()
    val visited = mutableSetOf<String>()
    fun walk(folder: DocumentFile) {
        if (!visited.add(folder.uri.toString())) return
        val children = runCatching { folder.listFiles().toList() }.getOrDefault(emptyList())
        for (child in children) {
            val name = child.name.orEmpty().lowercase()
            val matches = if (query.contains("|")) {
                query.split("|").filter { it.isNotBlank() }.any { name.endsWith(it.lowercase()) }
            } else {
                name.contains(query.lowercase())
            }
            if (matches) results.add(child)
            if (child.isDirectory) walk(child)
        }
    }
    walk(directory)
    return results
}

private fun formatBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "${value.toLong()} ${units[index]}" else String.format("%.1f %s", value, units[index])
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FileManagerScreen() }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun FileManagerScreen() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("fm", 0) }
    var root by remember {
        mutableStateOf(
            prefs.getString("uri", null)?.let(Uri::parse)?.let {
                DocumentFile.fromTreeUri(ctx, it)
            }
        )
    }
    var current by remember { mutableStateOf(root) }
    var files by remember { mutableStateOf(emptyList<DocumentFile>()) }
    var query by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<DocumentFile?>(null) }
    var selectedFile by remember { mutableStateOf<DocumentFile?>(null) }
    var showFileActions by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    var transferMode by remember { mutableStateOf<String?>(null) }
    var showDestinationPicker by remember { mutableStateOf(false) }
    var destinationDir by remember { mutableStateOf(Environment.getExternalStorageDirectory()) }
    var showSearch by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf(emptyList<ApplicationInfo>()) }
    var appCategory by remember { mutableStateOf(0) }
    var showInstalledApps by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<ApplicationInfo?>(null) }
    var hasAllFilesAccess by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager())
    }

    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val internalStorage = remember {
        DocumentFile.fromFile(Environment.getExternalStorageDirectory())
    }

    fun refresh() {
        files = current?.listFiles()?.sortedWith(
            compareBy<DocumentFile>({ !it.isDirectory }, { it.name.orEmpty().lowercase() })
        ) ?: emptyList()
    }

    fun performTransfer(source: DocumentFile, destination: File, move: Boolean): Boolean {
        fun uniqueName(parent: File, original: String, isDirectory: Boolean): String {
            if (!File(parent, original).exists()) return original
            val dot = original.lastIndexOf('.')
            val base = if (!isDirectory && dot > 0) original.substring(0, dot) else original
            val extension = if (!isDirectory && dot > 0) original.substring(dot) else ""
            var index = 1
            var candidate: String
            do {
                candidate = "$base ($index)$extension"
                index++
            } while (File(parent, candidate).exists())
            return candidate
        }

        fun copyRecursively(item: DocumentFile, parent: File): Boolean {
            val target = File(parent, uniqueName(parent, item.name ?: "Dosya", item.isDirectory))
            return try {
                if (item.isDirectory) {
                    if (!target.mkdir()) return false
                    val children = item.listFiles()
                    children.all { child -> copyRecursively(child, target) }
                } else {
                    val input = ctx.contentResolver.openInputStream(item.uri) ?: return false
                    input.use { sourceStream ->
                        target.outputStream().use { targetStream ->
                            sourceStream.copyTo(targetStream)
                        }
                    }
                    true
                }
            } catch (_: Exception) {
                target.deleteRecursively()
                false
            }
        }

        if (!destination.exists() || !destination.isDirectory || !destination.canWrite()) return false
        val sourcePath = source.uri.takeIf { it.scheme == "file" }?.path?.let(::File)
        if (sourcePath != null && (sourcePath == destination ||
                destination.absolutePath.startsWith(sourcePath.absolutePath.trimEnd('/') + "/"))) return false
        val success = copyRecursively(source, destination)
        if (success && move) source.delete()
        return success
    }

    val accessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasAllFilesAccess = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        if (hasAllFilesAccess) {
            root = internalStorage
            current = internalStorage
            showInstalledApps = false
            refresh()
            scope.launch { pagerState.animateScrollToPage(1) }
        }
    }

    fun openInternalStorage() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            accessLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${ctx.packageName}")
                )
            )
        } else {
            root = internalStorage
            current = internalStorage
            showInstalledApps = false
            refresh()
            scope.launch { pagerState.animateScrollToPage(1) }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.edit().putString("uri", uri.toString()).apply()
            root = DocumentFile.fromTreeUri(ctx, uri)
            current = root
            refresh()
            scope.launch { pagerState.animateScrollToPage(1) }
        }
    }


    LaunchedEffect(current) { refresh() }

    MaterialTheme(colorScheme = lightColorScheme(primary = Blue, background = Color(0xFFF6F8FC))) {
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(R.string.app_name),
                                fontWeight = FontWeight.Bold
                            )
                        },
                        actions = {
                            if (pagerState.currentPage == 1 && current != null) {
                                IconButton(onClick = {
                                    showSearch = !showSearch
                                    query = ""
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "Ara")
                                }
                            }
                            IconButton(onClick = { picker.launch(null) }) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "Klasör seç")
                            }
                        }
                    )
                    TabRow(selectedTabIndex = pagerState.currentPage) {
                        Tab(
                            selected = pagerState.currentPage == 0,
                            onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                            text = { Text("Ana Sayfa") },
                            icon = { Icon(Icons.Default.Home, contentDescription = null) }
                        )
                        Tab(
                            selected = pagerState.currentPage == 1,
                            onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                            text = { Text("Dahili Depolama") },
                            icon = { Icon(Icons.Default.Folder, contentDescription = null) }
                        )
                    }
                }
            },
            floatingActionButton = {
                if (pagerState.currentPage == 1 && current != null) {
                    FloatingActionButton(onClick = {
                        target = null
                        newName = ""
                        dialog = true
                    }) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "Yeni klasör")
                    }
                }
            }
        ) { pad ->
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().padding(pad)
            ) { page ->
                if (page == 0) {
                    val storageRoot = Environment.getExternalStorageDirectory()
                    val totalBytes = storageRoot.totalSpace.coerceAtLeast(1L)
                    val freeBytes = storageRoot.freeSpace.coerceAtLeast(0L)
                    val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
                    val usedFraction = (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    val categories = listOf(
                        Triple(Icons.Default.Image, "Resimler", "image"),
                        Triple(Icons.Default.VideoLibrary, "Videolar", "video"),
                        Triple(Icons.Default.MusicNote, "Müzik", "audio"),
                        Triple(Icons.Default.Description, "Belgeler", "document"),
                        Triple(Icons.Default.Android, "APK'lar", "apk"),
                        Triple(Icons.Default.Download, "İndirilenler", "downloads")
                    )
                    Column(
                        Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Dosya veya klasör ara") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    showInstalledApps = false
                                    if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                                        openInternalStorage()
                                    } else {
                                        root = internalStorage
                                        current = internalStorage
                                        showSearch = true
                                        scope.launch { pagerState.animateScrollToPage(1) }
                                    }
                                }) {
                                    Icon(Icons.Default.ArrowForward, contentDescription = "Dosya ara")
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.large
                        )
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF172554)),
                            shape = MaterialTheme.shapes.extraLarge
                        ) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Storage, contentDescription = null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Dahili depolama", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    Text("${(usedFraction * 100).toInt()}% dolu", color = Color.White)
                                }
                                LinearProgressIndicator(
                                    progress = { usedFraction },
                                    modifier = Modifier.fillMaxWidth().height(9.dp),
                                    color = Color(0xFF60A5FA),
                                    trackColor = Color(0xFF334155)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(formatBytes(usedBytes), color = Color.White, fontWeight = FontWeight.Bold)
                                        Text("Kullanılan", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatBytes(totalBytes), color = Color.White, fontWeight = FontWeight.Bold)
                                        Text("Toplam alan", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Button(
                                    onClick = { openInternalStorage() },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF172554))
                                ) { Text("Dosyalara göz at", fontWeight = FontWeight.Bold) }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Kategoriler", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { openInternalStorage() }) { Text("Tüm dosyalar") }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            categories.chunked(3).forEach { rowItems ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    rowItems.forEach { (icon, label, kind) ->
                                        Card(
                                            modifier = Modifier.weight(1f).height(94.dp).clickable {
                                                if (kind == "downloads") {
                                                    if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) openInternalStorage()
                                                    else {
                                                        root = internalStorage
                                                        current = DocumentFile.fromFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
                                                        showInstalledApps = false
                                                        query = ""
                                                        scope.launch { pagerState.animateScrollToPage(1) }
                                                    }
                                                } else {
                                                    root = internalStorage
                                                    current = internalStorage
                                                    showInstalledApps = false
                                                    query = when (kind) {
                                                        "image" -> ".jpg|.jpeg|.png|.webp|.gif"
                                                        "video" -> ".mp4|.mkv|.mov|.avi"
                                                        "audio" -> ".mp3|.wav|.m4a|.ogg"
                                                        "document" -> ".pdf|.doc|.docx|.xls|.xlsx|.txt|.ppt|.pptx"
                                                        else -> ".apk"
                                                    }
                                                    scope.launch { pagerState.animateScrollToPage(1) }
                                                }
                                            },
                                            colors = CardDefaults.cardColors(containerColor = Color.White)
                                        ) {
                                            Column(
                                                Modifier.fillMaxSize().padding(10.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Icon(icon, contentDescription = null, tint = Blue, modifier = Modifier.size(28.dp))
                                                Spacer(Modifier.height(6.dp))
                                                Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                    repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                        Text("Hızlı erişim", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                val pm = ctx.packageManager
                                installedApps = runCatching { pm.getInstalledApplications(PackageManager.MATCH_ALL or PackageManager.GET_META_DATA) }.getOrDefault(emptyList())
                                appCategory = 0
                                showInstalledApps = true
                                scope.launch { pagerState.animateScrollToPage(1) }
                            },
                            colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Apps, contentDescription = null, tint = Blue, modifier = Modifier.size(30.dp))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Yüklü uygulamalar", fontWeight = FontWeight.SemiBold)
                                    Text("Uygulamaları görüntüle, aç ve kaldır", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null)
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        if (showSearch && current != null) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text(stringResource(R.string.search_hint)) },
                                singleLine = true
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        if (showInstalledApps) {
                            Column(Modifier.fillMaxSize()) {
                                Text(
                                    "Uygulama Yöneticisi",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                Text(
                                    "Yüklü uygulamaları yönetin",
                                    color = Color.Gray,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(bottom = 10.dp)
                                )
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = { Text("Uygulama ara") },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    singleLine = true
                                )
                                Spacer(Modifier.height(10.dp))
                                TabRow(selectedTabIndex = appCategory) {
                                    Tab(
                                        selected = appCategory == 0,
                                        onClick = { appCategory = 0 },
                                        text = { Text("Kullanıcı Uygulamaları") }
                                    )
                                    Tab(
                                        selected = appCategory == 1,
                                        onClick = { appCategory = 1 },
                                        text = { Text("Sistem Uygulamaları") }
                                    )
                                }
                                val visibleApps = installedApps.filter { app ->
                                    val isSystem = app.flags and (
                                        ApplicationInfo.FLAG_SYSTEM or
                                            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
                                    ) != 0
                                    val matchesCategory = if (appCategory == 1) isSystem else !isSystem
                                    val label = app.loadLabel(ctx.packageManager).toString()
                                    matchesCategory && (
                                        query.isBlank() ||
                                            label.contains(query, ignoreCase = true) ||
                                            app.packageName.contains(query, ignoreCase = true)
                                        )
                                }.sortedBy { it.loadLabel(ctx.packageManager).toString().lowercase() }

                                if (visibleApps.isEmpty()) {
                                    Box(
                                        Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("Bu kategoride uygulama bulunamadı.")
                                    }
                                } else {
                                    LazyColumn {
                                        items(visibleApps, key = { it.packageName }) { app ->
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .clickable { selectedApp = app }
                                                    .padding(vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    Icons.Default.Android,
                                                    contentDescription = null,
                                                    tint = Blue,
                                                    modifier = Modifier.size(40.dp)
                                                )
                                                Column(
                                                    Modifier.weight(1f).padding(start = 14.dp)
                                                ) {
                                                    Text(
                                                        app.loadLabel(ctx.packageManager).toString(),
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    Text(
                                                        app.packageName,
                                                        color = Color.Gray,
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                                Icon(
                                                    Icons.Default.OpenInNew,
                                                    contentDescription = "Uygulamayı aç",
                                                    tint = Color.Gray
                                                )
                                            }
                                            HorizontalDivider()
                                        }
                                    }
                                }
                            }
                        } else if (current == null) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Blue),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(20.dp)) {
                                    Text(
                                        stringResource(R.string.storage),
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                    Text(
                                        stringResource(R.string.select_folder_hint),
                                        color = Color.White
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Button(onClick = { openInternalStorage() }) {
                                        Text("Dahili depolamayı aç")
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(onClick = { picker.launch(null) }) {
                                        Text(stringResource(R.string.choose_folder))
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        if (hasAllFilesAccess) "Tüm dosyalara erişim açık"
                                        else "Dahili depolamanın tamamı için tüm dosyalara erişim izni gerekir",
                                        color = Color.White
                                    )
                                }
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (current != root) {
                                    IconButton(onClick = {
                                        current = current?.parentFile ?: root
                                    }) {
                                        Icon(Icons.Default.ArrowBack, contentDescription = "Geri")
                                    }
                                }
                                Text(
                                    current?.name ?: "Dahili Depolama",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { refresh() }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Yenile")
                                }
                            }

                            val shown = remember(root, query, files) {
                                if (query.isBlank()) files
                                else root?.let { findFilesRecursively(it, query) } ?: files.filter { item ->
                                    val name = item.name.orEmpty().lowercase()
                                    if (query.contains("|")) query.split("|").any { term -> name.endsWith(term) }
                                    else name.contains(query.lowercase())
                                }
                            }
                            if (shown.isEmpty()) {
                                Box(
                                    Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(stringResource(R.string.empty_folder))
                                }
                            } else {
                                LazyColumn {
                                    items(shown) { f ->
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .combinedClickable(
                                                    onClick = {
                                                        if (f.isDirectory) {
                                                            current = f
                                                            showInstalledApps = false
                                                            query = ""
                                                        } else {
                                                            selectedFile = f
                                                            showFileActions = true
                                                        }
                                                    },
                                                    onLongClick = {
                                                        selectedFile = f
                                                        showFileMenu = true
                                                    }
                                                )
                                                .padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                if (f.isDirectory) Icons.Default.Folder
                                                else Icons.Default.InsertDriveFile,
                                                contentDescription = null,
                                                tint = Blue,
                                                modifier = Modifier.size(34.dp)
                                            )
                                            Column(Modifier.weight(1f).padding(10.dp)) {
                                                Text(f.name ?: "Unnamed")
                                                Text(
                                                    if (f.isDirectory) stringResource(R.string.folder)
                                                    else f.length().toString() + " B",
                                                    color = Color.Gray
                                                )
                                            }
                                            Icon(
                                                Icons.Default.MoreVert,
                                                contentDescription = "Basılı tutarak seçenekler",
                                                tint = Color.Gray
                                            )
                                        }
                                        HorizontalDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }


    if (selectedApp != null) {
        val app = selectedApp!!
        val pm = ctx.packageManager
        val label = app.loadLabel(pm).toString()
        val isSystemApp = app.flags and (
            ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        ) != 0
        val versionName = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(app.packageName, 0).versionName
            }
        }.getOrNull() ?: "Bilinmiyor"
        AlertDialog(
            onDismissRequest = { selectedApp = null },
            title = { Text(label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(app.packageName, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    Text("Sürüm: $versionName")
                    Text(if (isSystemApp) "Sistem uygulaması" else "Kullanıcı uygulaması")
                    Text("APK boyutu: " + formatBytes(runCatching { File(app.sourceDir).length() }.getOrDefault(0L)))
                    Button(
                        onClick = {
                            pm.getLaunchIntentForPackage(app.packageName)?.let { intent ->
                                runCatching { ctx.startActivity(intent) }
                            }
                            selectedApp = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Uygulamayı aç") }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.parse("package:" + app.packageName))
                            runCatching { ctx.startActivity(intent) }
                            selectedApp = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Uygulama bilgileri") }
                    if (!isSystemApp) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_DELETE)
                                    .setData(Uri.parse("package:" + app.packageName))
                                runCatching { ctx.startActivity(intent) }
                                selectedApp = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("Uygulamayı kaldır") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedApp = null }) { Text("Kapat") }
            }
        )
    }
    if (showDestinationPicker) {
        val dirs = destinationDir.listFiles()?.filter { it.isDirectory && it.canRead() }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        AlertDialog(
            onDismissRequest = { showDestinationPicker = false; transferMode = null },
            title = { Text(if (transferMode == "move") "Taşınacak hedef klasör" else "Kopyalama hedef klasörü") },
            text = {
                Column {
                    Text(destinationDir.absolutePath, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { destinationDir.parentFile?.let { destinationDir = it } },
                            enabled = destinationDir.parentFile != null
                        ) { Text("Üst klasör") }
                        TextButton(
                            onClick = {
                                val source = selectedFile
                                val mode = transferMode
                                if (source != null && mode != null) {
                                    val ok = performTransfer(source, destinationDir, mode == "move")
                                    if (ok) refresh()
                                }
                                showDestinationPicker = false
                                transferMode = null
                            }
                        ) { Text("Bu klasörü seç") }
                    }
                    HorizontalDivider()
                    if (dirs.isEmpty()) {
                        Text("Alt klasör bulunamadı.", modifier = Modifier.padding(12.dp))
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                            items(dirs) { dir ->
                                TextButton(
                                    onClick = { destinationDir = dir },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Folder, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(dir.name, modifier = Modifier.weight(1f))
                                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDestinationPicker = false; transferMode = null }) {
                    Text("İptal")
                }
            }
        )
    }

    if (showFileActions && selectedFile != null) {
        val file = selectedFile!!
        val mime = ctx.contentResolver.getType(file.uri) ?: "application/octet-stream"
        val lowerName = file.name.orEmpty().lowercase()
        val typeHint = when {
            mime.startsWith("image/") -> "Görsel dosyası"
            mime.startsWith("video/") -> "Video dosyası"
            mime.startsWith("audio/") -> "Ses dosyası"
            mime == "application/pdf" || lowerName.endsWith(".pdf") -> "PDF belgesi"
            lowerName.endsWith(".apk") -> "Android uygulama paketi"
            mime.startsWith("text/") -> "Metin belgesi"
            else -> "Dosya"
        }
        AlertDialog(
            onDismissRequest = { showFileActions = false },
            title = { Text(file.name ?: "Dosya") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(typeHint + " • " + file.length() + " bayt", color = Color.Gray)
                    Button(
                        onClick = {
                            showFileActions = false
                            runCatching {
                                val openIntent = Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(file.uri, mime)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                ctx.startActivity(Intent.createChooser(openIntent, "Bir uygulamayla aç"))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (lowerName.endsWith(".apk")) "Yükleyiciyle aç" else "Aç") }
                    OutlinedButton(
                        onClick = {
                            showFileActions = false
                            runCatching {
                                val share = Intent(Intent.ACTION_SEND)
                                    .setType(mime)
                                    .putExtra(Intent.EXTRA_STREAM, file.uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                ctx.startActivity(Intent.createChooser(share, "Dosyayı paylaş"))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Paylaş") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFileActions = false }) { Text("Kapat") }
            }
        )
    }

    if (showFileMenu && selectedFile != null) {
        val file = selectedFile!!
        AlertDialog(
            onDismissRequest = { showFileMenu = false },
            title = { Text(file.name ?: "Öğe seçenekleri") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showFileMenu = false
                            transferMode = "copy"
                            destinationDir = Environment.getExternalStorageDirectory()
                            showDestinationPicker = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Kopyala") }
                    TextButton(
                        onClick = {
                            showFileMenu = false
                            transferMode = "move"
                            destinationDir = current?.uri?.path?.let(::File) ?: Environment.getExternalStorageDirectory()
                            showDestinationPicker = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Taşı") }
                    TextButton(
                        onClick = {
                            showFileMenu = false
                            target = file
                            newName = file.name.orEmpty()
                            dialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Yeniden adlandır") }
                    TextButton(
                        onClick = {
                            showFileMenu = false
                            file.delete()
                            refresh()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sil", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFileMenu = false }) { Text("Vazgeç") }
            }
        )
    }

    if (dialog) {
        AlertDialog(
            onDismissRequest = { dialog = false },
            title = {
                Text(
                    if (target == null) stringResource(R.string.create_folder)
                    else stringResource(R.string.rename)
                )
            },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.folder_name)) }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newName.isNotBlank()) {
                        if (target == null) current?.createDirectory(newName)
                        else target?.renameTo(newName)
                        refresh()
                    }
                    dialog = false
                }) { Text(stringResource(R.string.create)) }
            },
            dismissButton = {
                TextButton(onClick = { dialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

package com.simplefilemanager

import android.content.Intent
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.launch
import java.io.File

private data class TabNavigationState(
    val current: DocumentFile?,
    val root: DocumentFile,
    val showInstalledApps: Boolean = false,
    val showSearch: Boolean = false,
    val query: String = "",
    val appCategory: Int = 0
)

private val Blue = Color(0xFF2563EB)

private fun shareableUri(context: android.content.Context, uri: Uri): Uri {
    if (uri.scheme != "file") return uri
    val path = uri.path ?: throw IllegalArgumentException("Dosya yolu okunamadı")
    return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
}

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

private fun appIconBitmap(app: ApplicationInfo, pm: PackageManager): Bitmap {
    val drawable = app.loadIcon(pm)
    val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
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


@Composable
private fun FileTypeIcon(file: DocumentFile, modifier: Modifier = Modifier) {
    val extension = file.name.orEmpty().substringAfterLast('.', "").lowercase()
    val (glyph, accent) = when {
        file.isDirectory -> Icons.Default.Folder to Color(0xFFF59E0B)
        extension == "apk" -> Icons.Default.Android to Color(0xFF16A34A)
        extension == "pdf" -> Icons.Default.PictureAsPdf to Color(0xFFDC2626)
        extension in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic") ->
            Icons.Default.Image to Color(0xFF0D9488)
        extension in setOf("mp4", "mkv", "avi", "mov", "3gp", "webm") ->
            Icons.Default.Movie to Color(0xFF7C3AED)
        extension in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac") ->
            Icons.Default.AudioFile to Color(0xFFDB2777)
        extension in setOf("zip", "rar", "7z", "tar", "gz", "bz2") ->
            Icons.Default.FolderZip to Color(0xFFB45309)
        extension in setOf("doc", "docx", "odt", "rtf") ->
            Icons.Default.Description to Color(0xFF2563EB)
        extension in setOf("xls", "xlsx", "csv", "ods") ->
            Icons.Default.TableChart to Color(0xFF15803D)
        extension in setOf("ppt", "pptx", "odp") ->
            Icons.Default.Slideshow to Color(0xFFEA580C)
        extension in setOf("txt", "log", "md") ->
            Icons.Default.Article to Color(0xFF64748B)
        extension in setOf("kt", "java", "js", "ts", "html", "css", "xml", "json", "py", "c", "cpp", "h", " gradle", "sql") ->
            Icons.Default.Code to Color(0xFF0891B2)
        else -> Icons.Default.InsertDriveFile to Color(0xFF64748B)
    }
    Surface(
        modifier = modifier.size(42.dp),
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.12f)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(glyph, contentDescription = extension.ifBlank { "Dosya" }, tint = accent, modifier = Modifier.size(25.dp))
        }
    }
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
    val internalStorage = remember {
        DocumentFile.fromFile(Environment.getExternalStorageDirectory())
    }
    fun isPrimaryStorageTree(uri: Uri): Boolean = runCatching {
        DocumentsContract.getTreeDocumentId(uri).startsWith("primary:", ignoreCase = true)
    }.getOrDefault(false)
    val savedExternalTree = remember {
        prefs.getString("uri", null)?.let(Uri::parse)?.takeUnless(::isPrimaryStorageTree)
            ?.let { DocumentFile.fromTreeUri(ctx, it) }
    }
    var root by remember { mutableStateOf(savedExternalTree ?: internalStorage) }
    var current by remember { mutableStateOf<DocumentFile?>(null) }
    var files by remember { mutableStateOf(emptyList<DocumentFile>()) }
    var query by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<DocumentFile?>(null) }
    var selectedFile by remember { mutableStateOf<DocumentFile?>(null) }
    var pendingTransferFile by remember { mutableStateOf<DocumentFile?>(null) }
    var pendingTransferMode by remember { mutableStateOf<String?>(null) }
    var pendingTransferItems by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var selectedFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var showFileActions by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    var transferMode by remember { mutableStateOf<String?>(null) }
    var showDestinationPicker by remember { mutableStateOf(false) }
    var destinationDir by remember { mutableStateOf(Environment.getExternalStorageDirectory()) }
    var showSearch by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var fileSort by remember { mutableStateOf("name") }
    var appSort by remember { mutableStateOf("name") }
    var sortAscending by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf(emptyList<ApplicationInfo>()) }
    var appCategory by remember { mutableStateOf(0) }
    var showInstalledApps by remember { mutableStateOf(false) }
    var selectedApp by remember { mutableStateOf<ApplicationInfo?>(null) }
    var backupApp by remember { mutableStateOf<ApplicationInfo?>(null) }
    var hasAllFilesAccess by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager())
    }

    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) }
    var tab0State by remember {
        mutableStateOf(TabNavigationState(null, savedExternalTree ?: internalStorage))
    }
    var tab1State by remember {
        mutableStateOf(TabNavigationState(internalStorage, internalStorage))
    }

    LaunchedEffect(pagerState.currentPage) {
        val nextTab = pagerState.currentPage
        if (nextTab != activeTab) {
            val outgoing = TabNavigationState(
                current = current,
                root = root,
                showInstalledApps = showInstalledApps,
                showSearch = showSearch,
                query = query,
                appCategory = appCategory
            )
            if (activeTab == 0) tab0State = outgoing else tab1State = outgoing

            val incoming = if (nextTab == 0) tab0State else tab1State
            current = incoming.current
            root = incoming.root
            showInstalledApps = incoming.showInstalledApps
            showSearch = incoming.showSearch
            query = incoming.query
            appCategory = incoming.appCategory
            activeTab = nextTab
        }
    }

    fun refresh() {
        files = current?.listFiles()?.sortedWith(
            compareBy<DocumentFile>({ !it.isDirectory }, { it.name.orEmpty().lowercase() })
        ) ?: emptyList()
    }

    fun performTransfer(source: DocumentFile, destination: DocumentFile, move: Boolean): Boolean {
        fun uniqueName(parent: DocumentFile, original: String, isDirectory: Boolean): String {
            val existing = parent.listFiles().mapNotNull { it.name }.toSet()
            if (original !in existing) return original
            val dot = original.lastIndexOf('.')
            val base = if (!isDirectory && dot > 0) original.substring(0, dot) else original
            val extension = if (!isDirectory && dot > 0) original.substring(dot) else ""
            var index = 1
            var candidate: String
            do { candidate = "$base ($index)$extension"; index++ } while (candidate in existing)
            return candidate
        }
        fun copyRecursively(item: DocumentFile, parent: DocumentFile): Boolean {
            return try {
                val name = uniqueName(parent, item.name ?: "Dosya", item.isDirectory)
                if (item.isDirectory) {
                    val target = parent.createDirectory(name) ?: return false
                    item.listFiles().all { child -> copyRecursively(child, target) }
                } else {
                    val mime = ctx.contentResolver.getType(item.uri) ?: "application/octet-stream"
                    val target = parent.createFile(mime, name) ?: return false
                    val input = ctx.contentResolver.openInputStream(item.uri) ?: return false
                    val output = ctx.contentResolver.openOutputStream(target.uri) ?: return false
                    input.use { sourceStream -> output.use { targetStream -> sourceStream.copyTo(targetStream) } }
                    true
                }
            } catch (_: Exception) { false }
        }
        if (!destination.isDirectory || !destination.canWrite() || source.uri == destination.uri) return false
        val success = copyRecursively(source, destination)
        if (success && move) source.delete()
        return success
    }

    val accessLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasAllFilesAccess = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
        if (hasAllFilesAccess) {
            root = internalStorage
            current = internalStorage
            showInstalledApps = false
            showSearch = false
            query = ""
            refresh()
        } else {
            android.widget.Toast.makeText(
                ctx,
                "Tüm dosyalara erişim izni verilmedi. Ayarlarda bu uygulama için izni etkinleştirin.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    fun openInternalStorage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val appSettings = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}")
            )
            val generalSettings = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            try {
                accessLauncher.launch(appSettings)
            } catch (_: Exception) {
                try {
                    accessLauncher.launch(generalSettings)
                } catch (_: Exception) {
                    android.widget.Toast.makeText(
                        ctx,
                        "Tüm dosyalara erişim ayarı açılamadı. Ayarlar > Uygulamalar > Özel uygulama erişimi > Tüm dosyalara erişim bölümünden uygulamaya izin verin.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            hasAllFilesAccess = true
            root = internalStorage
            current = internalStorage
            showInstalledApps = false
            showSearch = false
            query = ""
            refresh()
        }
    }

    val externalPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            if (isPrimaryStorageTree(uri)) {
                root = internalStorage
                current = internalStorage
                prefs.edit().remove("uri").putBoolean("external_storage_permission", false).apply()
                android.widget.Toast.makeText(
                    ctx,
                    "Dahili depolama doğrudan açılır. SD kart veya USB depolama seçin.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            } else {
                val grantFlags = (result.data?.flags ?: 0) and
                    (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                val permissionGranted = runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, grantFlags)
                    ctx.contentResolver.persistedUriPermissions.any {
                        it.uri == uri && it.isReadPermission && it.isWritePermission
                    }
                }.getOrDefault(false)
                prefs.edit()
                    .putString("uri", uri.toString())
                    .putBoolean("external_storage_permission", permissionGranted)
                    .apply()
                val externalRoot = DocumentFile.fromTreeUri(ctx, uri)
                if (externalRoot != null) {
                    root = externalRoot
                    current = externalRoot
                    showInstalledApps = false
                    showSearch = false
                    query = ""
                    refresh()
                }
                if (!permissionGranted) {
                    android.widget.Toast.makeText(
                        ctx,
                        "Harici depolama için kalıcı erişim izni doğrulanamadı.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun openExternalStoragePicker() {
        // Use the standard Storage Access Framework picker. Some device-specific
        // StorageVolume intents open a USB volume but return an unusable tree root.
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        externalPickerLauncher.launch(intent)
    }

    val apkBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val app = backupApp
        if (uri != null && app != null) {
            val copied = runCatching {
                val source = File(app.sourceDir)
                val output = ctx.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Hedef dosya açılamadı")
                source.inputStream().use { input ->
                    output.use { out -> input.copyTo(out) }
                }
            }.isSuccess
            android.widget.Toast.makeText(
                ctx,
                if (copied) "APK yedeklendi" else "APK yedeklenemedi",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        backupApp = null
    }

    var lastBackPressTime by remember { mutableLongStateOf(0L) }

    BackHandler {
        when {
            selectedApp != null -> selectedApp = null
            showDestinationPicker -> {
                showDestinationPicker = false
                transferMode = null
            }
            selectedFiles.isNotEmpty() -> selectedFiles = emptySet()
            showFileActions -> showFileActions = false
            showFileMenu -> showFileMenu = false
            dialog -> dialog = false
            showInstalledApps -> {
                showInstalledApps = false
                current = null
                query = ""
                showSearch = false
            }
            current != null &&
                current?.uri != root?.uri &&
                current?.uri != internalStorage.uri -> {
                current = current?.parentFile ?: root
                query = ""
                showSearch = false
            }
            current != null -> {
                current = null
                query = ""
                showSearch = false
            }
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressTime < 2000L) {
                    (ctx as? ComponentActivity)?.finish()
                } else {
                    lastBackPressTime = now
                    android.widget.Toast.makeText(
                        ctx,
                        "Çıkmak için geri tuşuna tekrar basın",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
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
                            if (current != null && !showInstalledApps) {
                                IconButton(onClick = {
                                    showSearch = !showSearch
                                    query = ""
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "Ara")
                                }
                            }
                            if (current != null || showInstalledApps) {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.Default.Sort, contentDescription = "Sıralama")
                                }
                                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                    val options = if (showInstalledApps) listOf(
                                        "name" to "Ada göre",
                                        "install" to "Yükleme tarihine göre",
                                        "update" to "Güncelleme tarihine göre",
                                        "package" to "Paket adına göre"
                                    ) else listOf(
                                        "name" to "Ada göre",
                                        "modified" to "Değiştirme tarihine göre",
                                        "size" to "Boyuta göre",
                                        "type" to "Dosya türüne göre"
                                    )
                                    options.forEach { (key, label) ->
                                        DropdownMenuItem(
                                            text = { Text((if ((if (showInstalledApps) appSort else fileSort) == key) "✓ " else "") + label) },
                                            onClick = {
                                                if (showInstalledApps) appSort = key else fileSort = key
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(if (sortAscending) "Artan sıralama" else "Azalan sıralama") },
                                        onClick = { sortAscending = !sortAscending; showSortMenu = false }
                                    )
                                }
                            }
                            IconButton(onClick = { openExternalStoragePicker() }) {
                                Icon(Icons.Default.Usb, contentDescription = "SD kart veya USB depolama seç")
                            }
                        }
                    )
                    TabRow(selectedTabIndex = pagerState.currentPage) {
                        Tab(
                            selected = pagerState.currentPage == 0,
                            onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                            icon = { Icon(Icons.Default.Home, contentDescription = null) }
                        )
                        Tab(
                            selected = pagerState.currentPage == 1,
                            onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                            icon = { Icon(Icons.Default.Folder, contentDescription = null) }
                        )
                    }
                }
            },
            floatingActionButton = {
                if (current != null && !showInstalledApps) {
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
                if (current == null && !showInstalledApps) {
                    val storageRoot = Environment.getExternalStorageDirectory()
                    val totalBytes = storageRoot.totalSpace.coerceAtLeast(1L)
                    val freeBytes = storageRoot.freeSpace.coerceAtLeast(0L)
                    val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
                    val usedFraction = (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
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
                                Text(
                                    if (hasAllFilesAccess) "Tüm dosyalara erişim izni etkin"
                                    else "Tüm klasörleri ve dosyaları görebilmek için izin yöneticisinden kalıcı erişim izni verin.",
                                    color = Color(0xFFCBD5E1),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Button(
                                    onClick = { openInternalStorage() },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF172554))
                                ) {
                                    Text(
                                        if (hasAllFilesAccess) "Dosyalara göz at"
                                        else "Tüm dosyalara erişim izni ver"
                                    , fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { openExternalStoragePicker() },
                            colors = CardDefaults.cardColors(containerColor = Color.White)
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Usb, contentDescription = null, tint = Blue, modifier = Modifier.size(30.dp))
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("SD kart / USB OTG", fontWeight = FontWeight.SemiBold)
                                    Text("Harici depolamayı bağla ve kalıcı erişim izni ver", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null)
                            }
                        }
                        Text("Hızlı erişim", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                val pm = ctx.packageManager
                                installedApps = runCatching { pm.getInstalledApplications(PackageManager.MATCH_ALL or PackageManager.GET_META_DATA) }.getOrDefault(emptyList())
                                appCategory = 0
                                current = null
                                showSearch = false
                                query = ""
                                showInstalledApps = true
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
                                }.let { filtered ->
                                    val sorted = when (appSort) {
                                        "install" -> filtered.sortedBy { app ->
                                            runCatching { ctx.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime }.getOrDefault(0L)
                                        }
                                        "update" -> filtered.sortedBy { app ->
                                            runCatching { ctx.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime }.getOrDefault(0L)
                                        }
                                        "package" -> filtered.sortedBy { it.packageName.lowercase() }
                                        else -> filtered.sortedBy { it.loadLabel(ctx.packageManager).toString().lowercase() }
                                    }
                                    if (sortAscending) sorted else sorted.reversed()
                                }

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
                                                Image(
                                                    bitmap = remember(app.packageName) {
                                                        appIconBitmap(app, ctx.packageManager).asImageBitmap()
                                                    },
                                                    contentDescription = app.loadLabel(ctx.packageManager).toString(),
                                                    modifier = Modifier.size(48.dp)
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
                                    OutlinedButton(onClick = { openExternalStoragePicker() }) {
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
                                if (selectedFiles.isNotEmpty()) {
                                    Text("${selectedFiles.size} seçildi", fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { selectedFiles = files.map { it.uri.toString() }.toSet() }) { Text("Tümünü seç") }
                                    IconButton(onClick = {
                                        pendingTransferItems = files.filter { it.uri.toString() in selectedFiles }
                                        pendingTransferMode = "copy"
                                        selectedFiles = emptySet()
                                        android.widget.Toast.makeText(ctx, "Seçilenler kopyalandı. Hedef klasörde Yapıştır'a basın.", android.widget.Toast.LENGTH_SHORT).show()
                                    }) { Icon(Icons.Default.ContentCopy, contentDescription = "Seçilenleri kopyala") }
                                    IconButton(onClick = {
                                        pendingTransferItems = files.filter { it.uri.toString() in selectedFiles }
                                        pendingTransferMode = "cut"
                                        selectedFiles = emptySet()
                                        android.widget.Toast.makeText(ctx, "Seçilenler kesildi. Hedef klasörde Yapıştır'a basın.", android.widget.Toast.LENGTH_SHORT).show()
                                    }) { Icon(Icons.Default.ContentCut, contentDescription = "Seçilenleri kes") }
                                    IconButton(onClick = { showBulkDeleteConfirm = true }) { Icon(Icons.Default.Delete, contentDescription = "Seçilenleri sil", tint = MaterialTheme.colorScheme.error) }
                                    IconButton(onClick = { selectedFiles = emptySet() }) { Icon(Icons.Default.Close, contentDescription = "Seçimi iptal et") }
                                } else {
                                    Text(current?.name ?: "Dahili Depolama", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                }
                                if (pendingTransferFile != null || pendingTransferItems.isNotEmpty()) {
                                    TextButton(onClick = {
                                        val sources = pendingTransferItems.ifEmpty { listOfNotNull(pendingTransferFile) }
                                        val mode = pendingTransferMode
                                        val destination = current
                                        val success = sources.isNotEmpty() && mode != null && destination != null &&
                                            sources.all { performTransfer(it, destination, mode == "cut") }
                                        if (success) {
                                            pendingTransferFile = null
                                            pendingTransferItems = emptyList()
                                            pendingTransferMode = null
                                            refresh()
                                            android.widget.Toast.makeText(ctx, "İşlem tamamlandı", android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(ctx, "Yapıştırma başarısız. Hedef klasör yazılabilir olmayabilir.", android.widget.Toast.LENGTH_LONG).show()
                                        }
                                    }) {
                                        Icon(Icons.Default.ContentPaste, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Yapıştır")
                                    }
                                }
                                IconButton(onClick = { refresh() }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Yenile")
                                }
                            }

                            val shown = remember(root, query, files, fileSort, sortAscending) {
                                val filtered = if (query.isBlank()) files
                                else root?.let { findFilesRecursively(it, query) } ?: files.filter { item ->
                                    val name = item.name.orEmpty().lowercase()
                                    if (query.contains("|")) query.split("|").any { term -> name.endsWith(term) }
                                    else name.contains(query.lowercase())
                                }
                                val sorted = when (fileSort) {
                                    "modified" -> filtered.sortedBy { it.lastModified() }
                                    "size" -> filtered.sortedBy { it.length() }
                                    "type" -> filtered.sortedBy { it.name.orEmpty().substringAfterLast('.', "").lowercase() }
                                    else -> filtered.sortedBy { it.name.orEmpty().lowercase() }
                                }
                                val directoriesFirst = sorted.sortedBy { if (it.isDirectory) 0 else 1 }
                                if (sortAscending) directoriesFirst else directoriesFirst.asReversed()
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
                                                        if (selectedFiles.isNotEmpty()) {
                                                            selectedFiles = if (f.uri.toString() in selectedFiles) selectedFiles - f.uri.toString() else selectedFiles + f.uri.toString()
                                                        } else if (f.isDirectory) {
                                                            current = f
                                                            showInstalledApps = false
                                                            query = ""
                                                        } else {
                                                            selectedFile = f
                                                            showFileActions = true
                                                        }
                                                    },
                                                    onLongClick = { selectedFiles = setOf(f.uri.toString()) }
                                                )
                                                .padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            FileTypeIcon(f)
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
                                            if (selectedFiles.isNotEmpty()) {
                                                Checkbox(
                                                    checked = f.uri.toString() in selectedFiles,
                                                    onCheckedChange = { checked ->
                                                        selectedFiles = if (checked) {
                                                            selectedFiles + f.uri.toString()
                                                        } else {
                                                            selectedFiles - f.uri.toString()
                                                        }
                                                    }
                                                )
                                            }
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


    if (showBulkDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("Seçilen öğeler silinsin mi?") },
            text = { Text("${selectedFiles.size} dosya/klasör kalıcı olarak silinecek.") },
            confirmButton = {
                TextButton(onClick = {
                    val targets = files.filter { it.uri.toString() in selectedFiles }
                    val deleted = targets.count { it.delete() }
                    selectedFiles = emptySet()
                    showBulkDeleteConfirm = false
                    refresh()
                    android.widget.Toast.makeText(ctx, "$deleted öğe silindi", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Sil", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("İptal") } }
        )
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
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        bitmap = remember(app.packageName) {
                            appIconBitmap(app, pm).asImageBitmap()
                        },
                        contentDescription = label,
                        modifier = Modifier.size(42.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(label)
                }
            },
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
                    OutlinedButton(
                        onClick = {
                            val marketIntent = Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("market://details?id=" + app.packageName)
                            )
                            val opened = runCatching { ctx.startActivity(marketIntent) }.isSuccess
                            if (!opened) {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://play.google.com/store/apps/details?id=" + app.packageName)
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Google Play sayfasını aç") }
                    OutlinedButton(
                        onClick = {
                            backupApp = app
                            val safeName = label.replace(Regex("[^A-Za-z0-9._-]"), "_")
                                .ifBlank { app.packageName }
                            apkBackupLauncher.launch("$safeName.apk")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("APK olarak yedekle") }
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
                                    val ok = performTransfer(source, DocumentFile.fromFile(destinationDir), mode == "move")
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
        val lowerName = file.name.orEmpty().lowercase()
        val extension = lowerName.substringAfterLast('.', "")
        val mime = ctx.contentResolver.getType(file.uri) ?: when (extension) {
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "txt", "log" -> "text/plain"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
        val isApk = extension == "apk"
        val isImage = mime.startsWith("image/") || extension in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
        val isVideo = mime.startsWith("video/") || extension in setOf("mp4", "mkv", "avi", "mov", "3gp")
        val isAudio = mime.startsWith("audio/") || extension in setOf("mp3", "m4a", "wav", "ogg", "flac")
        val isPdf = mime == "application/pdf" || extension == "pdf"
        val isText = mime.startsWith("text/") || extension in setOf("txt", "log", "csv", "json", "xml")
        val apkTempFile = if (isApk) runCatching {
            File(ctx.cacheDir, "apk_preview_${System.currentTimeMillis()}.apk").also { temp ->
                ctx.contentResolver.openInputStream(file.uri)!!.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }.getOrNull() else null
        val apkInfo = apkTempFile?.let { temp ->
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    ctx.packageManager.getPackageArchiveInfo(
                        temp.absolutePath,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    ctx.packageManager.getPackageArchiveInfo(temp.absolutePath, PackageManager.GET_ACTIVITIES)
                }
            }.getOrNull()
        }
        val apkLabel = apkInfo?.applicationInfo?.let { archiveApp ->
            apkTempFile?.let { temp ->
                archiveApp.sourceDir = temp.absolutePath
                archiveApp.publicSourceDir = temp.absolutePath
            }
            runCatching { archiveApp.loadLabel(ctx.packageManager).toString() }.getOrNull()
        }
        val apkPackage = apkInfo?.packageName
        val typeHint = when {
            isApk -> "Android uygulama paketi" + (apkLabel?.let { " • $it" } ?: "")
            isImage -> "Görsel dosyası"
            isVideo -> "Video dosyası"
            isAudio -> "Ses dosyası"
            isPdf -> "PDF belgesi"
            isText -> "Metin dosyası"
            extension == "zip" -> "Sıkıştırılmış ZIP arşivi"
            else -> "Dosya"
        }
        AlertDialog(
            onDismissRequest = { showFileActions = false },
            title = { Text(file.name ?: "Dosya") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(typeHint + " • " + file.length() + " bayt", color = Color.Gray)
                    if (isApk) {
                        Button(
                            onClick = {
                                showFileActions = false
                                if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                Uri.parse("package:${ctx.packageName}")
                                            )
                                        )
                                    }
                                    android.widget.Toast.makeText(
                                        ctx, "Bu uygulama için bilinmeyen uygulama yükleme iznini etkinleştirin.",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                } else {
                                    runCatching {
                                        val installUri = shareableUri(ctx, file.uri)
                                        val installIntent = Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(installUri, "application/vnd.android.package-archive")
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        installIntent.clipData = ClipData.newRawUri(file.name, installUri)
                                        if (installIntent.resolveActivity(ctx.packageManager) == null) {
                                            throw IllegalStateException("Android paket yükleyicisi bulunamadı")
                                        }
                                        ctx.startActivity(installIntent)
                                    }.onFailure {
                                        android.widget.Toast.makeText(ctx, "APK yükleyicisi açılamadı.", android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("APK'yı yükle") }
                        OutlinedButton(
                            onClick = {
                                val searchTerm = apkPackage ?: apkLabel ?: file.name.orEmpty().removeSuffix(".apk")
                                val marketUri = Uri.parse("market://search?q=" + Uri.encode(searchTerm))
                                val opened = runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, marketUri))
                                }.isSuccess
                                if (!opened) {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse("https://play.google.com/store/search?q=" + Uri.encode(searchTerm) + "&c=apps")
                                            )
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Google Play'de ara") }
                    } else {
                        Button(
                            onClick = {
                                showFileActions = false
                                runCatching {
                                    val openUri = shareableUri(ctx, file.uri)
                                    val openIntent = Intent(Intent.ACTION_VIEW)
                                        .setDataAndType(openUri, mime)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    openIntent.clipData = ClipData.newRawUri(file.name, openUri)
                                    if (openIntent.resolveActivity(ctx.packageManager) == null) {
                                        throw IllegalStateException("Bu dosya türünü açabilen yüklü uygulama yok")
                                    }
                                    ctx.startActivity(Intent.createChooser(openIntent, when {
                                        isImage -> "Görseli görüntüle"
                                        isVideo -> "Videoyu oynat"
                                        isAudio -> "Sesi çal"
                                        isPdf -> "PDF belgesini aç"
                                        isText -> "Metni aç"
                                        else -> "Bir uygulamayla aç"
                                    }))
                                }.onFailure {
                                    android.widget.Toast.makeText(ctx, "Bu dosyayı açabilecek bir uygulama bulunamadı.", android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(when {
                                isImage -> "Görseli görüntüle"
                                isVideo -> "Videoyu oynat"
                                isAudio -> "Sesi çal"
                                isPdf -> "PDF'yi aç"
                                isText -> "Metni aç"
                                else -> "Uygun uygulamayla aç"
                            })
                        }
                    }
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
                            pendingTransferFile = file
                            pendingTransferMode = "copy"
                            showFileMenu = false
                            android.widget.Toast.makeText(ctx, "Kopyalandı. Hedef klasöre gidip Yapıştır'a basın.", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Kopyala") }
                    TextButton(
                        onClick = {
                            pendingTransferFile = file
                            pendingTransferMode = "cut"
                            showFileMenu = false
                            android.widget.Toast.makeText(ctx, "Kesildi. Hedef klasöre gidip Yapıştır'a basın.", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Kes") }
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
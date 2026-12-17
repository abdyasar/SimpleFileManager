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

private val Blue = Color(0xFF2563EB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { FileManagerScreen() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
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
    var showSearch by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf(emptyList<ApplicationInfo>()) }
    var appCategory by remember { mutableStateOf(0) }
    var showInstalledApps by remember { mutableStateOf(false) }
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
                    Column(
                        Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            "Hızlı Erişim",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        val homeItems = listOf(
                            Triple(Icons.Default.Folder, "Dahili Depolama", "storage"),
                            Triple(Icons.Default.Download, "İndirilenler", "downloads"),
                            Triple(Icons.Default.Android, "Programlar", "apps")
                        )
                        homeItems.forEach { (icon, label, type) ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    when (type) {
                                        "storage" -> openInternalStorage()
                                        "downloads" -> {
                                            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                                                openInternalStorage()
                                            } else {
                                                root = internalStorage
                                                current = DocumentFile.fromFile(
                                                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                                )
                                                showInstalledApps = false
                                                query = ""
                                                refresh()
                                                scope.launch { pagerState.animateScrollToPage(1) }
                                            }
                                        }
                                        "apps" -> {
                                            // Önce cihazdaki tüm paketleri al; görünürlük kısıtlaması olan
                                            // cihazlarda başlatıcıdaki uygulamaları da listeye ekle.
                                            val pm = ctx.packageManager
                                            val allApps = runCatching {
                                                pm.getInstalledApplications(PackageManager.MATCH_ALL or PackageManager.GET_META_DATA)
                                            }.getOrDefault(emptyList())
                                            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                                            val launcherApps = runCatching {
                                                pm.queryIntentActivities(launcherIntent, 0)
                                                    .mapNotNull { it.activityInfo?.applicationInfo }
                                            }.getOrDefault(emptyList())
                                            installedApps = (allApps + launcherApps)
                                                .distinctBy { it.packageName }
                                            appCategory = 0
                                            showInstalledApps = true
                                            query = ""
                                            scope.launch { pagerState.animateScrollToPage(1) }
                                        }
                                    }
                                }
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(icon, contentDescription = null, tint = Blue)
                                    Spacer(Modifier.width(16.dp))
                                    Text(label, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.weight(1f))
                                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                                }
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
                                    "Telefona Kurulu Uygulamalar",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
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
                                    if (appCategory == 1) isSystem else !isSystem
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
                                                    .clickable {
                                                        val launchIntent = ctx.packageManager
                                                            .getLaunchIntentForPackage(app.packageName)
                                                        if (launchIntent != null) {
                                                            runCatching { ctx.startActivity(launchIntent) }
                                                        }
                                                    }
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

                            val shown = files.filter {
                                it.name.orEmpty().contains(query, true)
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
                                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                if (f.isDirectory) Icons.Default.Folder
                                                else Icons.Default.InsertDriveFile,
                                                contentDescription = null,
                                                tint = Blue,
                                                modifier = Modifier.size(34.dp)
                                            )
                                            Column(
                                                Modifier.weight(1f).clickable {
                                                    if (f.isDirectory) {
                                                        current = f
                                                        showInstalledApps = false
                                                        query = ""
                                                    } else {
                                                        runCatching {
                                                            val mimeType =
                                                                ctx.contentResolver.getType(f.uri) ?: "*/*"
                                                            ctx.startActivity(
                                                                Intent.createChooser(
                                                                    Intent(Intent.ACTION_VIEW)
                                                                        .setDataAndType(f.uri, mimeType)
                                                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                                                    f.name
                                                                )
                                                            )
                                                        }
                                                    }
                                                }.padding(10.dp)
                                            ) {
                                                Text(f.name ?: "Unnamed")
                                                Text(
                                                    if (f.isDirectory) stringResource(R.string.folder)
                                                    else f.length().toString() + " B",
                                                    color = Color.Gray
                                                )
                                            }
                                            var expanded by remember { mutableStateOf(false) }
                                            Box {
                                                IconButton(onClick = { expanded = true }) {
                                                    Icon(Icons.Default.MoreVert, contentDescription = "Diğer")
                                                }
                                                DropdownMenu(
                                                    expanded = expanded,
                                                    onDismissRequest = { expanded = false }
                                                ) {
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.rename)) },
                                                        onClick = {
                                                            expanded = false
                                                            target = f
                                                            newName = f.name.orEmpty()
                                                            dialog = true
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(R.string.delete)) },
                                                        onClick = {
                                                            expanded = false
                                                            f.delete()
                                                            refresh()
                                                        }
                                                    )
                                                }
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

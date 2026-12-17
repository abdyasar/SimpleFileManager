package com.simplefilemanager
import android.content.Intent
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

private val Blue = Color(0xFF2563EB)
class MainActivity : ComponentActivity() { override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { FileManagerScreen() } } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun FileManagerScreen() {
 val ctx = LocalContext.current
 val prefs = remember { ctx.getSharedPreferences("fm", 0) }
 var root by remember { mutableStateOf(prefs.getString("uri", null)?.let(Uri::parse)?.let { DocumentFile.fromTreeUri(ctx, it) }) }
 var current by remember { mutableStateOf(root) }
 var files by remember { mutableStateOf(emptyList<DocumentFile>()) }
 var query by remember { mutableStateOf("") }
 var newName by remember { mutableStateOf("") }
 var dialog by remember { mutableStateOf(false) }
 var target by remember { mutableStateOf<DocumentFile?>(null) }
 var showSearch by remember { mutableStateOf(false) }
 fun refresh() { files = current?.listFiles()?.sortedWith(compareBy<DocumentFile>({ !it.isDirectory }, { it.name.orEmpty().lowercase() })) ?: emptyList() }
 var hasAllFilesAccess by remember { mutableStateOf(Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) }
 val internalStorage = remember { DocumentFile.fromFile(Environment.getExternalStorageDirectory()) }
 val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
  hasAllFilesAccess = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
  if (hasAllFilesAccess) { root = internalStorage; current = internalStorage; refresh() }
 }
 fun openInternalStorage() {
  if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
   accessLauncher.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
  } else { root = internalStorage; current = internalStorage; refresh() }
 }
 val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
  if (uri != null) { runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }; prefs.edit().putString("uri", uri.toString()).apply(); root = DocumentFile.fromTreeUri(ctx, uri); current = root; refresh() }
 }
 LaunchedEffect(current) { refresh() }
 MaterialTheme(colorScheme = lightColorScheme(primary = Blue, background = Color(0xFFF6F8FC))) {
  Scaffold(topBar = { TopAppBar(title = { Text(current?.name ?: stringResource(R.string.app_name), fontWeight = FontWeight.Bold) }, navigationIcon = { if (current != null && current != root) IconButton(onClick = { current = root }) { Icon(Icons.Default.ArrowBack, null) } }, actions = { IconButton(onClick = { showSearch = !showSearch; query = "" }) { Icon(Icons.Default.Search, null) }; IconButton(onClick = { picker.launch(null) }) { Icon(Icons.Default.FolderOpen, null) } }) },
   floatingActionButton = { if (current != null) FloatingActionButton(onClick = { target = null; newName = ""; dialog = true }) { Icon(Icons.Default.CreateNewFolder, null) } },
   bottomBar = { NavigationBar { NavigationBarItem(selected = current == null, onClick = { current = null }, icon = { Icon(Icons.Default.Home, null) }, label = { Text(stringResource(R.string.home)) }); NavigationBarItem(selected = current != null, onClick = { if (root == null) picker.launch(null) else current = root }, icon = { Icon(Icons.Default.Folder, null) }, label = { Text(stringResource(R.string.browse)) }) } }
  ) { pad -> Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) {
   if (showSearch && current != null) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search_hint)) }, singleLine = true)
   if (current == null) {
    Card(colors = CardDefaults.cardColors(containerColor = Blue), modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp)) { Text(stringResource(R.string.storage), color = Color.White, style = MaterialTheme.typography.titleLarge); Text(stringResource(R.string.select_folder_hint), color = Color.White); Spacer(Modifier.height(12.dp)); Button(onClick = { openInternalStorage() }) { Text("Dahili depolamayı aç") }; Spacer(Modifier.height(8.dp)); OutlinedButton(onClick = { picker.launch(null) }) { Text(stringResource(R.string.choose_folder)) }; Spacer(Modifier.height(8.dp)); Text(if (hasAllFilesAccess) "Tüm dosyalara erişim açık" else "Dahili depolamanın tamamı için tüm dosyalara erişim izni gerekir", color = Color.White) } }
    Spacer(Modifier.height(24.dp)); Text(stringResource(R.string.categories), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    listOf(R.string.images, R.string.videos, R.string.audio, R.string.documents, R.string.downloads, R.string.apk).forEach { Text(stringResource(it), Modifier.fillMaxWidth().clickable { picker.launch(null) }.padding(14.dp)) }
   } else {
    val shown = files.filter { it.name.orEmpty().contains(query, true) }
    if (shown.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.empty_folder)) }
    else LazyColumn { items(shown) { f -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
     Icon(if (f.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile, null, tint = Blue, modifier = Modifier.size(34.dp))
     Column(Modifier.weight(1f).clickable { if (f.isDirectory) { current = f } else { runCatching { val mt = ctx.contentResolver.getType(f.uri) ?: "*/*"; ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, mt).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name)) } } }.padding(10.dp)) { Text(f.name ?: "Unnamed"); Text(if (f.isDirectory) stringResource(R.string.folder) else f.length().toString() + " B", color = Color.Gray) }
     var expanded by remember { mutableStateOf(false) }
     Box { IconButton(onClick = { expanded = true }) { Icon(Icons.Default.MoreVert, null) }; DropdownMenu(expanded, { expanded = false }) {
      DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { expanded = false; target = f; newName = f.name.orEmpty(); dialog = true })
      DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { expanded = false; f.delete(); refresh() })
     } }
    }; HorizontalDivider() } }
   }
  } }
 }
 if (dialog) AlertDialog(onDismissRequest = { dialog = false }, title = { Text(if (target == null) stringResource(R.string.create_folder) else stringResource(R.string.rename)) }, text = { OutlinedTextField(newName, { newName = it }, label = { Text(stringResource(R.string.folder_name)) }) }, confirmButton = { TextButton(onClick = { if (newName.isNotBlank()) { if (target == null) current?.createDirectory(newName) else target?.renameTo(newName); refresh() }; dialog = false }) { Text(stringResource(R.string.create)) } }, dismissButton = { TextButton(onClick = { dialog = false }) { Text(stringResource(R.string.cancel)) } })
}
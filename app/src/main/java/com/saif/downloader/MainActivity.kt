package com.saif.downloader

import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import android.widget.Toast
import androidx.compose.material3.Surface
import androidx.activity.compose.BackHandler
import android.os.Bundle
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val browserRequest=registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()){
        val roles=getSystemService(android.app.role.RoleManager::class.java)
        if(roles.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER))Toast.makeText(this,"Velox is your default browser",0).show()
        else Toast.makeText(this,"Default browser unchanged. You can also choose Velox in Default apps.",1).show()
    }
    internal fun chooseBrowser(){
        val roles=getSystemService(android.app.role.RoleManager::class.java)
        val role=android.app.role.RoleManager.ROLE_BROWSER
        if(!roles.isRoleAvailable(role)||roles.isRoleHeld(role))openDefaults(this)
        else runCatching{browserRequest.launch(roles.createRequestRoleIntent(role))}.onFailure{openDefaults(this)}
    }
    private fun offerManager(url:String):Boolean{
        if(validatedUrl(url)==null||!AppSettings(this).flag("externalManager",false))return false
        val view=Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url))
        val chooser=Intent.createChooser(view,"Choose a download app").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(componentName,android.content.ComponentName(this,MainActivity::class.java)))
        return runCatching{startActivity(chooser);true}.getOrDefault(false)
    }
    private val transfersFlow=MutableStateFlow<List<Transfer>>(emptyList())
    private val requests=Channel<Unit>(Channel.CONFLATED)

    private var externalPage by mutableStateOf("")
    private var widgetSearch by mutableStateOf(false)
    private var incoming by mutableStateOf("")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        accept(intent)
        val engine = DownloadEngine(this)
        setContent {
            val settings = remember { AppSettings(this) }
            var theme by remember { mutableStateOf(settings.theme) }
            var page by rememberSaveable { mutableStateOf("Browser") }
            var pendingDownload by rememberSaveable { mutableStateOf("") }
            val browser = remember { BrowserSession(this, settings) }
            var geckoEnabled by remember { mutableStateOf(settings.geckoEnabled) }
            val gecko=remember { lazy { GeckoBrowser(this,settings) } }
            LaunchedEffect(externalPage){
                if(externalPage.isNotBlank()){
                    page="Browser";geckoEnabled=true
                    val b=gecko.value
                    if(b.tabs.count{it.privateMode==b.current.privateMode}<20){
                        b.newTab(externalPage,privateMode=b.current.privateMode)
                        if(socialPage(externalPage))Toast.makeText(this@MainActivity,"Play the post, then tap the download arrow to see available media",1).show()
                    }else android.widget.Toast.makeText(this@MainActivity,"Close a tab before opening another link",1).show()
                    externalPage=""
                }
            }
            LaunchedEffect(widgetSearch){if(widgetSearch){
                page="Browser";geckoEnabled=true
                val b=gecko.value
                if(b.current.url.isNotEmpty()&&b.tabs.count{it.privateMode==b.current.privateMode}<20)b.newTab(privateMode=b.current.privateMode)
                b.focusAddress=true;widgetSearch=false
            }}
            DisposableEffect(Unit){onDispose{if(gecko.isInitialized())gecko.value.close()}}
            val appScope=rememberCoroutineScope()
            fun queue(link:String,title:String?=null,request:MediaRequestContext=MediaRequestContext(),direct:MediaLinkResult?=null){
                if(title==null&&direct?.playerFile!=true&&mediaSuffix(link)!="m3u8"&&offerManager(link))return
                appScope.launch {
                    try {withContext(Dispatchers.IO){if(direct?.playerFile==true)engine.enqueuePlayer(direct)else if(title!=null)engine.enqueueStream(link,title,request)else engine.enqueue(link,direct?.request?:request,direct?.title,direct?.mime)}; requests.trySend(Unit);page="Downloads"}
                    catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;Toast.makeText(this@MainActivity,e.message?:"Download could not start",Toast.LENGTH_LONG).show()}
                }
            }
            DisposableEffect(browser) { onDispose { browser.close() } }
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    FilterProfile.entries.forEach { profile ->
                        if(!settings.adBlock||!settings.filterEnabled(profile))return@forEach
                        val count=AdBlock.load(this@MainActivity,profile)
                        if(settings.adBlock&&settings.filterEnabled(profile)&&count==0)
                            runCatching{AdBlock.refresh(this@MainActivity,profile)}
                    }
                }
            }
            LaunchedEffect(engine){
                if(!settings.flag("indexedAttachments21",false)){
                    withContext(Dispatchers.IO){
                        runCatching{engine.restoreSavedFiles()}.onSuccess{settings.setFlag("indexedAttachments21",true)}
                    }
                    requests.trySend(Unit)
                }
            }
            LaunchedEffect(engine){
                this@MainActivity.repeatOnLifecycle(Lifecycle.State.STARTED){
                    while(true){
                        val snapshot=withContext(Dispatchers.IO){runCatching{engine.list()}.getOrNull()}
                        if(snapshot!=null)transfersFlow.value=snapshot
                        if(snapshot!=null&&snapshot.none{it.active&&!it.pausedStream})requests.receive()
                        else withTimeoutOrNull(1000L){requests.receive()}
                    }
                }
            }
            LaunchedEffect(engine){
                transfersFlow.collect{entries->
                    for(entry in entries){
                        if(!entry.complete)continue
                        if(!settings.markHandled(entry.id))continue
                        if(settings.completionSound)runCatching{
                            android.media.RingtoneManager.getRingtone(this@MainActivity,android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION))?.play()
                        }
                        if(settings.completionVibration)runCatching{
                            @Suppress("DEPRECATION")
                            val vibrator=getSystemService(android.os.Vibrator::class.java)
                            vibrator?.vibrate(android.os.VibrationEffect.createOneShot(180,android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                        }
                        val format=if(entry.stream)"m3u8"else mediaSuffix(entry.url).ifBlank{mediaSuffix(entry.name)}
                        if(settings.autoConvert(format)&&entry.mime!="video/mp4"){
                            val uri=engine.localUri(entry.id)?:continue
                            Toast.makeText(this@MainActivity,"Converting to MP4…",Toast.LENGTH_SHORT).show()
                            try{autoExportMp4(this@MainActivity,uri);Toast.makeText(this@MainActivity,"Converted MP4 saved",Toast.LENGTH_LONG).show()}
                            catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;Toast.makeText(this@MainActivity,"MP4 conversion failed; original kept",Toast.LENGTH_LONG).show()}
                        }
                    }
                }
            }
            val dark = when(theme) { "Light" -> false; "Dark" -> true; else -> isSystemInDarkTheme() }
            LaunchedEffect(incoming) {
                if(incoming.isNotBlank()){
                    if(socialPage(incoming))externalPage=incoming
                    else {pendingDownload=incoming;page="Downloads"}
                    incoming=""
                }
            }
            SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme(
                background=Color(0xFF1C1B22),onBackground=Color(0xFFF5F3FF),
                surface=Color(0xFF302F36),onSurface=Color(0xFFF5F3FF),
                surfaceVariant=Color(0xFF393840),onSurfaceVariant=Color(0xFFCBC8D3),
                primary=Color(0xFFC5B4FF),onPrimary=Color(0xFF31166C),
                primaryContainer=Color(0xFF583CA1),onPrimaryContainer=Color(0xFFF5F3FF),
                secondaryContainer=Color(0xFF42365C),onSecondaryContainer=Color(0xFFF5F3FF),
                outline=Color(0xFF687589),outlineVariant=Color(0xFF3C4654),
                surfaceContainer=Color(0xFF232228),surfaceContainerHigh=Color(0xFF302F36))
                else lightColorScheme(
                background=Color(0xFFF8F7FC),onBackground=Color(0xFF17142C),
                surface=Color(0xFFFFFFFF),onSurface=Color(0xFF17142C),
                surfaceVariant=Color(0xFFEFEDF6),onSurfaceVariant=Color(0xFF625F6E),
                primary=Color(0xFF7044D6),onPrimary=Color.White,
                primaryContainer=Color(0xFFE6DCFF),onPrimaryContainer=Color(0xFF17142C),
                secondaryContainer=Color(0xFFE9E2F8),onSecondaryContainer=Color(0xFF17142C),
                outline=Color(0xFF738194),outlineVariant=Color(0xFFC8D0D8),
                surfaceContainer=Color(0xFFF5F3FB),surfaceContainerHigh=Color(0xFFF8F7FC))) {
                GlassScene(dark,settings) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                        if(page=="Downloads"||page=="Files")Row(Modifier.fillMaxWidth().height(60.dp),verticalAlignment=Alignment.CenterVertically){
                            IconButton(onClick={page="Browser"}){Icon(Icons.Default.ArrowBack,"Back")}
                            Text(page,Modifier.weight(1f).padding(start=12.dp),style=MaterialTheme.typography.headlineSmall)
                            IconButton(onClick={page=if(page=="Files")"Downloads" else "Files"}){Icon(Icons.Default.List,"Switch files and downloads")}
                            IconButton(onClick={gecko.value.startSection="Download Settings";page="Settings"}){Icon(Icons.Default.Settings,"Download settings")}
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when(page) {
                                "Browser" -> if(geckoEnabled)GeckoBrowserPanel(gecko.value,settings,onPage={page=it},onQuit={browser.clearSites();gecko.value.clearSites();finishAndRemoveTask()},onSettings={page="Settings"},onLegacy={settings.geckoEnabled=false;geckoEnabled=false},onVerifiedDownload={media->queue(media.transferUrl(),direct=media)},onStream={link,title,request->queue(link,title,request)})else BrowserPanel(browser,onDownloads={page="Downloads"},onDownload={queue(it)},onStream={link,title,request->queue(link,title,request)},onSettings={page="Settings"},onVerifiedDownload={media->queue(media.transferUrl(),direct=media)})
                                "Downloads" -> Box(Modifier.padding(horizontal=12.dp)){Downloads(engine,pendingDownload,{pendingDownload=""},false)}
                                "Files" -> Box(Modifier.padding(horizontal=12.dp)){Downloads(engine,"",{},true)}
                                else -> BrowserPreferences(settings,theme,gecko.value,{page="Browser"}, {browser.clearSites();gecko.value.clearSites()}){section->
                                    SettingsPanel(section,settings,theme,onTheme={theme=it;settings.theme=it},onClearSites={browser.clearSites();if(gecko.isInitialized())gecko.value.clearSites()},onRestoreTabs={browser.persistTabs();if(gecko.isInitialized())gecko.value.persist()},onBrowserEngine={geckoEnabled=it},onClearCookies={if(gecko.isInitialized())gecko.value.clearCookies()},onCookieChange={if(gecko.isInitialized())gecko.value.applyCookies()})}
                            }
                        }
                    }
                }
            }
            BackHandler(page=="Downloads"||page=="Files") { page="Browser" }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); accept(intent) }

    private fun accept(intent: Intent?) {
        if(intent?.action==Intent.ACTION_VIEW){
            externalPage=validatedUrl(intent.dataString.orEmpty()).orEmpty()
            intent.action=null
        }
        if(intent?.action==Intent.ACTION_SEARCH){widgetSearch=true;intent.action=null}
        if (intent?.action == Intent.ACTION_SEND) {
            intent.action=null
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            incoming = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(text)?.value?.trimEnd('.',',',')') ?: text
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Downloads(engine: DownloadEngine, shared: String, consumed: () -> Unit, filesOnly: Boolean) {
        val settings=remember{AppSettings(this@MainActivity)}
        var showNew by rememberSaveable{mutableStateOf(false)}
        var url by rememberSaveable { mutableStateOf("") }
        var statusFilter by rememberSaveable { mutableStateOf(if(filesOnly) "Completed" else "All") }
        var kindFilter by rememberSaveable { mutableStateOf("All types") }
        val transfers by transfersFlow.collectAsState()
        var deleting by remember { mutableStateOf<Transfer?>(null) }
        var submitting by remember { mutableStateOf(false) }
        var converter by remember { mutableStateOf(false) }
        var convertUri by remember { mutableStateOf<android.net.Uri?>(null) }
        val snack = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        val clipboard = LocalClipboardManager.current

        fun refresh(){requests.trySend(Unit)}
        var scanning by remember{mutableStateOf(false)}
        fun restoreFiles(){
            if(scanning)return
            scanning=true
            scope.launch{
                val message=try{
                    val count=withContext(Dispatchers.IO){engine.restoreSavedFiles()}
                    refresh()
                    if(count==0)"No additional completed files found in Downloads/Velox" else "Found $count saved files. See Files."
                }catch(e:Exception){
                    if(e is kotlinx.coroutines.CancellationException)throw e
                    "Could not check Downloads/Velox. Open Device downloads."
                }finally{scanning=false}
                snack.showSnackbar(message)
            }
        }
        LaunchedEffect(engine,filesOnly){refresh()}
        LaunchedEffect(shared) { if (shared.isNotBlank()) { url = shared;showNew=true; consumed() } }
        fun download(value: String, clear: Boolean = false, streamTitle:String?=null) {
            if (submitting) return
            if(socialPage(value.trim())){
                externalPage=value.trim();url="";showNew=false;return
            }
            if(streamTitle==null&&mediaSuffix(value)!="m3u8"&&offerManager(value))return
            submitting = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { if(streamTitle!=null)engine.enqueueStream(value,streamTitle)else engine.enqueue(value) }
                    if (clear){url="";showNew=false}
                    refresh()
                    snack.showSnackbar("Download queued")
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    snack.showSnackbar(e.message ?: "Could not start download")
                } finally { submitting = false }
            }
        }
        var removed by remember{mutableIntStateOf(0)}
        val hidden=remember(removed,transfers){transfers.filter{settings.flag("hidden_"+it.id,false)}.map{it.id}.toSet()}
        fun forget(entry:Transfer){
            settings.setFlag("hidden_"+entry.id,true);removed++;deleting=null
        }
        val filtered = transfers.filter { entry ->
            (!filesOnly || entry.complete) && (filesOnly||entry.id !in hidden&&(settings.downloadHistory||entry.active||entry.failed)) && (when (statusFilter) {
                "Active" -> entry.active
                "Completed" -> entry.complete
                "Failed" -> entry.failed
                else -> true
            }) && (kindFilter == "All types" || kindFilter == entry.kind.label)
        }

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0,0,0,0),
            snackbarHost = { SnackbarHost(snack) }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 2.dp)) {
                if(!filesOnly&&showNew) GlassPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("New download", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true,
                            label = { Text("File, media or social post URL") },
                            modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { url = clipboard.getText()?.text.orEmpty() }) { Text("Paste link") }
                            Button(onClick = { download(url, true) }, enabled = !submitting && url.isNotBlank(),
                                modifier = Modifier.weight(1f)) { Text(if(socialPage(url.trim()))"Find media" else "Download") }
                        }
                    }
                }
                if(!filesOnly)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton(onClick={showNew=!showNew}){Text(if(showNew)"Close" else "＋  New download")}
                    TextButton(onClick={runCatching{startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS))}.onFailure{Toast.makeText(this@MainActivity,"Open Downloads in Files",0).show()}}){Text("Device downloads")}
                }
                if(filesOnly)TextButton(onClick={restoreFiles()},enabled=!scanning){
                    Text(if(scanning)"Checking Downloads/Velox…" else "Find saved files in Downloads/Velox")
                }
                if(filesOnly||transfers.isNotEmpty()){
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if(filesOnly) "Saved files" else "Transfers", style = MaterialTheme.typography.titleLarge)
                    if(filesOnly)TextButton(onClick={convertUri=null;converter=true}){Text("Convert to MP4")} else Text("${transfers.count { it.active }} active", style = MaterialTheme.typography.labelLarge)
                }
                if(!filesOnly) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("All", "Active", "Completed", "Failed")) { name ->
                        FilterChip(selected = statusFilter == name, onClick = { statusFilter = name }, label = { Text(name) })
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("All types") + MediaKind.entries.map { it.label }) { name ->
                        FilterChip(selected = kindFilter == name, onClick = { kindFilter = name }, label = { Text(name) })
                    }
                }
                }
                if (filtered.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown,null,Modifier.size(82.dp),tint=MaterialTheme.colorScheme.primary)
                            Text(if(transfers.isEmpty())"No downloads yet" else "No matching downloads", style = MaterialTheme.typography.titleMedium)
                            if (transfers.isEmpty() && !filesOnly) Text("Your Velox transfers will appear here.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(filtered, key = { it.id }) { entry ->
                            GlassPanel(Modifier.fillMaxWidth(),22) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if(entry.complete&&entry.kind==MediaKind.VIDEO)LocalVideo(entry,engine)
                                    Text(if(settings.downloadDetails)"${entry.kind.label} · ${entry.label}" else entry.label, style = MaterialTheme.typography.labelMedium)
                                    if (entry.active && !entry.pausedStream) {
                                        val progress = entry.progress
                                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                    }
                                    val size = Formatter.formatShortFileSize(this@MainActivity, entry.bytes.coerceAtLeast(0))
                                    if(settings.downloadDetails)Text(if (entry.total > 0) "$size / ${Formatter.formatShortFileSize(this@MainActivity, entry.total)}" else size,
                                        style = MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (entry.complete) TextButton(onClick = {
                                            try { engine.open(entry.id) } catch (_: Exception) {
                                                scope.launch { snack.showSnackbar("No compatible app or file unavailable") }
                                            }
                                        }) { Text("Open") }
                                        if(entry.complete&&entry.kind.label=="Video")TextButton(onClick={convertUri=engine.localUri(entry.id);converter=true}){Text("Convert")}
                                        if(entry.stream && (entry.pausedStream || entry.status==android.app.DownloadManager.STATUS_RUNNING)){
                                            TextButton(onClick={
                                                scope.launch{
                                                    try{
                                                        withContext(Dispatchers.IO){
                                                            if(entry.pausedStream)engine.resumeStream(entry.id)else engine.pauseStream(entry.id)
                                                        }
                                                        refresh()
                                                    }catch(e:Exception){
                                                        if(e is kotlinx.coroutines.CancellationException)throw e
                                                        snack.showSnackbar(e.message?:"Transfer could not be changed")
                                                    }
                                                }
                                            }){Text(if(entry.pausedStream)"Resume" else "Pause")}
                                        }
                                        if(entry.failed&&entry.url.isBlank())Text("Reopen the website link to retry",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                                        if (entry.failed&&entry.url.isNotBlank()) TextButton(enabled = !submitting, onClick = { download(entry.url,streamTitle=if(entry.stream)entry.name else null) }) { Text("Retry") }
                                        TextButton(onClick = {
                                            if(!filesOnly&&entry.complete&&settings.choice("removal","Ask each time")=="Remove from history")forget(entry)
                                            else deleting=entry
                                        }) { Text(if(entry.active)"Cancel" else if(!filesOnly&&entry.complete)"Remove" else "Delete") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if(converter) Mp4Converter(convertUri){converter=false;convertUri=null}
        deleting?.let { entry ->
            AlertDialog(onDismissRequest = { deleting = null },
                title = { Text(if (entry.active) "Cancel download?" else "Delete download?") },
                text = { Column{
                    Text("Delete removes the file from your device.")
                    if(entry.complete&&!filesOnly&&settings.choice("removal","Ask each time")=="Ask each time"){
                        TextButton(onClick={forget(entry)}){Text("Remove from history only")}
                    }
                } },
                confirmButton = { TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        try { withContext(Dispatchers.IO) { engine.remove(entry.id) }; refresh() }
                        catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            snack.showSnackbar("Could not remove download")
                        }
                    }
                }) { Text(if(entry.active)"Cancel download" else "Delete file") } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } })
        }
    }
}

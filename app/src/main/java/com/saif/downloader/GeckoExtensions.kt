package com.saif.downloader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.mozilla.geckoview.*
import android.app.AlertDialog
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import coil.imageLoader

private val addonArt=java.util.concurrent.ConcurrentHashMap<String,String>()

private val installedArt=android.util.LruCache<String,android.graphics.Bitmap>(32)
private fun WebExtension.artKey()=id+"@"+metaData?.version
internal fun warmInstalled(ext:WebExtension,ready:(android.graphics.Bitmap)->Unit={}){
    val key=ext.artKey()
    installedArt.get(key)?.let{ready(it);return}
    ext.metaData?.icon?.getBitmap(96)?.accept({image->
        if(image!=null){installedArt.put(key,image);ready(image)}
    },{})
}
private fun artwork(context:android.content.Context,slug:String):String?{
    val cache=context.getSharedPreferences("addon_art",0)
    addonArt[slug]?.let{return it}
    val old=cache.getString(slug,null)
    if(old!=null && System.currentTimeMillis()-cache.getLong("time_$slug",0)<604800000L){
        addonArt[slug]=old
        return old
    }
    return runCatching{
        val connection=java.net.URL("https://addons.mozilla.org/api/v5/addons/addon/$slug/").openConnection()
        connection.connectTimeout=5000
        connection.readTimeout=5000
        val json=connection.getInputStream().bufferedReader().use{it.readText()}
        org.json.JSONObject(json).optString("icon_url").takeIf{it.startsWith("https://")}?.also{
            addonArt[slug]=it
            cache.edit().putString(slug,it).putLong("time_$slug",System.currentTimeMillis()).apply()
        }
    }.getOrNull()?:old
}
internal fun warmIcons(context:android.content.Context,scope:kotlinx.coroutines.CoroutineScope){
    fun warm(url:String){context.imageLoader.enqueue(coil.request.ImageRequest.Builder(context).data(url).size(128).build())}
    scope.launch{
        kotlinx.coroutines.delay(500)
        searchEngines.filterKeys{it!="Google"}.values.forEach{warm(providerArt(android.net.Uri.parse(it).host))}
    }
}

@Composable
internal fun AddonIcon(extension:WebExtension?,slug:String?=null,iconUrl:String?=null){
    val context=LocalContext.current.applicationContext
    var bitmap by remember(extension){mutableStateOf(extension?.let{installedArt.get(it.artKey())})}
    val size=Modifier.size(32.dp)
    LaunchedEffect(extension){
        if(extension!=null && bitmap==null)warmInstalled(extension){bitmap=it}
    }
    val url by produceState<String?>(iconUrl?:slug?.let{addonArt[it]},slug,iconUrl){
        if(iconUrl!=null){value=iconUrl;return@produceState}
        if(slug!=null && extension==null)value=withContext(Dispatchers.IO){artwork(context,slug)}
    }
    val image=bitmap
    when{
        image!=null->androidx.compose.foundation.Image(image.asImageBitmap(),null,size)
        url!=null->coil.compose.SubcomposeAsyncImage(model=url,contentDescription=null,modifier=size,
            loading={Icon(Icons.Default.Settings,null)},error={Icon(Icons.Default.Settings,null)})
        else->Icon(Icons.Default.Settings,null,size)
    }
    Spacer(Modifier.width(12.dp))
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeckoExtensions(browser:GeckoBrowser,initial:String="",onClose:()->Unit){
    val controller=browser.controller
    val context=LocalContext.current
    var installed by remember{mutableStateOf(browser.addons.installedList)}
    var status by remember{mutableStateOf("Loading installed extensions…")}
    var busy by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    var section by remember{mutableStateOf(if(browser.manageId.isBlank())"Explore" else "Installed")}
    fun refresh(note:String=""){
        controller.list().accept({list->
            installed=list.orEmpty().filter{it.id!="media-bridge@android-downloader.local"}
            browser.addons.update(installed)
            busy=false;status=note
        },{error->busy=false;status=error?.message?:"Could not list extensions"})
    }
    fun install(url:String,temp:java.io.File?=null){
        busy=true;status="Checking signed extension…"
        try{
            controller.install(url,WebExtensionController.INSTALLATION_METHOD_MANAGER).accept({ext->
                temp?.delete();refresh("Installed "+(ext?.metaData?.name?:"extension"))
            },{error->temp?.delete();busy=false;status="Installation failed. "+(error?.message?:"Check compatibility and signing.")})
        }catch(_:Exception){temp?.delete();busy=false;status="Cannot open this extension."}
    }
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&!busy){
            busy=true;status="Reading extension…"
            scope.launch{
                var temp:java.io.File?=null
                try{
                    require(uri.scheme=="content")
                    withContext(Dispatchers.IO){
                        val output=java.io.File.createTempFile("velox-import-",".xpi",context.cacheDir)
                        temp=output
                        requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                            output.outputStream().use{out->
                                val buf=ByteArray(32768)
                                var total=0L
                                while(true){
                                    val n=input.read(buf)
                                    if(n<0)break
                                    total+=n
                                    require(total<=64L*1024*1024)
                                    out.write(buf,0,n)
                                }
                            }
                        }
                        java.util.zip.ZipFile(output).use{require(it.getEntry("manifest.json")!=null)}
                    }
                    val file=requireNotNull(temp)
                    install(android.net.Uri.fromFile(file).toString(),file)
                    temp=null
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(_:Exception){busy=false;status="Select a valid signed XPI up to 64 MiB."}
                finally{temp?.delete()}
            }
        }
    }
    fun permissionDialog(name:String,permissions:Array<out String>,origins:Array<out String>,data:Array<out String>,answer:(Boolean)->Unit){
        val description=(permissions.toList()+origins.toList()+data.map{"Data: "+it}).joinToString("\n").ifBlank{"No additional permissions listed"}
        AlertDialog.Builder(context).setTitle("Allow "+name+"?").setMessage(description).setPositiveButton("Allow"){_,_->answer(true)}
            .setNegativeButton("Deny"){_,_->answer(false)}.setOnCancelListener{answer(false)}.show()
    }
    DisposableEffect(controller){
        controller.setPromptDelegate(object:WebExtensionController.PromptDelegate{
            override fun onInstallPromptRequest(extension:WebExtension,permissions:Array<out String>,origins:Array<out String>,dataCollectionPermissions:Array<out String>):GeckoResult<WebExtension.PermissionPromptResponse>{
                val result=GeckoResult<WebExtension.PermissionPromptResponse>()
                permissionDialog(extension.metaData?.name?:extension.id,permissions,origins,dataCollectionPermissions){allowed->result.complete(WebExtension.PermissionPromptResponse(allowed,false,false))}
                return result
            }
            override fun onOptionalPrompt(extension:WebExtension,permissions:Array<out String>,origins:Array<out String>,dataCollectionPermissions:Array<out String>):GeckoResult<AllowOrDeny>{
                val result=GeckoResult<AllowOrDeny>()
                permissionDialog(extension.metaData?.name?:extension.id,permissions,origins,dataCollectionPermissions){allowed->result.complete(if(allowed)AllowOrDeny.ALLOW else AllowOrDeny.DENY)}
                return result
            }
            override fun onUpdatePrompt(extension:WebExtension,newPermissions:Array<out String>,newOrigins:Array<out String>,newDataCollectionPermissions:Array<out String>):GeckoResult<AllowOrDeny>{
                val result=GeckoResult<AllowOrDeny>()
                permissionDialog(extension.metaData?.name?:extension.id,newPermissions,newOrigins,newDataCollectionPermissions){allowed->result.complete(if(allowed)AllowOrDeny.ALLOW else AllowOrDeny.DENY)}
                return result
            }
        })
        busy=true;refresh()
        onDispose{controller.setPromptDelegate(null)}
    }
    fun back(){if(browser.manageId.isNotBlank())browser.manageId="" else onClose()}
    androidx.activity.compose.BackHandler{if(!busy)back()}
    Surface(Modifier.fillMaxSize(),color=if(LocalPlane.current!=null)androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.background){
        Column{
        Row(Modifier.fillMaxWidth().height(60.dp),verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={back()},enabled=!busy){Icon(Icons.Default.ArrowBack,"Back")}
            coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(32.dp))
            Text(installed.firstOrNull{it.id==browser.manageId}?.metaData?.name?:"Velox Extensions",Modifier.weight(1f).padding(horizontal=10.dp),maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.titleLarge)
        }
        if(browser.manageId.isBlank()){
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("Explore","Velox Picks","Installed","Import").forEach{tab->
                    FilterChip(selected=section==tab,onClick={section=tab;status=""},enabled=!busy,
                        label={Text(if(tab=="Installed")"Installed (${installed.size})" else tab)})
                }
            }
        }
        if(status.isNotBlank())Text(status,Modifier.padding(horizontal=16.dp,vertical=6.dp),style=MaterialTheme.typography.bodySmall)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(browser.manageId.isBlank()&&section=="Import"){
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)){
                Text("Import a signed extension",style=MaterialTheme.typography.titleLarge)
                Text("Choose a compatible XPI file up to 64 MiB. Review the requested permissions before installing.",Modifier.padding(vertical=12.dp))
                Button(enabled=!busy,onClick={picker.launch(arrayOf("*/*"))}){Text("Choose XPI file")}
                var xpi by remember{mutableStateOf("")}
                OutlinedTextField(xpi,{xpi=it.trim().take(4096)},label={Text("Signed XPI download URL")},singleLine=true,modifier=Modifier.fillMaxWidth())
                Text("Only HTTPS download links from addons.mozilla.org are accepted.",style=MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled=!busy&&ExtensionCatalog.signedSource(xpi),onClick={install(xpi)}){Text("Install from URL")}
            }
        }else if(browser.manageId.isBlank()&&section!="Installed"){
            StoreBrowser(initial,section=="Velox Picks",installed,busy,{browser.manageId=it}){row->
                busy=true;status="Checking compatibility…"
                scope.launch{
                    try{
                        val resolved=withContext(Dispatchers.IO){ExtensionCatalog.resolve(row)}
                        if(installed.any{it.id==resolved.id}){
                            browser.manageId=resolved.id;status="";busy=false
                        }else install(resolved.download)
                    }catch(e:kotlinx.coroutines.CancellationException){throw e}
                    catch(_:Exception){busy=false;status="Could not find an Android-compatible package. Check your connection or search Explore."}
                }
            }
        }else LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            if(installed.isEmpty()&&!busy)item{Text("No extensions installed. Choose Explore to find one.")}
            items(installed.filter{browser.manageId.isBlank() || it.id==browser.manageId}){ext->
                val meta=ext.metaData
                GlassPanel(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(12.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            AddonIcon(ext)
                            Column(Modifier.weight(1f)){Text(meta?.name?:ext.id);Text(meta?.version.orEmpty(),style=MaterialTheme.typography.bodySmall)}
                            Switch(checked=meta?.enabled==true,enabled=!busy,onCheckedChange={enabled->
                                busy=true
                                (if(enabled)controller.enable(ext,WebExtensionController.EnableSource.USER)else controller.disable(ext,WebExtensionController.EnableSource.USER)).accept({refresh()},{e->busy=false;status=e?.message?:"Cannot change extension"})
                            })
                        }
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text("Run in private browsing",Modifier.weight(1f))
                            Switch(checked=meta?.allowedInPrivateBrowsing==true,enabled=!busy,onCheckedChange={allowed->
                                busy=true
                                controller.setAllowedInPrivateBrowsing(ext,allowed).accept({refresh()},{e->busy=false;status=e?.message?:"Private access unavailable"})
                            })
                        }
                        Row{
                            TextButton(onClick={AlertDialog.Builder(context).setTitle("Details").setMessage(listOfNotNull(meta?.name,meta?.version,ext.id,meta?.description).joinToString("\n")).setPositiveButton("Close",null).show()}){Text("Details")}
                            TextButton(onClick={
                                val grants=listOfNotNull(meta?.requiredPermissions,meta?.requiredOrigins,meta?.grantedOptionalPermissions,meta?.grantedOptionalOrigins).flatMap{it.toList()}
                                AlertDialog.Builder(context).setTitle("Permissions").setMessage(grants.distinct().joinToString("\n").ifBlank{"No permissions listed"}).setPositiveButton("Close",null).show()
                            }){Text("Permissions")}
                        }
                        TextButton(enabled=!busy,onClick={
                            busy=true;status="Checking for updates…"
                            controller.update(ext).accept({updated->refresh(if(updated==null)"Already up to date." else "Extension updated.")},
                                {e->busy=false;status=e?.message?:"Update failed."})
                        }){Text("Check for updates")}
                        Row(Modifier.horizontalScroll(rememberScrollState())){
                            meta?.optionsPageUrl?.let{url->TextButton(onClick={browser.manageId="";browser.newTab(url);onClose()},enabled=!busy){Text("Settings")}}
                            TextButton(enabled=!busy,onClick={AlertDialog.Builder(context).setTitle("Remove extension?").setPositiveButton("Remove"){_,_->busy=true;controller.uninstall(ext).accept({browser.manageId="";refresh()},{e->busy=false;status=e?.message?:"Remove failed"})}.setNegativeButton("Cancel",null).show()}){Text("Remove")}
                            TextButton(onClick={browser.manageId="";browser.newTab("https://addons.mozilla.org/firefox/addon/"+android.net.Uri.encode(ext.id)+"/abuse/");onClose()}){Text("Report")}
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
fun GeckoDnsDialog(browser:GeckoBrowser,settings:AppSettings,onClose:()->Unit){
    val providers=secureResolvers
    var level by remember{mutableStateOf(settings.dnsLevel())}
    var endpoint by remember{mutableStateOf(settings.geckoDns.ifBlank{settings.choice("lastResolver",providers.values.first())})}
    var other by remember{mutableStateOf(endpoint !in providers.values)}
    var error by remember{mutableStateOf("")}
    var testing by remember{mutableStateOf(false)}
    var tested by remember{mutableStateOf("")}
    var latency by remember{mutableLongStateOf(0L)}
    val scope=rememberCoroutineScope()
    var exceptions by remember{mutableStateOf(settings.values("dnsExceptions"))}
    var domain by remember{mutableStateOf("")}
    androidx.activity.compose.BackHandler(onBack=onClose)
    Surface(Modifier.fillMaxSize()){
        Column(Modifier.fillMaxSize()){
            Row(verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick=onClose){Icon(Icons.Default.ArrowBack,"Back")}
                Text("Secure DNS",Modifier.weight(1f),fontSize=21.sp)
                TextButton(onClick=onClose){Text("Cancel")}
                TextButton(onClick={runCatching{
                    require(domain.isBlank()){"Add or clear the domain first"}
                    browser.applyDns(endpoint,level,exceptions)
                    onClose()
                }.onFailure{error=it.message?:"Invalid resolver"}}){Text("Apply")}
            }
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)){
                Text(if(settings.geckoEnabled)"DNS over HTTPS for GeckoView pages. Downloads and Android WebView use Android DNS." else
                    "WebView uses Android DNS. Switch to GeckoView in Browser engine to use these settings.",Modifier.padding(10.dp))
                Row(Modifier.settingsCapsule().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Use secure DNS",Modifier.weight(1f))
                    Switch(level!="Off",{level=if(it)"Default" else "Off"})
                }
                if(level!="Off"){
                    listOf("Default" to "Automatic · Based on network and region. Encryption may be unavailable.",
                        "Max" to "Selected provider only · Block lookup if unavailable, except listed domains.",
                        "Increased" to "Selected provider first · Allow fallback to system DNS.").forEach{(mode,desc)->
                        Row(Modifier.settingsCapsule().clickable{level=mode}.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
                            RadioButton(level==mode,null)
                            Text("$mode · $desc",Modifier.padding(start=12.dp),style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }else Text("Android handles DNS lookups.",Modifier.padding(12.dp))
                if(level=="Increased"||level=="Max"){
                    var expanded by remember{mutableStateOf(false)}
                    Box{
                        OutlinedButton(onClick={expanded=true},modifier=Modifier.fillMaxWidth()){
                            Text(if(other)"Custom provider" else providers.entries.firstOrNull{it.value==endpoint}?.key?:"Provider")
                            Icon(Icons.Default.ArrowDropDown,"Choose provider")
                        }
                        DropdownMenu(expanded,{expanded=false}){
                            providers.forEach{(title,url)->
                                DropdownMenuItem(text={Text(title)},onClick={endpoint=url;other=false;expanded=false;error=""})
                            }
                            DropdownMenuItem(text={Text("Custom provider")},onClick={other=true;expanded=false;error=""})
                        }
                    }
                    if(other)OutlinedTextField(endpoint,{endpoint=it;error=""},label={Text("HTTPS resolver URL")},singleLine=true)
                    else Text(endpoint,Modifier.padding(12.dp),style=MaterialTheme.typography.bodySmall)
                    Text("Test sends an example.com lookup directly to this provider. Apply saves the browser settings.",Modifier.padding(10.dp))
                    TextButton(enabled=!testing,onClick={
                        val target=endpoint
                        testing=true;tested="";error=""
                        scope.launch{
                            val start=android.os.SystemClock.elapsedRealtime()
                            val success=withContext(Dispatchers.IO){runCatching{checkResolver(target)}.isSuccess}
                            latency=android.os.SystemClock.elapsedRealtime()-start
                            testing=false
                            if(endpoint==target){
                                if(success)tested=target else error="No valid DNS reply. Check the URL or network."
                            }
                        }
                    }){Text(if(testing)"Testing…" else "Test provider")}
                    if(tested.isNotBlank()&&tested==endpoint)Text("Verified DNS reply · ${latency} ms")
                }
                if(level!="Off"){
                Text("Exceptions",Modifier.padding(12.dp))
                Text("These domains use system DNS, even in Max mode.")
                OutlinedTextField(domain,{domain=it;error=""},label={Text("Domain")},singleLine=true)
                TextButton(onClick={
                    val host=domain.trim().lowercase()
                    if(host.isEmpty() || host.any{it !in "abcdefghijklmnopqrstuvwxyz0123456789.-"} ||
                        !validDnsException(host) || exceptions.size>=100)error="Enter a valid domain (limit 100)"
                    else{exceptions=(exceptions+host).distinct();domain="";error=""}
                }){Text("Add exception")}
                exceptions.forEach{h->TextButton(onClick={exceptions=exceptions-h}){Text("Remove · $h")}}
                }
            }
        }
    }
}

internal fun AppSettings.dnsLevel()=choice("dnsLevel",if(geckoDns.isBlank())"Default" else "Max")

internal val trackerTypes=linkedMapOf(
    "Advertising" to ContentBlocking.AntiTracking.AD,
    "Analytics" to ContentBlocking.AntiTracking.ANALYTIC,
    "Social trackers" to ContentBlocking.AntiTracking.SOCIAL,
    "Tracking content" to ContentBlocking.AntiTracking.CONTENT,
    "Cryptominers" to ContentBlocking.AntiTracking.CRYPTOMINING,
    "Fingerprinters" to ContentBlocking.AntiTracking.FINGERPRINTING,
    "Email trackers" to ContentBlocking.AntiTracking.EMAIL
)

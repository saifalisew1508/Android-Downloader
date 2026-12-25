package com.saif.downloader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.focus.*
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoSessionSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

internal val searchEngines=linkedMapOf(
    "Google" to "https://www.google.com/search?q=",
    "Bing" to "https://www.bing.com/search?q=",
    "DuckDuckGo" to "https://duckduckgo.com/?q=",
    "Perplexity" to "https://www.perplexity.ai/search?q=",
    "Wikipedia (en)" to "https://en.wikipedia.org/wiki/Special:Search?search=",
    "Brave" to "https://search.brave.com/search?q=",
    "Ecosia" to "https://www.ecosia.org/search?q=",
    "Startpage" to "https://www.startpage.com/sp/search?query=",
    "Yahoo" to "https://search.yahoo.com/search?p=",
    "Qwant" to "https://www.qwant.com/?q="
)

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal fun BrowserChrome(browser:GeckoBrowser,settings:AppSettings,dialog:String,open:(String)->Unit){
    val tab=browser.current
    val home=tab.surface==TabSurface.HOME
    val colors=MaterialTheme.colorScheme
    val dark=colors.background.luminance()<0.45f
    val context=LocalContext.current
    val focus=LocalFocusManager.current
    var field by remember(tab){mutableStateOf(TextFieldValue(tab.url))}
    val address=field.text
    val searchEngines=settings.providers()
    var engine by remember(tab){mutableStateOf(settings.defaultEngine(tab.privateMode))}
    var expanded by remember{mutableStateOf(false)}
    var view by remember{mutableStateOf<GeckoView?>(null)}
    fun go(value:String){
        focus.clearFocus()
        browser.navigate(value,engine)
        engine=settings.defaultEngine(tab.privateMode)
    }
    val voice=rememberVoiceInput{go(it)}
    val backdrop=when{
        tab.privateMode->Color(0xff39215f)
        home->Color.Transparent
        else->colors.background
    }
    var editing by remember(tab){mutableStateOf(false)}
    LaunchedEffect(tab,tab.url,editing){if(!editing)field=TextFieldValue(tab.url)}
    LaunchedEffect(browser.focusAddress){if(browser.focusAddress&&dialog.isNotEmpty())open("")}
    val allowPreview=settings.flag("previews",true) && !home && !tab.privateMode
    var reveal by remember(dialog){mutableStateOf(false)}
    LaunchedEffect(tab,view,tab.url,tab.captureVersion,allowPreview,dialog=="Tabs"){
        if(dialog=="Tabs")return@LaunchedEffect
        if(!allowPreview)return@LaunchedEffect
        kotlinx.coroutines.delay(260)
        view?.let{takeTabPreview(it,tab,browser)}
        if(tab.previewImage==null){
            kotlinx.coroutines.delay(850)
            view?.let{takeTabPreview(it,tab,browser)}
        }
    }
    LaunchedEffect(tab,dialog){
        if(dialog=="Tabs"){
            editing=false
            if(allowPreview && view!=null && tab.previewImage==null){
                view?.let{takeTabPreview(it,tab,browser){reveal=true}}
                kotlinx.coroutines.delay(240)
            }
            reveal=true
        }
    }
    if(dialog=="Tabs" && reveal){
        TabGrid(browser,settings.flag("previews",true),settings,open){open("")}
        return
    }
    val requester=remember{androidx.compose.ui.focus.FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    val bottom=settings.choice("locationBar","Top")=="Bottom"
    val hidden=!home&&!editing&&tab.hideToolbar&&settings.flag("hideBar",false)
    val shortcut=settings.choice("actionBar","New tab")
    val group=browser.tabs.filter{it.privateMode==tab.privateMode}
    fun select(target:GeckoTab){
        if(allowPreview)view?.let{takeTabPreview(it,tab,browser)}
        focus.clearFocus();browser.activate(target)
    }
    fun share(){context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,tab.url),"Share"))}
    LaunchedEffect(browser.focusAddress,dialog){
        if(browser.focusAddress&&dialog.isEmpty()){tab.hideToolbar=false;withFrameNanos{};requester.requestFocus();keyboard?.show();browser.focusAddress=false}
    }
    BackHandler(editing){focus.clearFocus();field=TextFieldValue(tab.url)}
    if(!home&&dialog.isEmpty()&&settings.flag("shake",false))ShakeSummary{open("Summary")}
    PageTools(browser,settings,dialog){open("")}
    if(dialog=="Summary")AlertDialog(onDismissRequest={open("")},title={Text("Page highlights")},text={
        Text(tab.highlights.ifBlank{"No article text found on this page."},Modifier.verticalScroll(rememberScrollState()))
    },confirmButton={TextButton(onClick={open("")}){Text("Close")}})
    if(dialog=="Translate page")AlertDialog(onDismissRequest={open("")},title={Text("Translate page")},text={
        Text("Send this page address to Google Translate? Only use this for public pages.")
    },confirmButton={TextButton(onClick={
        val language=settings.choice("language","System").let{if(it=="System")java.util.Locale.getDefault().language else it}
        open("");browser.newTab("https://translate.google.com/translate?sl=auto&tl="+Uri.encode(language)+"&u="+Uri.encode(tab.url),tab.privateMode)
    }){Text("Translate")}},dismissButton={TextButton(onClick={open("")}){Text("Cancel")}})
    @Composable fun bar(){
        if(hidden)return
        val swipe=Modifier.pointerInput(tab,group,editing){
            awaitEachGesture {
                val start=awaitFirstDown(requireUnconsumed=false)
                var end=start.position
                do{
                    val event=awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val point=event.changes.firstOrNull{it.id==start.id}?:break
                    end=point.position
                }while(point.pressed)
                val delta=end-start.position
                if(!editing&&kotlin.math.abs(delta.x)>64.dp.toPx()&&kotlin.math.abs(delta.x)>kotlin.math.abs(delta.y)&&settings.flag("swipe",true)){
                    val index=group.indexOf(tab)+if(delta.x<0)1 else -1
                    group.getOrNull(index)?.let{select(it)}
                }else if(kotlin.math.abs(delta.y)>50.dp.toPx()&&settings.flag("vertical",true)){focus.clearFocus();open("Tabs")}
            }
        }

        val tint=if(tab.privateMode)Color.White else colors.onBackground
        Row(Modifier.fillMaxWidth().then(swipe).padding(start=if(home||editing)6.dp else 0.dp,end=2.dp),verticalAlignment=Alignment.CenterVertically){
            if(!home&&!editing)IconButton(onClick={browser.home()},modifier=Modifier.width(40.dp)){
                Icon(Icons.Default.Home,"Home",Modifier.size(21.dp),tint=tint)
            }
            Box(Modifier.weight(1f).height(maxOf(34.dp,with(LocalDensity.current){28.sp.toDp()})).glassMotion().lens(22,if(dark)colors.surface else Color(0xffedf1f9),.92f)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Box{
                        IconButton(onClick={expanded=true},modifier=Modifier.width(if(home||editing)42.dp else 32.dp).semantics{contentDescription="Search options"}){
                            if(home)Row(verticalAlignment=Alignment.CenterVertically){ProviderIcon(engine,searchEngines[engine]);Icon(Icons.Default.KeyboardArrowDown,null,Modifier.size(14.dp))}
                            else Icon(Icons.Default.Search,null,Modifier.size(17.dp))
                        }
                        DropdownMenu(expanded,{expanded=false}){
                            Text("This time search in",Modifier.padding(16.dp))
                            (searchEngines.keys.filter{it==settings.defaultEngine(tab.privateMode)||settings.flag("show_"+it,true)}+listOf("Bookmarks","Tabs","History","Search settings")).forEach{name->
                                DropdownMenuItem(leadingIcon={if(name in searchEngines)ProviderIcon(name,searchEngines[name])else Icon(when(name){"Bookmarks"->Icons.Default.Star;"History"->Icons.Default.DateRange;"Tabs"->Icons.Default.List;else->Icons.Default.Settings},null)},text={Text(name)},onClick={
                                    expanded=false
                                    if(name in searchEngines){engine=name;if(address==tab.url)field=TextFieldValue("");requester.requestFocus();keyboard?.show()}else open(name)
                                })
                            }
                        }
                    }
                    BasicTextField(field,{field=it},modifier=Modifier.weight(1f).focusRequester(requester).onFocusChanged{
                        if(it.isFocused && !editing && address==tab.url)field=TextFieldValue("")
                        editing=it.isFocused
                    },singleLine=true,
                        textStyle=MaterialTheme.typography.bodyMedium.copy(color=if(editing&&address==tab.url)Color(if(dark)0xff87bdff else 0xff125ecc)else colors.onSurface),
                        cursorBrush=SolidColor(colors.primary),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri,imeAction=ImeAction.Go),
                        keyboardActions=KeyboardActions(onGo={go(address)}),
                        decorationBox={inner->Box{if(address.isEmpty())Text(if(editing)"Search $engine or type URL" else if(engine=="Google")"Search" else engine,color=colors.onSurfaceVariant,maxLines=1);inner()}})
                    if(engine=="Google"&&settings.flag("lens",false)&&(home||editing)&&address.isEmpty())IconButton(onClick={go("https://lens.google.com/")}){Icon(Icons.Default.Search,"Google Lens")}
                    if(!home&&!editing)IconButton(onClick={browser.reload()},modifier=Modifier.width(36.dp)){
                        Icon(Icons.Default.Refresh,"Refresh page",Modifier.size(20.dp))
                    }
                    else if(address.isNotBlank()&&address!=tab.url)TextButton(onClick={go(address)},contentPadding=PaddingValues(0.dp),modifier=Modifier.width(48.dp)){Text("Go")}
                    else if((home||editing)&&settings.flag("voice",true))IconButton(onClick=voice){
                        Canvas(Modifier.size(22.dp).semantics{contentDescription="Voice search"}){
                            val w=size.width
                            val stroke=androidx.compose.ui.graphics.drawscope.Stroke(w*.085f)
                            drawRoundRect(colors.onSurface,androidx.compose.ui.geometry.Offset(w*.35f,w*.05f),androidx.compose.ui.geometry.Size(w*.3f,w*.53f),androidx.compose.ui.geometry.CornerRadius(w*.15f),style=stroke)
                            drawArc(colors.onSurface,0f,180f,false,androidx.compose.ui.geometry.Offset(w*.19f,w*.14f),androidx.compose.ui.geometry.Size(w*.62f,w*.62f),style=stroke)
                            drawLine(colors.onSurface,center.copy(y=w*.76f),center.copy(y=w*.98f),w*.085f)
                        }
                    }
                }
            }
            if(editing)IconButton(onClick={focus.clearFocus();browser.newTab(privateMode=tab.privateMode);browser.focusAddress=true}){Icon(Icons.Default.Add,"New tab",tint=tint)}
            else if(!home&&shortcut!="None"&&shortcut!="Homepage")IconButton(modifier=Modifier.width(40.dp),onClick={
                when(shortcut){
                    "Share"->share()
                    "Add bookmark"->{settings.save("bookmarks",listOf(tab.url)+settings.values("bookmarks"));android.widget.Toast.makeText(context,"Bookmarked",0).show()}
                    "Translate"->open("Translate page")
                    "Homepage"->browser.home()
                    "Back"->browser.goBack(tab)
                    "Summarize page"->open("Summary")
                    else->browser.newTab(privateMode=tab.privateMode)
                }
            }){Icon(when(shortcut){
                "Share"->Icons.Default.Share
                "Add bookmark"->Icons.Default.Star
                "Translate"->Icons.Default.Edit
                "Homepage"->Icons.Default.Home
                "Back"->Icons.Default.ArrowBack
                "Summarize page"->Icons.Default.List
                else->Icons.Default.Add
            },shortcut,tint=tint)}
            if(!editing)IconButton(onClick={
                open("Tabs")
            },modifier=Modifier.width(42.dp).semantics{contentDescription="Tabs"}){
                Text(browser.tabs.count{it.privateMode==tab.privateMode}.toString(),Modifier.border(1.8.dp,tint,RoundedCornerShape(6.dp)).padding(horizontal=7.dp),color=tint,style=MaterialTheme.typography.labelLarge)
            }
            if(!editing)IconButton(modifier=Modifier.width(36.dp),onClick={open("Menu")}){Icon(Icons.Default.MoreVert,"Browser menu",tint=tint)}
        }
    }
    @Composable fun results(){
        if(editing&&dialog.isEmpty())Box(Modifier.fillMaxSize().background(colors.background).clickable{focus.clearFocus()}){Suggestions(browser,settings,engine,address,{go(it)},{focus.clearFocus()}){field=TextFieldValue(it,androidx.compose.ui.text.TextRange(it.length))}}
    }
    Column(Modifier.fillMaxSize().background(backdrop)){
        if(!hidden&&settings.flag("tabBar",false)){
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
                group.forEach{item->
                    FilterChip(item===tab,{select(item)},{Text(item.title.ifBlank{item.url}.ifBlank{"New tab"},Modifier.widthIn(max=130.dp),maxLines=1,overflow=TextOverflow.Ellipsis)},Modifier.padding(horizontal=3.dp))
                }
            }
        }
        if(!bottom)bar()
        if(dialog=="Find in page"){
            var query by remember{mutableStateOf("")}
            DisposableEffect(tab){onDispose{tab.session.finder.clear()}}
            Row(verticalAlignment=Alignment.CenterVertically){
                OutlinedTextField(query,{query=it;if(it.isNotBlank())tab.session.finder.find(it,0)else tab.session.finder.clear()},Modifier.weight(1f),singleLine=true,placeholder={Text("Find in page")})
                TextButton(onClick={tab.session.finder.find(query,0)},enabled=query.isNotBlank()){Text("Next")}
                IconButton(onClick={open("")}){Icon(Icons.Default.Close,"Close")}
            }
            BackHandler{open("")}
        }
        Box(Modifier.weight(1f).fillMaxWidth()){
            if(home)Box(Modifier.fillMaxSize()){StartPage(browser,settings,dialog=="Add shortcut",open)}
            else{
                val domain=Uri.parse(tab.url).host.orEmpty().lowercase()
                val fill=settings.flag("autofill",true)&&(!tab.privateMode||settings.flag("privateFill",false))&&domain.isNotBlank()&&
                    settings.values("excludedFill").none{domain==it||domain.endsWith("."+it)}
                val typing by rememberUpdatedState(WindowInsets.isImeVisible)
                val touch=Modifier.pointerInput(tab){
                    awaitEachGesture {
                        val start=awaitFirstDown(false)
                        val atTop=!typing&&tab.scrolled<=0
                        var last=start.position
                        var single=true
                        do{
                            val event=awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if(event.changes.size>1)single=false
                            val point=event.changes.firstOrNull{it.id==start.id}?:break
                            last=point.position
                        }while(point.pressed)
                        val delta=last-start.position
                        if(single&&atTop&&tab.scrolled<=0&&delta.y>105.dp.toPx()&&kotlin.math.abs(delta.x)<55.dp.toPx()&&settings.flag("pull",false))browser.reload()
                        if(delta.y>20.dp.toPx())tab.hideToolbar=false
                    }
                }
                AndroidView(factory={PageInput(it).also{v->view=v}},modifier=Modifier.fillMaxSize().then(touch),
                    update={v->
                        v.leaveToolbar={if(editing)focus.clearFocus(force=true)}
                        v.compatibleSearch=settings.flag("searchIme",true)
                        v.privateTab=tab.privateMode
                        if(v.session!==tab.session){
                            v.beforeSwitch()
                            v.releaseSession()
                            v.setAutofillEnabled(fill)
                            v.setSession(tab.session)
                        }
                        if(v.getAutofillEnabled()!=fill)v.setAutofillEnabled(fill)
                        v.importantForAutofill=if(fill)android.view.View.IMPORTANT_FOR_AUTOFILL_YES else android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    },
                    onRelease={it.leaveToolbar={};it.beforeSwitch();it.releaseSession();if(view===it)view=null})
                PageProgress(tab,Modifier.align(Alignment.TopCenter))
                if(settings.flag("floating",true)&&tab.videoPresent&&tab.url.startsWith("http")){
                    val available=tab.sources.values.count{it.kind=="Video" || it.kind=="HLS" || it.kind=="DASH"}
                    if(available>0)MediaHandle(if(tab.feedMode)tab.slots.size else available){open("Find media")}
                }
            }
            results()
        }
        if(bottom)bar()
        if(!hidden&&!editing&&settings.choice("layoutBar","Simple")=="Expanded"){
            Row(Modifier.fillMaxWidth().background(colors.surface),horizontalArrangement=Arrangement.SpaceEvenly){
                IconButton(onClick={browser.goBack(tab)},enabled=browser.canReturn(tab)){Icon(Icons.Default.ArrowBack,"Back")}
                IconButton(onClick={tab.session.goForward()},enabled=tab.forward){Icon(Icons.Default.ArrowForward,"Forward")}
                IconButton(onClick={open("Downloads")}){DownloadGlyph(colors.onSurface)}
            }
        }
    }
    // Query the browser role outside the tap -> first frame path.
    var offerDefault by remember(context){mutableStateOf(false)}
    val roleScope=rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleResumeEffect(context){
        val job=roleScope.launch{
            offerDefault=withContext(Dispatchers.IO){
                val roles=context.getSystemService(android.app.role.RoleManager::class.java) ?: return@withContext false
                val role=android.app.role.RoleManager.ROLE_BROWSER
                runCatching{roles.isRoleAvailable(role) && !roles.isRoleHeld(role)}.getOrDefault(false)
            }
        }
        onPauseOrDispose{job.cancel()}
    }
    if(dialog=="Menu")BrowserMenu(browser,settings,offerDefault,open)

}

@Composable
private fun PageProgress(tab:GeckoTab,modifier:Modifier){
    val progress=tab.loadProgress
    if(progress<100){
        val value=androidx.compose.animation.core.animateFloatAsState(progress/100f,label="Page load")
        Canvas(modifier.fillMaxWidth().height(3.dp)){
            drawRect(Color(0xff368aff),size=size.copy(width=size.width*value.value))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StartPage(browser:GeckoBrowser,settings:AppSettings,addingShortcut:Boolean,open:(String)->Unit){
    val privateMode=browser.current.privateMode
    val ink=if(privateMode)Color.White else MaterialTheme.colorScheme.onBackground
    var shortcuts by remember{mutableStateOf(settings.values("shortcuts"))}
    val sites=shortcuts
    var remove by remember{mutableStateOf<String?>(null)}
    remove?.let{url->
        AlertDialog(onDismissRequest={remove=null},title={Text("Remove shortcut?")},text={Text(url)},
            confirmButton={TextButton(onClick={shortcuts=shortcuts-url;settings.save("shortcuts",shortcuts);remove=null}){Text("Remove")}},
            dismissButton={TextButton(onClick={remove=null}){Text("Cancel")}})
    }
    var input by remember{mutableStateOf("")}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),horizontalAlignment=Alignment.CenterHorizontally){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            IconButton(onClick={open("Bookmarks")}){Icon(Icons.Default.Star,"Bookmarks",tint=ink)}
            IconButton(onClick={browser.newTab(privateMode=!privateMode)}){Icon(if(privateMode)Icons.Default.Home else Icons.Default.Lock,"Switch browsing mode",tint=ink)}
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            if(privateMode)Icon(Icons.Default.Lock,null) else coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))
            Text(if(privateMode)"Private browsing" else "Velox",style=MaterialTheme.typography.headlineMedium,color=ink)
        }
        Spacer(Modifier.height(36.dp))
        if(!privateMode&&settings.flag("shortcuts_visible",true)){
            (sites+"").chunked(4).forEach{line->
                Row(Modifier.widthIn(max=540.dp).fillMaxWidth()){
                    line.forEach{url->
                        val domain=Uri.parse(url).host.orEmpty().removePrefix("www.")
                        val label=when(domain){
                            ""->"Add shortcut"
                            "hdhub4u.eat"->"HDHub4u"
                            "vegamovies.is"->"VegaMovies"
                            "toonworld4all.me"->"ToonWorld4All"
                            "mausam.imd.gov.in"->"IMD"
                            "ptinews.com"->"PTI"
                            "irctc.co.in"->"IRCTC"
                            "vegrecipesofindia.com"->"Veg Recipes"
                            else->domain.substringBefore('.').replaceFirstChar{it.uppercase()}
                        }
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).combinedClickable(onLongClickLabel="Remove shortcut",onLongClick=if(url.isEmpty())null else ({remove=url}),onClick={if(url.isEmpty())open("Add shortcut")else browser.navigate(url)}).padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally){
                            Box(Modifier.size(62.dp).glassMotion().lens(31,MaterialTheme.colorScheme.surface,.94f),contentAlignment=Alignment.Center){
                                if(url.isBlank())Icon(Icons.Default.Add,null,tint=MaterialTheme.colorScheme.onSurface)
                                else if(label=="Google")ProviderIcon("Google")
                                else if(privateMode)Icon(Icons.Default.Star,null)
                                else coil.compose.SubcomposeAsyncImage(model="https://"+Uri.parse(url).host+"/favicon.ico",contentDescription=null,modifier=Modifier.size(34.dp),
                                    error={Icon(Icons.Default.Star,null)},loading={Icon(Icons.Default.Star,null)})
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(label,color=ink,style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                    }
                    repeat(4-line.size){Spacer(Modifier.weight(1f))}
                }
            }
        }else if(privateMode)Text("These tabs are excluded from saved tabs and history. Downloads stay on your device.",color=ink,modifier=Modifier.widthIn(max=420.dp))
        Spacer(Modifier.height(22.dp))
        if(settings.flag("protection_button",true))TextButton(onClick={open("Protection")},modifier=Modifier.lens(26).padding(horizontal=8.dp)){Icon(Icons.Default.Lock,null,Modifier.size(17.dp));Spacer(Modifier.width(8.dp));Text(if(settings.choice("protection","Standard")=="Off")"Protection off" else "You’re protected")}
        if(!privateMode)listOf("history" to "Recently visited","bookmarks" to "Bookmarks").forEach{(key,title)->
            val links=if(settings.flag("home_"+key,false))settings.firstLinks(key,4) else emptyList()
            if(links.isNotEmpty()){
                Spacer(Modifier.height(20.dp))
                Text(title,Modifier.fillMaxWidth().padding(8.dp),style=MaterialTheme.typography.titleMedium)
                links.forEach{link->Text(Uri.parse(link).host.orEmpty(),Modifier.fillMaxWidth().clickable{browser.navigate(link)}.padding(12.dp),maxLines=1)}
            }
        }
    }
    val candidate=if("://" in input)input.trim() else "https://"+input.trim()
    if(addingShortcut)AlertDialog(onDismissRequest={open("")},title={Text("Add shortcut")},text={OutlinedTextField(input,{input=it},singleLine=true,label={Text("Website URL")})},confirmButton={
        TextButton(onClick={shortcuts=(listOf(candidate)+sites).distinct();settings.save("shortcuts",shortcuts);input="";open("")},enabled=validatedUrl(candidate)!=null){Text("Add")}
    },dismissButton={TextButton(onClick={open("")}){Text("Cancel")}})
}

@Composable
private fun MediaHandle(count:Int,onClick:()->Unit){
    var x by androidx.compose.runtime.saveable.rememberSaveable{mutableFloatStateOf(.94f)}
    var y by androidx.compose.runtime.saveable.rememberSaveable{mutableFloatStateOf(.94f)}
    BoxWithConstraints(Modifier.fillMaxSize()){
        val radius=with(LocalDensity.current){60.dp.toPx()}
        val w=(constraints.maxWidth-radius).coerceAtLeast(1f)
        val h=(constraints.maxHeight-radius).coerceAtLeast(1f)
        Box(contentAlignment=Alignment.Center,modifier=Modifier.offset{IntOffset((x*w).roundToInt(),(y*h).roundToInt())}.size(58.dp)
            .pointerInput(w,h){detectDragGestures{change,delta->change.consume();x=(x+delta.x/w).coerceIn(0f,1f);y=(y+delta.y/h).coerceIn(0f,1f)}}
            .glassMotion().lens(29,Color(0xff0577c8),.78f,6).clickable(onClick=onClick).semantics{contentDescription="Find media"}){
            BadgedBox(badge={if(count>0)Badge{Text(count.toString())}}){Canvas(Modifier.size(27.dp)){
                val pen=2.2.dp.toPx()
                fun stroke(x:Float,y:Float,u:Float,v:Float)=drawLine(Color.White,androidx.compose.ui.geometry.Offset(size.width*x,size.height*y),androidx.compose.ui.geometry.Offset(size.width*u,size.height*v),pen,StrokeCap.Round)
                stroke(.5f,.10f,.5f,.67f);stroke(.27f,.45f,.5f,.68f);stroke(.73f,.45f,.5f,.68f);stroke(.2f,.88f,.8f,.88f)
            }}
        }
    }
}

@Composable
private fun TabGrid(browser:GeckoBrowser,previews:Boolean,settings:AppSettings,open:(String)->Unit,close:()->Unit){
    var privateMode by remember{mutableStateOf(browser.current.privateMode)}
    var filter by remember{mutableStateOf("")}
    var search by remember{mutableStateOf(false)}
    var menu by remember{mutableStateOf(false)}
    var list by remember{mutableStateOf(settings.choice("tabsLayout","Grid")=="List")}
    val colors=MaterialTheme.colorScheme
    BackHandler{if(search){search=false;filter=""}else close()}
    val undo=browser.undoKey
    DisposableEffect(privateMode){onDispose{browser.dismissUndo()}}
    LaunchedEffect(undo,privateMode){
        if(undo!=null){kotlinx.coroutines.delay(4500);browser.dismissUndo()}
    }
    Scaffold(snackbarHost={
        if(undo!=null)key(undo){
            Snackbar(modifier=Modifier.padding(12.dp).sideDismiss{browser.dismissUndo()},
                action={TextButton(onClick={browser.undoClose()}){Text("UNDO",color=colors.inversePrimary)}}){Text("Tab closed")}
        }
    },containerColor=colors.background,contentWindowInsets=WindowInsets(0,0,0,0),bottomBar={
        Row(Modifier.fillMaxWidth().padding(16.dp),horizontalArrangement=Arrangement.SpaceBetween){
            Surface(shape=CircleShape,color=colors.surfaceVariant){
                Row{
                    IconButton(onClick={search=!search;filter=""}){Icon(Icons.Default.Search,"Search tabs")}
                    Box{
                        IconButton(onClick={menu=true}){Icon(Icons.Default.MoreVert,"Tab options")}
                        DropdownMenu(menu,{menu=false}){
                            DropdownMenuItem(text={Text("Close overview")},onClick={menu=false;close()})
                            DropdownMenuItem(text={Text("Tab settings")},onClick={menu=false;open("Tab settings")})
                        }
                    }
                }
            }
            FloatingActionButton(onClick={browser.newTab(privateMode=privateMode);close()},containerColor=colors.primaryContainer){Icon(Icons.Default.Add,"New tab")}
        }
    }){padding->
        Column(Modifier.padding(padding)){
            Row(Modifier.fillMaxWidth().background(colors.surface),verticalAlignment=Alignment.CenterVertically){
                listOf(true,false).forEach{mode->
                    Column(Modifier.weight(1f).clickable{privateMode=mode;filter=""},horizontalAlignment=Alignment.CenterHorizontally){
                        Box(Modifier.height(54.dp),contentAlignment=Alignment.Center){
                            if(mode)Icon(Icons.Default.Lock,"Private tabs")else Text(browser.tabs.count{!it.privateMode}.toString(),Modifier.border(1.6.dp,colors.onSurface,RoundedCornerShape(6.dp)).padding(horizontal=8.dp))
                        }
                        Spacer(Modifier.size(32.dp,3.dp).background(if(mode==privateMode)colors.primary else Color.Transparent,CircleShape))
                    }
                }
                IconButton(onClick={list=!list;settings.choose("tabsLayout",if(list)"List" else "Grid")},modifier=Modifier.weight(1f)){
                    if(list)Icon(Icons.Default.List,"Switch to grid")else Text("⊞",style=MaterialTheme.typography.headlineMedium)
                }
                IconButton(onClick={open("History")},modifier=Modifier.weight(1f)){Icon(Icons.Default.DateRange,"Recently closed tabs")}
            }
            if(search)OutlinedTextField(filter,{filter=it},Modifier.fillMaxWidth().padding(12.dp),singleLine=true,placeholder={Text("Search tabs")},shape=CircleShape)
            val visible=browser.tabs.filter{it.privateMode==privateMode&&(it.title+" "+it.url).contains(filter,true)}
            if(visible.isEmpty())Text(if(filter.isNotBlank())"No matching tabs" else if(privateMode)"No private tabs" else "No open tabs",Modifier.padding(24.dp))
            LazyVerticalGrid(if(list)GridCells.Fixed(1)else GridCells.Adaptive(148.dp),verticalArrangement=Arrangement.spacedBy(14.dp),horizontalArrangement=Arrangement.spacedBy(14.dp),contentPadding=PaddingValues(16.dp)){
                items(visible,key={it.previewKey}){item->
                    val active=item==browser.current
                    Surface(onClick={browser.activate(item);close()},modifier=Modifier.sideDismiss{browser.closeTab(browser.tabs.indexOf(item),true)},shape=RoundedCornerShape(16.dp),border=if(active)BorderStroke(3.dp,colors.primary)else null,color=colors.surface,shadowElevation=2.dp){
                        Column{
                            Row(verticalAlignment=Alignment.CenterVertically){
                                val domain=Uri.parse(item.url).host.orEmpty().removePrefix("www.")
                                Column(Modifier.weight(1f).padding(start=12.dp,top=7.dp,bottom=7.dp)){
                                    Text(item.title.ifBlank{item.pageTitle.ifBlank{domain.ifBlank{if(item.surface==TabSurface.HOME)"New tab" else "Opening page…"}}},maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
                                    if(domain.isNotBlank())Text(domain,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                }
                                IconButton(onClick={browser.closeTab(browser.tabs.indexOf(item),true)}){Icon(Icons.Default.Close,"Close tab",Modifier.size(18.dp))}
                            }
                            if(!list)Box(Modifier.fillMaxWidth().aspectRatio(1.06f).background(colors.background),contentAlignment=Alignment.Center){
                                val image=item.previewImage
                                if(image!=null&&previews&&!privateMode)Image(image.asImageBitmap(),"Page preview",Modifier.fillMaxSize(),contentScale=ContentScale.Crop,alignment=Alignment.TopCenter)
                                else if(privateMode)Icon(Icons.Default.Lock,"Private tab")
                                else if(item.surface==TabSurface.HOME)coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))
                                else if(item.url.isBlank())Text("Opening page…")
                                else {
                                    val uri=Uri.parse(item.url)
                                    val site=uri.host.orEmpty().removePrefix("www.")
                                    Column(Modifier.fillMaxWidth().padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                        Surface(shape=CircleShape,color=colors.primaryContainer){
                                            Text(site.take(1).uppercase().ifBlank{"V"},Modifier.padding(horizontal=15.dp,vertical=8.dp),style=MaterialTheme.typography.titleLarge)
                                        }
                                        Text(site,Modifier.padding(top=5.dp),maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)
                                        Text(uri.lastPathSegment.orEmpty().replace('-', ' '),maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
                if(!privateMode&&settings.flag("tabReport",true))item(span={GridItemSpan(maxLineSpan)}){
                    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){TextButton(onClick={open("Protection")}){Icon(Icons.Default.Lock,null,Modifier.size(16.dp));Text("  Privacy report")}}
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserMenu(browser:GeckoBrowser,settings:AppSettings,offerDefault:Boolean,open:(String)->Unit){
    val tab=browser.current
    val context=LocalContext.current
    val site=validatedUrl(tab.url)!=null
    val colors=MaterialTheme.colorScheme
    var more by remember{mutableStateOf(false)}
    var expandedAddons by remember{mutableStateOf(false)}
    val installed=browser.addons.installedList
    val available=remember(installed,tab.privateMode){
        installed.filter{it.metaData?.enabled==true && (!tab.privateMode || it.metaData?.allowedInPrivateBrowsing==true)}
    }
    val scene=LocalScene.current
    DisposableEffect(scene){
        scene.pauseWallpaperSampling=true
        onDispose{scene.pauseWallpaperSampling=false}
    }
    val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    val showDefault=remember(site){!site && offerDefault}
    @Composable fun RowScope.action(icon:ImageVector,name:String,enabled:Boolean=true,click:()->Unit){
        Column(Modifier.weight(1f).glassMotion().clickable(enabled=enabled,onClick=click).padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally){
            val tint=if(enabled)colors.onSurface else colors.onSurface.copy(alpha=.38f)
            if(name=="Downloads")DownloadGlyph(tint)else Icon(icon,null,tint=tint)
            Spacer(Modifier.height(5.dp))
            Text(name,style=MaterialTheme.typography.labelSmall,color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    @Composable fun entry(icon:ImageVector,name:String,detail:String="",click:()->Unit={open(name)}){
        Row(Modifier.fillMaxWidth().glassMotion().clickable(onClick=click).padding(horizontal=17.dp,vertical=14.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(icon,null,tint=colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start=16.dp)){
                Text(name,style=MaterialTheme.typography.titleMedium)
                if(detail.isNotBlank())Text(detail,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if(name=="Desktop site")Text(if(tab.desktop)"On" else "Off")
            if(name=="More")Icon(if(more)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
        }
    }
    ModalBottomSheet(onDismissRequest={open("")},sheetState=sheet,containerColor=colors.background){
        // Keep a stable sheet height during entry. Attach wallpaper sampling only once it settles.
        val plane=LocalPlane.current
        CompositionLocalProvider(LocalPlane provides if(sheet.currentValue==SheetValue.Expanded && sheet.targetValue==SheetValue.Expanded)plane else null){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                if(showDefault)Row(Modifier.fillMaxWidth().glassMotion().lens(24).clickable{open("");defaultBrowser(context)}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text("Make Velox your default",style=MaterialTheme.typography.titleMedium)
                        Text("Open links in Velox",style=MaterialTheme.typography.bodySmall)
                    }
                    coil.compose.AsyncImage(R.drawable.velox,null,Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)))
                }
                MenuShortcuts(settings,available.size,expandedAddons,if(site && !tab.privateMode)AdBlock.host(tab.url) else "",open){
                    if(available.isEmpty() || !site){browser.manageId="";open("Extensions")}
                    else expandedAddons=!expandedAddons
                }
                if(site)Row(Modifier.fillMaxWidth()){
                    action(Icons.Default.ArrowBack,"Back",browser.canReturn(tab)){open("");browser.goBack(tab)}
                    action(Icons.Default.ArrowForward,"Forward",tab.forward){open("");tab.session.goForward()}
                    action(Icons.Default.Share,"Share"){open("");context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,tab.url),"Share"))}
                    action(Icons.Default.Refresh,"Refresh"){open("");browser.reload()}
                }
                if(site || more || expandedAddons)Column(Modifier.fillMaxWidth().lens(26,colors.surface,.83f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    if(expandedAddons){
                        available.forEach{ext->
                            val command=browser.addons.action(ext,tab.session)
                            fun manage(){browser.manageId=ext.id;open("Extensions")}
                            Row(Modifier.fillMaxWidth().padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically){
                                Row(Modifier.weight(1f).clickable{
                                    if(command==null)manage() else {open("");command.click()}
                                }.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                    AddonIcon(ext)
                                    Text(ext.metaData?.name?:ext.id,Modifier.weight(1f))
                                    command?.badgeText?.takeIf{it.isNotBlank()}?.let{Text(it,color=colors.primary)}
                                }
                                IconButton(onClick={manage()}){Icon(Icons.Default.Settings,"Extension settings")}
                            }
                        }
                        entry(Icons.Default.Settings,"Manage extensions"){browser.manageId="";open("Extensions")}
                    }
                    if(site){
                        entry(Icons.Default.Star,"Bookmark page"){settings.save("bookmarks",listOf(tab.url)+settings.values("bookmarks"));open("")}
                        entry(Icons.Default.Search,"Find in page")
                        entry(Icons.Default.Settings,"Desktop site"){
                            tab.desktop=!tab.desktop
                            tab.session.settings.userAgentMode=if(tab.desktop)GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                            tab.session.settings.viewportMode=if(tab.desktop)GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                            browser.reload();open("")
                        }
                    }
                    if(site)entry(Icons.Default.MoreVert,"More"){more=!more}
                    if(more){
                        entry(Icons.Default.Add,"New tab"){browser.newTab();open("")}
                        entry(Icons.Default.Lock,"Private tab"){browser.newTab(privateMode=true);open("")}
                        entry(Icons.Default.Home,"Home"){browser.home();open("")}
                        entry(Icons.Default.Lock,"Secure DNS")
                        if(site){
                            entry(Icons.Default.Edit,"Translate page")
                            entry(Icons.Default.List,"Summarize page"){open("Summary")}
                            entry(Icons.Default.Warning,"Report broken site"){open("Report site")}
                            entry(Icons.Default.Star,"Add to shortcuts"){
                                settings.save("shortcuts",listOf(tab.url)+settings.values("shortcuts"))
                                android.widget.Toast.makeText(context,"Shortcut saved",0).show();open("")
                            }
                            entry(Icons.Default.Home,"Add app to Home screen"){open("Pin page")}
                            entry(Icons.Default.Add,"Save to collection"){open("Collections")}
                            entry(Icons.Default.ArrowForward,"Open in app"){open("External app")}
                            entry(Icons.Default.KeyboardArrowDown,"Save as PDF"){open("Save PDF")}
                            entry(Icons.Default.List,"Print")
                            entry(Icons.Default.PlayArrow,"Find media")
                        }else entry(Icons.Default.List,"Collections")
                        entry(Icons.Default.List,"Files")
                        entry(Icons.Default.Refresh,"Legacy browser")
                    }
                }
                Row(Modifier.fillMaxWidth().lens(24,colors.surface,.82f)){
                    action(Icons.Default.DateRange,"History"){open("History")}
                    action(Icons.Default.Star,"Bookmarks"){open("Bookmarks")}
                    action(Icons.Default.KeyboardArrowDown,"Downloads"){open("Downloads")}
                    action(Icons.Default.Lock,"Passwords"){open("Passwords")}
                }
                Column(Modifier.lens(26,colors.surface,.83f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    if(!site){
                        entry(Icons.Default.AccountCircle,"Local profile","Manage history and bookmarks"){open("History")}
                        entry(Icons.Default.Edit,"Customize homepage")
                    }
                    entry(Icons.Default.Settings,"Settings")
                    if(!site)entry(Icons.Default.MoreVert,"More"){more=!more}
                    if(settings.flag("quit_clear",false))entry(Icons.Default.Close,"Quit and clear data"){
                        open("Quit")
                    }
                }
            }
        }
    }
}

private fun takeTabPreview(view:GeckoView,tab:GeckoTab,browser:GeckoBrowser,done:()->Unit={}){
    if(tab.privateMode || tab.url.isBlank() || view.session!==tab.session || !view.isAttachedToWindow || view.width<2){
        done();return
    }
    val url=tab.url
    val generation=tab.generation
    val serial=++tab.snapshotSerial
    runCatching{
        view.capturePixels().accept({frame->
            if(frame==null || frame.width<2 || frame.height<2){done();return@accept}
            browser.fileScope.launch{
                val thumb=runCatching{
                    val source=if(android.os.Build.VERSION.SDK_INT>=26 && frame.config==android.graphics.Bitmap.Config.HARDWARE)
                        frame.copy(android.graphics.Bitmap.Config.ARGB_8888,false)?:return@runCatching null else frame
                    val h=minOf(source.height,source.width)
                    val result=android.graphics.Bitmap.createBitmap(320,(320L*h/source.width).toInt().coerceAtLeast(1),android.graphics.Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(result).drawBitmap(source,android.graphics.Rect(0,0,source.width,h),
                        android.graphics.Rect(0,0,result.width,result.height),android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    val first=result.getPixel(0,0)
                    result.takeIf{(0 until result.height step 6).any{y->(0 until result.width step 6).any{x->result.getPixel(x,y)!=first}}}
                }.getOrNull()
                withContext(Dispatchers.Main){
                    if(thumb!=null && tab in browser.tabs && tab.url==url && generation==tab.generation &&
                        serial==tab.snapshotSerial)tab.previewImage=thumb
                    done()
                }
            }
        },{done()})
    }.onFailure{done()}
}

@Composable private fun Modifier.sideDismiss(dismiss:()->Unit):Modifier{
    var offset by remember{mutableFloatStateOf(0f)}
    val trigger by rememberUpdatedState(dismiss)
    return graphicsLayer{translationX=offset}.pointerInput(Unit){
        detectHorizontalDragGestures(onDragCancel={offset=0f},onDragEnd={
            val close=shouldDismiss(offset,size.width)
            offset=0f
            if(close)trigger()
        }){change,dx->change.consume();offset+=dx}
    }
}

@Composable internal fun DownloadGlyph(color:Color){
    Canvas(Modifier.size(24.dp).semantics{contentDescription="Downloads"}){
        fun line(x:Float,y:Float,u:Float,v:Float)=drawLine(color,Offset(x,y)*size.width,Offset(u,v)*size.width,2.dp.toPx(),StrokeCap.Round)
        line(.5f,.12f,.5f,.65f);line(.27f,.44f,.5f,.68f);line(.73f,.44f,.5f,.68f)
        line(.15f,.72f,.15f,.88f);line(.15f,.88f,.85f,.88f);line(.85f,.88f,.85f,.72f)
    }
}

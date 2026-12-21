package com.saif.downloader

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.mozilla.geckoview.*

internal class ExtensionActions(private val browser:GeckoBrowser):WebExtension.ActionDelegate,WebExtension.TabDelegate {
    private val defaults=mutableStateMapOf<String,WebExtension.Action>()
    private val overrides=mutableStateMapOf<Pair<String,GeckoSession>,WebExtension.Action>()
    var installedList by mutableStateOf(listOf<WebExtension>())
        private set
    private var extensions=listOf<WebExtension>()
    private var closed=false
    var popup by mutableStateOf<GeckoSession?>(null)
    var heading by mutableStateOf("")
    fun update(list:List<WebExtension>){
        if(closed)return
        installedList=list.filter{it.id!="media-bridge@android-downloader.local"}
        installedList.forEach{warmInstalled(it)}
        extensions=list.filter{it.metaData?.enabled==true && it.id!="media-bridge@android-downloader.local"}
        defaults.keys.retainAll(extensions.map{it.id}.toSet())
        overrides.keys.removeAll{key->extensions.none{it.id==key.first}}
        extensions.forEach { it.setActionDelegate(this);it.setTabDelegate(this) }
        browser.tabs.forEach{attach(it.session)}
    }
    fun attach(session:GeckoSession){
        extensions.forEach{session.webExtensionController.setActionDelegate(it,this)}
    }
    fun forget(session:GeckoSession){overrides.keys.removeAll{it.second===session}}
    fun close(){
        closed=true
        dismiss()
        extensions.forEach{it.setActionDelegate(null);it.setTabDelegate(null)}
        defaults.clear();overrides.clear();extensions=emptyList()
    }
    fun dismiss(){popup?.close();popup=null}
    override fun onBrowserAction(extension:WebExtension,session:GeckoSession?,action:WebExtension.Action){
        if(closed)return
        if(session==null)defaults[extension.id]=action else overrides[extension.id to session]=action
    }
    fun action(ext:WebExtension,session:GeckoSession):WebExtension.Action?{
        val base=defaults[ext.id]
        val local=overrides[ext.id to session]?:return base
        return if(base==null)local else local.withDefault(base)
    }
    override fun onTogglePopup(extension:WebExtension,action:WebExtension.Action):GeckoResult<GeckoSession>?{
        if(popup!=null){dismiss();return null}
        return onOpenPopup(extension,action)
    }
    override fun onOpenPopup(extension:WebExtension,action:WebExtension.Action):GeckoResult<GeckoSession>?{
        if(closed || (browser.current.privateMode && extension.metaData?.allowedInPrivateBrowsing!=true))return null
        dismiss()
        val view=GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(browser.current.privateMode).build())
        view.contentDelegate=object:GeckoSession.ContentDelegate{
            override fun onCloseRequest(session:GeckoSession){if(popup===session)dismiss()}
        }
        view.open(browser.runtime)
        heading=extension.metaData?.name?:extension.id
        popup=view
        return GeckoResult.fromValue(view)
    }
    override fun onNewTab(source:WebExtension,createDetails:WebExtension.CreateTabDetails):GeckoResult<GeckoSession>?{
        if(closed)return null
        dismiss()
        return browser.extensionTab()?.let{GeckoResult.fromValue(it)}
    }
    override fun onOpenOptionsPage(source:WebExtension){
        if(!closed)source.metaData?.optionsPageUrl?.let{dismiss();browser.newTab(it)}
    }
}

@Composable
internal fun ExtensionPopup(actions:ExtensionActions){
    val session=actions.popup?:return
    Dialog(onDismissRequest={actions.dismiss()},properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column{
                Row(Modifier.fillMaxWidth().height(54.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    TextButton(onClick={actions.dismiss()}){Text("Back")}
                    Text(actions.heading,style=MaterialTheme.typography.titleLarge)
                }
                key(session){AndroidView(factory={context->GeckoView(context).apply{setSession(session)}},modifier=Modifier.fillMaxSize())}
            }
        }
    }
}

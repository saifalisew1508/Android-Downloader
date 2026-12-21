package com.saif.downloader

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

@Composable
internal fun PageTools(browser:GeckoBrowser,settings:AppSettings,dialog:String,close:()->Unit){
    val tab=browser.current
    val context=LocalContext.current
    fun notifyUser(message:String){Toast.makeText(context,message,Toast.LENGTH_LONG).show()}
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")){uri->
        if(uri!=null)tab.session.saveAsPdf().accept({pdf->
            if(pdf==null)notifyUser("Page cannot be exported")
            else browser.fileScope.launch{
                val saved=runCatching{pdf.use{input->checkNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{input.copyTo(it)>0}}}.getOrDefault(false)
                withContext(Dispatchers.Main){notifyUser(if(saved)"PDF saved" else "PDF export failed")}
            }
        },{notifyUser("PDF export failed")})
    }
    if(dialog=="Collections"){
        var group by remember{mutableStateOf("Reading list")}
        val groups=remember{settings.values("collections")}
        val key="collection_"+group.trim()
        var pages by remember(key){mutableStateOf(settings.values(key))}
        AlertDialog(onDismissRequest=close,title={Text("Collections")},text={
            Column(Modifier.verticalScroll(rememberScrollState())){
                OutlinedTextField(group,{group=it.take(48)},singleLine=true,label={Text("Collection name")})
                groups.forEach{name->TextButton(onClick={group=name}){Text(name)}}
                HorizontalDivider()
                pages.forEach{url->Row{
                    TextButton(onClick={browser.navigate(url);close()},modifier=Modifier.weight(1f)){Text(url,maxLines=2)}
                    TextButton(onClick={pages=pages-url;settings.save(key,pages)}){Text("Remove")}
                }}
            }
        },confirmButton={
            TextButton(enabled=group.isNotBlank()&&validatedUrl(tab.url)!=null,onClick={
                settings.save("collections",listOf(group.trim())+groups)
                settings.save(key,listOf(tab.url)+pages);notifyUser("Saved to "+group.trim());close()
            }){Text("Save page")}
        },dismissButton={TextButton(onClick=close){Text("Close")}})
    }
    if(dialog=="Report site"){
        var issue by remember{mutableStateOf("")}
        val site=Uri.parse(tab.url).host.orEmpty()
        AlertDialog(onDismissRequest=close,title={Text("Report broken site")},text={
            Column{Text(site);OutlinedTextField(issue,{issue=it},label={Text("What went wrong?")})}
        },confirmButton={TextButton(enabled=issue.isNotBlank(),onClick={
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT,"Velox — $site\n$issue"),"Share report"));close()
        }){Text("Share report")}},dismissButton={TextButton(onClick=close){Text("Cancel")}})
    }
    LaunchedEffect(dialog){
        if(dialog !in listOf("Save PDF","Print","External app","Pin page"))return@LaunchedEffect
        runCatching{
            when(dialog){
                "Save PDF"->save.launch(safeFileName(tab.title.ifBlank{"Page"})+".pdf")
                "Print"->tab.session.printPageContent()
                "External app"->{
                    val view=Intent(Intent.ACTION_VIEW,Uri.parse(tab.url)).addCategory(Intent.CATEGORY_BROWSABLE)
                    val excluded=listOf("MainActivity","VeloxDefault","VeloxIce").map{android.content.ComponentName(context,context.packageName+"."+it)}
                    context.startActivity(Intent.createChooser(view,"Open in app").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,excluded.toTypedArray()))
                }
                "Pin page"->{
                    val manager=context.getSystemService(ShortcutManager::class.java)
                    val shortcut=ShortcutInfo.Builder(context,"site-"+tab.url.hashCode())
                        .setShortLabel(tab.title.ifBlank{Uri.parse(tab.url).host?:"Velox"}.take(36))
                        .setIcon(android.graphics.drawable.Icon.createWithResource(context,R.drawable.velox))
                        .setIntent(Intent(context,MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(tab.url))).build()
                    if(!manager.isRequestPinShortcutSupported || !manager.requestPinShortcut(shortcut,null))notifyUser("Launcher does not support pinned shortcuts")
                }
                else->Unit
            }
        }.onFailure{notifyUser("Unable to open this action")}
        close()
    }
}

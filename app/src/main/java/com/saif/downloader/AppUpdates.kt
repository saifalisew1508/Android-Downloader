package com.saif.downloader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest

private const val API="https://api.github.com/repos/saifalisew1508/Velox/releases/latest"
private fun connect(url:String,accept:String):HttpsURLConnection{
    val c=URL(url).openConnection() as HttpsURLConnection
    c.connectTimeout=15000
    c.readTimeout=30000
    c.setRequestProperty("User-Agent","Velox-Android-Updater")
    c.setRequestProperty("Accept",accept)
    return c
}
private suspend fun downloadApk(context:Context,release:ReleaseInfo,progress:(Int)->Unit):File=withContext(Dispatchers.IO){
    val dir=File(context.cacheDir,"updates").apply{mkdirs()}
    val target=File(dir,"Velox-${release.version}.apk")
    val temp=File.createTempFile("update",".apk",dir)
    val connection=connect(release.url,"application/octet-stream")
    try{
        val sha=MessageDigest.getInstance("SHA-256")
        require(connection.responseCode==200)
        connection.inputStream.use{src->temp.outputStream().buffered().use{out->
            var total=0L
            var previous=-1
            val buffer=ByteArray(65536)
            while(true){
                ensureActive()
                val n=src.read(buffer)
                if(n<0)break
                total+=n
                require(total<=release.bytes)
                sha.update(buffer,0,n)
                out.write(buffer,0,n)
                val pct=(total*100/release.bytes).toInt()
                if(pct!=previous){previous=pct;withContext(Dispatchers.Main){progress(pct)}}
            }
            require(total==release.bytes)
        }}
        require(sha.digest().joinToString(""){"%02x".format(it)}==release.digest)
        val pm=context.packageManager
        val old=pm.getPackageInfo(context.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        val next=requireNotNull(pm.getPackageArchiveInfo(temp.path,PackageManager.GET_SIGNING_CERTIFICATES))
        require(next.packageName==old.packageName&&next.longVersionCode>old.longVersionCode&&next.versionName==release.version)
        val keys=requireNotNull(old.signingInfo).apkContentsSigners.toSet()
        if(keys.isEmpty()||keys!=next.signingInfo?.apkContentsSigners?.toSet())throw SignerMismatch()
        require(temp.renameTo(target))
        target
    }finally{connection.disconnect();temp.delete()}
}
private fun installedSigners(context: Context): Set<String> {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    return requireNotNull(info.signingInfo).apkContentsSigners.map { signer ->
        MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) }
    }.toSet()
}

internal val LocalUpdateCheck=staticCompositionLocalOf<()->Unit>{{}}
@Composable internal fun Updates(content:@Composable ()->Unit){
    val context=LocalContext.current
    val prefs=remember{context.getSharedPreferences("updates",Context.MODE_PRIVATE)}
    val scope=rememberCoroutineScope()
    val current=remember{context.packageManager.getPackageInfo(context.packageName,0).versionName.orEmpty()}
    val direct=remember{context.packageManager.getPackageInfo(context.packageName,PackageManager.GET_PERMISSIONS)
        .requestedPermissions?.contains("android.permission.REQUEST_INSTALL_PACKAGES")==true}
    var offer by remember{mutableStateOf<ReleaseInfo?>(null)}
    var checking by remember{mutableStateOf(false)}
    var task by remember{mutableStateOf<Job?>(null)}
    var pct by remember{mutableIntStateOf(0)}
    var note by remember{mutableStateOf("")}
    var apk by remember{mutableStateOf<File?>(null)}
    fun install(){
        val file=apk?:return
        try{
            if(!context.packageManager.canRequestPackageInstalls()){note="Install permission was not granted.";return}
            val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            offer=null
        }catch(_:Exception){note="Android could not open the package installer."}
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){install()}
    fun check(manual:Boolean){
        if(checking||offer!=null||task!=null)return
        val now=System.currentTimeMillis()
        if(!manual && (now-prefs.getLong("last",0)) in 0L until 21600000L)return
        checking=true
        if(manual)note="Checking for updates…"
        scope.launch{
            try{
                val found=withContext(Dispatchers.IO){
                    val c=connect(API,"application/vnd.github+json")
                    try{
                        val data=c.inputStream.bufferedReader().use{it.readText()}
                        compatibleRelease(JSONObject(data), current, Build.SUPPORTED_ABIS.first(),
                            if (direct) installedSigners(context) else null)
                    }finally{c.disconnect()}
                }
                prefs.edit().putLong("last",now).apply()
                apk=null
                note=if(manual&&found==null)"Velox $current is up to date." else ""
                offer=found
            }catch(e:CancellationException){throw e}
            catch (_: MissingAndroidBuild) {
                prefs.edit().putLong("last", now).apply()
                if (manual) note = "A newer release exists, but no Android package is available for this device yet."
            }
            catch (_: SignerMismatch) {
                prefs.edit().putLong("last", now).apply()
                if (manual) note = "This release uses a different signing key. No APK was downloaded. Keep your current app and export links in Settings → Backup and restore."
            }
            catch(_:Exception){if(manual)note="Cannot check for updates. Please try again later."}
            finally{checking=false}
        }
    }
    LifecycleResumeEffect(Unit){check(false);onPauseOrDispose{}}
    CompositionLocalProvider(LocalUpdateCheck provides {check(true)}){content()}
    val release=offer
    if(note.isNotEmpty())AlertDialog(onDismissRequest={note=""},title={Text("Velox updates")},text={Text(note)},
        confirmButton={TextButton(onClick={note=""}){Text("OK")}})
    else if(release!=null)AlertDialog(onDismissRequest={if(task==null)offer=null},
        title={Text("Velox "+release.version+" available")},
        text={Text(when{
            task!=null->if(pct==100)"Verifying download…" else "Downloading · $pct%"
            !direct->"Update through Google Play."
            apk!=null->"Verified. Android will ask you to confirm installation."
            else->"Installed $current · Download ${release.bytes/1048576} MB from GitHub. Your current version stays installed until you approve the update."
        })},
        dismissButton={TextButton(onClick={task?.cancel();offer=null}){Text(if(task==null)"Later" else "Cancel")}},
        confirmButton={if(task==null)Button(onClick={
            if(!direct){
                runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id="+context.packageName)))}
                offer=null
            }else if(apk!=null){
                if(context.packageManager.canRequestPackageInstalls())install()
                else runCatching{permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+context.packageName)))}
                    .onFailure{note="Open Android settings to allow installs from Velox."}
            }else{
                pct=0
                task=scope.launch{
                    try{apk=downloadApk(context,release){pct=it}}
                    catch(e:CancellationException){throw e}
                    catch(_:SignerMismatch){offer=null;note="The signing certificate changed. Velox stopped the update to keep your installed app and data intact."}
                    catch(_:Exception){note="Update download or verification failed. Check your connection and free space."}
                    finally{task=null}
                }
            }
        }){Text(if(!direct)"Google Play" else if(apk==null)"Download" else "Install update")}})
}

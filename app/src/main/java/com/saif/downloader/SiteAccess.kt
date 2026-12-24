package com.saif.downloader

import android.Manifest.permission.*
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.webkit.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PermissionDelegate as Delegate
import org.mozilla.geckoview.GeckoResult

private val labels=mapOf(CAMERA to "Camera", RECORD_AUDIO to "Microphone",
    ACCESS_COARSE_LOCATION to "Location", ACCESS_FINE_LOCATION to "Location")

internal fun secureOrigin(raw:String?):String? = runCatching {
    val uri=java.net.URI(raw?:return null)
    if(!uri.scheme.equals("https",true)||uri.rawUserInfo!=null||uri.host==null)return null
    "https://"+uri.host.lowercase()+if(uri.port in listOf(-1,443))"" else ":"+uri.port
}.getOrNull()

// Device permission cannot substitute for consent from the current document.
internal class SiteAccess(private val activity:MainActivity){
    private val settings by lazy { AppSettings(activity) }
    private var pending:((Boolean)->Unit)?=null
    private var asking=false
    var browsing=false
    private fun usable()=!activity.isFinishing && !activity.isDestroyed && browsing &&
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    private fun granted(key:String)=activity.checkSelfPermission(key)==PackageManager.PERMISSION_GRANTED
    private fun has(keys:List<String>)=keys.all{granted(it)||(it==ACCESS_FINE_LOCATION&&granted(ACCESS_COARSE_LOCATION))}
    private val launcher=activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val done=pending
        pending=null
        done?.invoke(usable())
    }
    fun device(keys:List<String>,valid:()->Boolean,done:(Boolean)->Unit){
        if(!usable()||!valid()||pending!=null||keys.isEmpty()||keys.any{it !in labels ||
            !settings.flag("ask"+labels[it],true)})return done(false)
        if(has(keys))return done(true)
        val request=if(ACCESS_FINE_LOCATION in keys)keys+ACCESS_COARSE_LOCATION else keys
        pending={ok->done(ok && valid() && has(keys))}
        try{launcher.launch(request.distinct().toTypedArray())}
        catch(_:RuntimeException){pending=null;done(false)}
    }
    fun prompt(page:String?,requester:String?,keys:List<String>,valid:()->Boolean,done:(Boolean)->Unit){
        val origin=secureOrigin(requester)
        if(origin==null||origin!=secureOrigin(page)||asking||pending!=null||!usable()||!valid()||
            keys.isEmpty()||keys.any{it !in labels||!settings.flag("ask"+labels[it],true)})return done(false)
        asking=true
        val names=keys.map{labels.getValue(it)}.distinct().joinToString(" and ")
        AlertDialog.Builder(activity).setTitle("Allow access to $names?")
            .setMessage(origin).setNegativeButton("Block"){_,_->asking=false;done(false)}
            .setPositiveButton("Allow"){_,_->asking=false;device(keys,valid,done)}
            .setOnCancelListener{asking=false;done(false)}.show()
    }
}

internal class GeckoAccess(private val access:SiteAccess,private val tab:GeckoTab,private val active:()->Boolean):Delegate{
    private fun guard():()->Boolean{
        val generation=tab.generation
        return {active() && tab.generation==generation && tab.surface==TabSurface.WEB && secureOrigin(tab.url)!=null}
    }
    override fun onAndroidPermissionsRequest(session:GeckoSession,permissions:Array<out String>?,callback:Delegate.Callback){
        access.device(permissions?.toList().orEmpty(),guard()){if(it)callback.grant() else callback.reject()}
    }
    override fun onContentPermissionRequest(session:GeckoSession,perm:Delegate.ContentPermission):GeckoResult<Int>?{
        if(perm.permission!=Delegate.PERMISSION_GEOLOCATION)return null
        val result=GeckoResult<Int>()
        access.prompt(tab.url,perm.uri,listOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION),guard()){
            result.complete(if(it)Delegate.ContentPermission.VALUE_ALLOW else Delegate.ContentPermission.VALUE_DENY)
        }
        return result
    }
    override fun onMediaPermissionRequest(session:GeckoSession,uri:String,video:Array<out Delegate.MediaSource>?,
        audio:Array<out Delegate.MediaSource>?,callback:Delegate.MediaCallback){
        val camera=video?.firstOrNull{it.source==Delegate.MediaSource.SOURCE_CAMERA}
        val mic=audio?.firstOrNull{it.source==Delegate.MediaSource.SOURCE_MICROPHONE}
        if((video!=null&&camera==null)||(audio!=null&&mic==null))return callback.reject()
        val keys=listOfNotNull(camera?.let{CAMERA},mic?.let{RECORD_AUDIO})
        access.prompt(tab.url,uri,keys,guard()){if(it)callback.grant(camera,mic) else callback.reject()}
    }
}

internal class WebAccess(private val access:SiteAccess,private val view:WebView,private val token:()->Pair<Int,Int>):WebChromeClient(){
    private var media:PermissionRequest?=null
    private var geo=0
    override fun onPermissionRequestCanceled(request:PermissionRequest){if(request===media)media=null}
    override fun onPermissionRequest(request:PermissionRequest){
        if(media!=null||!view.isShown)return request.deny()
        val keys=request.resources.map{when(it){
            PermissionRequest.RESOURCE_VIDEO_CAPTURE->CAMERA
            PermissionRequest.RESOURCE_AUDIO_CAPTURE->RECORD_AUDIO
            else->return request.deny()
        }}
        media=request
        val start=token()
        access.prompt(view.url,request.origin.toString(),keys,{view.isShown&&start==token()&&media===request}){
            if(media===request){
                media=null
                if(it)request.grant(request.resources) else request.deny()
            }
        }
    }
    override fun onGeolocationPermissionsHidePrompt(){geo++}
    override fun onGeolocationPermissionsShowPrompt(origin:String,callback:GeolocationPermissions.Callback){
        val start=token()
        val id=++geo
        access.prompt(view.url,origin,listOf(ACCESS_COARSE_LOCATION,ACCESS_FINE_LOCATION),{view.isShown&&start==token()&&geo==id}){
            if(id==geo)callback.invoke(origin,it,false)
        }
    }
}

package com.saif.downloader

import android.content.Context
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import coil.imageLoader
import coil.request.ImageRequest
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.roundToInt

private val movies=setOf("mp4","webm","m4v","mov","mkv")
private val pictures=setOf("jpg","jpeg","png","webp","avif","heic","bmp")
internal fun isMovie(name:String)=extension(name) in movies
internal fun asset(name:String)="file:///android_asset/"+Uri.encode(name)
private fun extension(name:String)=name.substringAfterLast('.',"").lowercase()

@Composable internal fun MediaChoices(settings:AppSettings){
    val state=LocalScene.current
    val context=LocalContext.current
    var custom by remember{mutableStateOf(settings.choice("personalWall",""))}
    var importing by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    fun select(key:String){state.name=key;settings.choose("wallpaper",key)}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null && uri.scheme=="content")scope.launch{
            importing=true
            try{
                val path=withContext(Dispatchers.IO){
                    val resolver=context.contentResolver
                    val video=resolver.getType(uri)?.startsWith("video/")==true
                    val dir=File(context.filesDir,"wallpapers").apply{mkdirs()}
                    val dest=File.createTempFile("wall-",if(video)".mp4" else ".jpg",dir)
                    try{
                        resolver.openInputStream(uri)!!.use{src->dest.outputStream().use{out->
                            val buf=ByteArray(65536)
                            var total=0L
                            while(true){
                                ensureActive()
                                val n=src.read(buf)
                                if(n<0)break
                                total+=n
                                require(total<=256L*1024*1024)
                                out.write(buf,0,n)
                            }
                        }}
                        if(video){
                            val probe=android.media.MediaMetadataRetriever()
                            try{
                                probe.setDataSource(dest.absolutePath)
                                require(probe.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)=="yes")
                            }finally{probe.release()}
                        }else{
                            val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                            android.graphics.BitmapFactory.decodeFile(dest.absolutePath,opts)
                            require(opts.outWidth>0&&opts.outHeight>0)
                        }
                        Uri.fromFile(dest).toString()
                    }catch(e:Exception){dest.delete();throw e}
                }
                val previous=custom
                custom=path
                settings.choose("personalWall",path)
                select(path)
                removeCopy(context,previous)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){android.widget.Toast.makeText(context,"Choose a readable photo or video under 256 MB",1).show()}
            finally{importing=false}
        }
    }
    Button(enabled=!importing,onClick={pick.launch(arrayOf("image/*","video/*"))}){
        Text(if(importing)"Importing…" else "Choose photo or video")
    }
    if(custom.isNotEmpty())Row{
        TextButton(onClick={select(custom)}){Text(if(state.name==custom)"✓ My background" else "My background")}
        TextButton(enabled=!importing,onClick={
            if(state.name==custom)select("Tide")
            removeCopy(context,custom);custom="";settings.choose("personalWall","")
        }){Text("Remove")}
    }
    val bundled=remember{context.assets.list("").orEmpty().filter{extension(it) in movies+pictures}.sorted()}
    bundled.forEach{name->
        TextButton(onClick={select(asset(name))}){Text((if(state.name==asset(name))"✓ " else "")+name)}
    }
    Text("Photos and videos fill the screen. Videos loop silently. A new import replaces your local copy.",style=MaterialTheme.typography.bodySmall)
}

private fun removeCopy(context:Context,raw:String){
    val path=Uri.parse(raw).path?:return
    val file=File(path)
    if(file.parentFile==File(context.filesDir,"wallpapers"))file.delete()
}

internal fun DrawScope.wallFrame(frame:ImageBitmap,dark:Boolean){
    val scale=maxOf(size.width/frame.width,size.height/frame.height)
    val w=(frame.width*scale).roundToInt()
    val h=(frame.height*scale).roundToInt()
    drawImage(frame,dstOffset=IntOffset((size.width.toInt()-w)/2,(size.height.toInt()-h)/2),dstSize=IntSize(w,h))
    wallShade(dark)
}
internal fun DrawScope.wallShade(dark:Boolean){
    drawRect(if(dark)Color(0x42041120) else Color(0x62f5f8ff))
}

@Composable internal fun wallpaperFrame(name:String,play:Boolean,enabled:Boolean):State<ImageBitmap?>{
    val context=LocalContext.current
    val scene=LocalScene.current
    val frame=remember(name){mutableStateOf<ImageBitmap?>(null)}
    if(!enabled||!name.startsWith("file:"))return frame
    fun failed(){android.widget.Toast.makeText(context,"Background unavailable. Choose another file in Customize.",1).show()}
    if(extension(name) !in movies){
        LaunchedEffect(name){
            if(frame.value==null){
                val result=context.imageLoader.execute(ImageRequest.Builder(context).data(Uri.parse(name))
                    .size(1920,2400).allowHardware(false).build())
                frame.value=result.drawable?.toBitmap()?.asImageBitmap()
                if(frame.value==null)failed()
            }
        }
        return frame
    }
    var resumed by remember{mutableStateOf(false)}
    LifecycleResumeEffect(Unit){resumed=true;onPauseOrDispose{resumed=false}}
    if(resumed && (play||frame.value==null))key(name){
        val texture=remember{TextureView(context)}
        var ratio by remember{mutableFloatStateOf(1f)}
        var viewport by remember{mutableStateOf(IntSize.Zero)}
        // Only the muted wallpaper decoder feeds this texture. No page or display capture.
        AndroidView(factory={texture},modifier=Modifier.fillMaxSize().onSizeChanged{viewport=it},update={
            val w=viewport.width.toFloat()
            val h=viewport.height.toFloat()
            if(w>0f&&h>0f)it.setTransform(android.graphics.Matrix().apply{
                setScale(maxOf(1f,ratio*h/w),maxOf(1f,w/(h*ratio)),w/2,h/2)
            })
        })
        DisposableEffect(name){
            val player=ExoPlayer.Builder(context).build()
            player.volume=0f
            player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build()
            player.repeatMode=Player.REPEAT_MODE_ONE
            player.setVideoTextureView(texture)
            player.addListener(object:Player.Listener{
                override fun onPlayerError(error:PlaybackException){failed()}
                override fun onVideoSizeChanged(videoSize:VideoSize){
                    val aspect=videoSize.width*videoSize.pixelWidthHeightRatio/videoSize.height.coerceAtLeast(1)
                    ratio=aspect.coerceIn(.25f,4f)
                    texture.tag=true
                }
            })
            player.setMediaItem(MediaItem.fromUri(name))
            player.prepare()
            player.play()
            onDispose{player.release()}
        }
        LaunchedEffect(texture){
            while(isActive){
                delay(50)
                if((scene.pauseWallpaperSampling && frame.value!=null)||texture.tag!=true||viewport.height<=0||viewport.width<=0)continue
                val aspect=viewport.width.toFloat()/viewport.height
                val w=(640*minOf(1f,aspect)).roundToInt()
                val h=(w/aspect).roundToInt()
                if(texture.isAvailable&&w>0&&h>0)texture.getBitmap(w,h)?.let{frame.value=it.asImageBitmap()}
            }
        }
    }
    return frame
}

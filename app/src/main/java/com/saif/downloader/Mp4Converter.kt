package com.saif.downloader

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

private suspend fun publishMp4(context:Context,file:File):Uri=withContext(Dispatchers.IO){
    require(file.isFile&&file.length()>0){"Conversion produced no file"}
    val resolver=context.contentResolver
    val output=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
        put(MediaStore.MediaColumns.DISPLAY_NAME,"converted-"+System.currentTimeMillis()+".mp4")
        put(MediaStore.MediaColumns.MIME_TYPE,"video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Velox")
        put(MediaStore.MediaColumns.IS_PENDING,1)
    })?:error("Could not create output file")
    try{
        resolver.openOutputStream(output)?.use{out->
            file.inputStream().use{input->
                val buffer=ByteArray(65536)
                while(true){coroutineContext.ensureActive();val n=input.read(buffer);if(n<0)break;out.write(buffer,0,n)}
            }
        }?:error("Could not write output file")
        resolver.update(output,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
        output
    }catch(e:Exception){resolver.delete(output,null,null);throw e}
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun Mp4Converter(initial:Uri?,onDismiss:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var input by remember { mutableStateOf(initial) }
    var output by remember { mutableStateOf<Uri?>(null) }
    var status by remember { mutableStateOf("Choose a local video file.") }
    var progress by remember { mutableStateOf<Float?>(null) }
    var busy by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var transformer by remember { mutableStateOf<Transformer?>(null) }
    var temporary by remember { mutableStateOf<File?>(null) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){input=uri;output=null;status="Video selected"}
    }
    fun clean(){temporary?.delete();temporary=null;transformer=null;busy=false;publishing=false;progress=null}
    var fast by remember{mutableStateOf(true)}
    fun start(){
        val uri=input?:return
        if(uri.scheme!="content"&&uri.scheme!="file"){status="Only local files are supported";return}
        if(busy)return
        output=null;busy=true;status="Converting to MP4…";progress=null
        try{
            val file=File(context.cacheDir,"export-"+java.util.UUID.randomUUID()+".mp4")
            temporary=file
            if(fast){
                publishing=true
                status="Copying compatible tracks without re-encoding…"
                scope.launch{
                    try{
                        if(remuxLocal(context,uri,file)){
                            output=publishMp4(context,file)
                            status="Saved in Downloads / Velox"
                        }else{
                            fast=false
                            status="Track copy unavailable. Tap Convert to use H.264 / AAC."
                        }
                    }catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;status="Could not save the MP4"}
                    finally{clean()}
                }
                return
            }
            val listener=object:Transformer.Listener{
                override fun onCompleted(composition:Composition,exportResult:ExportResult){
                    transformer=null;publishing=true;status="Saving converted video…"
                    scope.launch{
                        try{output=publishMp4(context,file);status="Saved in Downloads / Velox"}
                        catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;status=e.message?:"Could not save MP4"}
                        finally{clean()}
                    }
                }
                override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){
                    status="Conversion failed: "+(exportException.message?:"Unsupported input or device codec")
                    clean()
                }
            }
            val t=Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(listener).build()
            transformer=t
            t.start(EditedMediaItem.Builder(MediaItem.fromUri(uri)).build(),file.absolutePath)
        }catch(e:Exception){status=e.message?:"Could not start conversion";clean()}
    }
    LaunchedEffect(transformer){
        val t=transformer?:return@LaunchedEffect
        val holder=ProgressHolder()
        while(true){
            if(t.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE)progress=holder.progress.coerceIn(0,100)/100f
            delay(400)
        }
    }
    DisposableEffect(Unit){onDispose{transformer?.cancel();if(!publishing)temporary?.delete()}}
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("Convert to MP4")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Text("Fast MP4 · copy tracks",Modifier.weight(1f))
                Switch(fast,{fast=it},enabled=!busy)
            }
            Text(if(fast)"Preserves original video and audio codecs." else "Re-encode to H.264 video and AAC audio.",style=MaterialTheme.typography.bodySmall)
            Text(if(input==null)"No video selected" else "Local video selected",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={picker.launch(arrayOf("video/*","application/octet-stream"))},enabled=!busy){Text("Choose video")}
            if(busy){val p=progress;if(p==null)LinearProgressIndicator(Modifier.fillMaxWidth())else LinearProgressIndicator(progress={p},modifier=Modifier.fillMaxWidth())}
            Text(status,style=MaterialTheme.typography.bodySmall)
            if(busy)Text("Keep this screen open until conversion finishes.",style=MaterialTheme.typography.bodySmall)
            output?.let{uri->TextButton(onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{status="No video player available"}}){Text("Open converted video")}}
        }
    },confirmButton={Button(onClick={start()},enabled=input!=null&&!busy){Text("Convert")}},
    dismissButton={TextButton(enabled=!publishing,onClick={if(busy){transformer?.cancel();clean();status="Conversion cancelled"}else onDismiss()}){Text(if(busy)"Cancel" else "Close")}})
}

@androidx.annotation.OptIn(UnstableApi::class)
suspend fun autoExportMp4(context:Context,uri:Uri):Uri {
    val file=File(context.cacheDir,"auto-"+java.util.UUID.randomUUID()+".mp4")
    try {
        if(remuxLocal(context,uri,file))return publishMp4(context,file)
        withContext(Dispatchers.Main){
            kotlinx.coroutines.suspendCancellableCoroutine<Unit>{ continuation->
                val listener=object:Transformer.Listener{
                    override fun onCompleted(composition:Composition,exportResult:ExportResult){
                        if(continuation.isActive)continuation.resumeWith(Result.success(Unit))
                    }
                    override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){
                        if(continuation.isActive)continuation.resumeWith(Result.failure(exportException))
                    }
                }
                val transformer=Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(listener).build()
                continuation.invokeOnCancellation{android.os.Handler(android.os.Looper.getMainLooper()).post{transformer.cancel()}}
                try{transformer.start(EditedMediaItem.Builder(MediaItem.fromUri(uri)).build(),file.absolutePath)}
                catch(e:Exception){if(continuation.isActive)continuation.resumeWith(Result.failure(e))}
            }
        }
        return publishMp4(context,file)
    }finally{file.delete()}
}

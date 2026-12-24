package com.saif.downloader

import android.Manifest.permission.RECORD_AUDIO
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable internal fun rememberVoiceInput(onText:(String)->Unit):()->Unit{
    val context=LocalContext.current
    val callback by rememberUpdatedState(onText)
    var recognizer by remember{mutableStateOf<SpeechRecognizer?>(null)}
    val intent=remember{Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)}
    fun notifyUser(text:String){android.widget.Toast.makeText(context,text,1).show()}
    fun stop(){val old=recognizer;recognizer=null;old?.destroy()}
    LifecycleResumeEffect(Unit){onPauseOrDispose{stop()}}
    val system=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf{it.isNotBlank()}?.let(callback)
    }
    if(recognizer!=null)AlertDialog(onDismissRequest={stop()},title={Text("Listening…")},
        text={Text("Speak your search. Voice recognition runs on this device.")},
        confirmButton={TextButton(onClick={stop()}){Text("Cancel")}})
    val mic=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed->
        if(!allowed)notifyUser("Microphone access denied. Review Velox permissions in Android settings.")
        else if(Build.VERSION.SDK_INT>=31)try{
            val local=SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer=local
            local.setRecognitionListener(object:RecognitionListener{
                override fun onReadyForSpeech(params:Bundle?){}
                override fun onBeginningOfSpeech(){}
                override fun onRmsChanged(rmsdB:Float){}
                override fun onBufferReceived(buffer:ByteArray?){}
                override fun onEndOfSpeech(){}
                override fun onEvent(eventType:Int,params:Bundle?){}
                override fun onPartialResults(partialResults:Bundle?){}
                override fun onError(error:Int){
                    if(recognizer!==local)return
                    stop()
                    notifyUser("Could not hear speech or language pack unavailable")
                }
                override fun onResults(results:Bundle?){
                    if(recognizer!==local)return
                    stop()
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                        ?.takeIf{it.isNotBlank()}?.let(callback)
                }
            })
            local.startListening(intent)
        }catch(_:RuntimeException){stop();notifyUser("On-device voice search unavailable")}
    }
    return {
        try{
            if(Build.VERSION.SDK_INT>=31&&SpeechRecognizer.isOnDeviceRecognitionAvailable(context))mic.launch(RECORD_AUDIO)
            else system.launch(intent)
        }catch(_:RuntimeException){notifyUser("Voice search unavailable")}
    }
}

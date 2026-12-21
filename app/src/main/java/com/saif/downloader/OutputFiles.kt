package com.saif.downloader

import android.content.Context
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File

internal fun createOutput(context:Context,location:String,filename:String,mime:String):Uri{
    val resolver=context.contentResolver
    val name=safeFileName(filename)
    if(location.startsWith("content:")){
        val tree=Uri.parse(location)
        val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(resolver,parent,mime,name)?:error("Select a writable download folder")
    }
    if(location=="In-app"){
        val dir=checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
        var file=File(dir,name)
        var number=1
        while(!file.createNewFile())file=File(dir,"("+number++ +") "+name)
        return androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".files",file)
    }
    val (collection,path)=when(if(location=="Media library")mime.substringBefore("/") else ""){
        "video"->MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        "audio"->MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
        "image"->MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
        else->MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS+"/Velox"
    }
    return checkNotNull(resolver.insert(collection,ContentValues().apply{
        put(MediaStore.MediaColumns.DISPLAY_NAME,name)
        put(MediaStore.MediaColumns.MIME_TYPE,mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH,path)
        put(MediaStore.MediaColumns.IS_PENDING,1)
    })){"Cannot create download"}
}

internal fun finishOutput(context:Context,uri:Uri){
    if(uri.authority==MediaStore.AUTHORITY)check(context.contentResolver.update(uri,ContentValues().apply{
        put(MediaStore.MediaColumns.IS_PENDING,0)
    },null,null)>0){"Could not publish download"}
}

internal fun removeOutput(context:Context,uri:Uri){
    val resolver=context.contentResolver
    try{
        if(DocumentsContract.isDocumentUri(context,uri)){
            check(DocumentsContract.deleteDocument(resolver,uri)){"Could not delete file"}
        }else{
            val deleted=resolver.delete(uri,null,null)
            if(deleted==0)check(resolver.openFileDescriptor(uri,"r")?.use{false}?:true){"Could not delete file"}
        }
    }catch(_:java.io.FileNotFoundException){
        // Already removed outside Velox.
    }
}

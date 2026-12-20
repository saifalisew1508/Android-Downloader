package com.saif.downloader

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.widget.RemoteViews

class VeloxWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context, manager:AppWidgetManager, ids:IntArray){
        val intent=Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEARCH)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val click=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.updateAppWidget(ids,RemoteViews(context.packageName,R.layout.velox_search).apply{
            setOnClickPendingIntent(R.id.searchVelox,click)
        })
    }
}

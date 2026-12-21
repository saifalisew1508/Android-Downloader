package com.saif.downloader

import android.content.Context
import android.text.InputType
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import org.mozilla.geckoview.GeckoView

// Preserve the native editor, particularly password, number and multilingual input.
internal fun searchInputFlags(input:Int,options:Int,compatibility:Boolean):Int{
    if(!compatibility || (input and InputType.TYPE_MASK_CLASS)!=InputType.TYPE_CLASS_TEXT)return input
    val variation=input and InputType.TYPE_MASK_VARIATION
    if(variation!=InputType.TYPE_TEXT_VARIATION_NORMAL && variation!=InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT)return input
    if((options and EditorInfo.IME_MASK_ACTION)!=EditorInfo.IME_ACTION_SEARCH)return input
    return (input and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT.inv()) or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
}

internal class PageInput(context:Context):GeckoView(context){
    var compatibleSearch=true
    var privateTab=false
    var leaveToolbar:()->Unit={}
    private var rebind=false
    init{
        isFocusable=true
        isFocusableInTouchMode=true
    }

    fun beforeSwitch(){
        if(isFocused)clearFocus()
        rebind=true
    }

    override fun dispatchTouchEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_DOWN){
            leaveToolbar()
            if(!isFocused)requestFocus()
            val owner=session
            val changed=rebind
            rebind=false
            post{
                if(owner!=null&&session===owner&&isAttachedToWindow&&hasWindowFocus()&&isFocused){
                    val ime=context.getSystemService(InputMethodManager::class.java)
                    if(changed||!ime.isActive(this))ime.restartInput(this)
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onCreateInputConnection(outAttrs:EditorInfo):InputConnection?{
        val connection=super.onCreateInputConnection(outAttrs)?:return null
        outAttrs.inputType=searchInputFlags(outAttrs.inputType,outAttrs.imeOptions,compatibleSearch)
        if(privateTab)outAttrs.imeOptions=outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }
}

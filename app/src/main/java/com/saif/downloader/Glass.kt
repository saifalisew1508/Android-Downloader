package com.saif.downloader

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.*
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

internal class Optics(settings:AppSettings){
    var dispersion by mutableFloatStateOf(settings.choice("glassDispersion","55").toFloatOrNull()?.coerceIn(0f,100f)?:55f)
    var transparency by mutableFloatStateOf(settings.choice("glassTransparency","100").toFloatOrNull()?.coerceIn(0f,100f)?:100f)
    var edge by mutableFloatStateOf(settings.choice("glassEdge","5").toFloatOrNull()?.coerceIn(0f,35f)?:5f)
    var shine by mutableFloatStateOf(settings.choice("glassShine","82").toFloatOrNull()?.coerceIn(0f,100f)?:82f)
    var depth by mutableFloatStateOf(settings.choice("glassDepth","78").toFloatOrNull()?.coerceIn(0f,100f)?:78f)
    var blur by mutableFloatStateOf(settings.choice("glassBlur","0").toFloatOrNull()?.coerceIn(0f,24f)?:0f)
    var refraction by mutableFloatStateOf(settings.choice("glassBend","85").toFloatOrNull()?.coerceIn(0f,100f)?:85f)
}
internal val LocalOptics=staticCompositionLocalOf<Optics>{error("Missing optics")}
internal data class Backdrop(val bitmap:ImageBitmap,val origin:Offset,val bounds:IntSize)
internal val LocalBackdrop=compositionLocalOf<Backdrop?>{null}

internal val LocalGlass=staticCompositionLocalOf{true}
internal val LocalGlassChoice=staticCompositionLocalOf<MutableState<Boolean>>{error("Missing glass preference")}

@Composable
fun GlassScene(dark:Boolean,settings:AppSettings,active:Boolean,content:@Composable BoxScope.()->Unit){
    val context=LocalContext.current
    val enabled=remember{mutableStateOf(settings.flag("liquid",true))}
    val power=remember{context.getSystemService(PowerManager::class.java)}
    var saving by remember{mutableStateOf(power.isPowerSaveMode)}
    DisposableEffect(context){
        val receiver=object:android.content.BroadcastReceiver(){
            override fun onReceive(ctx:Context,intent:android.content.Intent){saving=power.isPowerSaveMode}
        }
        androidx.core.content.ContextCompat.registerReceiver(context,receiver,android.content.IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose{context.unregisterReceiver(receiver)}
    }
    val optics=remember(settings){Optics(settings)}
    CompositionLocalProvider(LocalOptics provides optics,LocalGlassChoice provides enabled,LocalGlass provides (enabled.value&&!saving&&LocalView.current.isHardwareAccelerated)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
            Scene(settings,dark,saving,active,content)
        }
    }
}

// Displace the backdrop before drawing native text and the independently sized outline.
@Composable
internal fun Modifier.lens(radius:Int=24,tint:Color=MaterialTheme.colorScheme.surface,opacity:Float=.74f,elevation:Int=3,crystal:Boolean=false):Modifier{
    val shape=RoundedCornerShape(radius.dp)
    if(!LocalGlass.current)return clip(shape).background(tint)
    val fill=glassFill(LocalOptics.current.transparency,opacity)
    val dark=tint.luminance()<.38f
    val edgeDp=LocalOptics.current.edge/10f
    val luster=LocalOptics.current.shine/100f
    val image=LocalBackdrop.current
    val plane=LocalPlane.current
    val scene=LocalScene.current
    val useLens=Build.VERSION.SDK_INT>=31 && !crystal && (image!=null || plane!=null)
    var location by remember{mutableStateOf(Offset.Zero)}
    var bounds by remember{mutableStateOf(IntSize.Zero)}
    val layer=if(useLens)rememberGraphicsLayer()else null
    val optics=LocalOptics.current
    val pad=if(useLens)with(androidx.compose.ui.platform.LocalDensity.current){
        minOf(radius*.18f+optics.blur,24f).dp.roundToPx()
    }else 0
    val effect=if(useLens&&Build.VERSION.SDK_INT>=31)glassEffect(bounds,radius,pad)else null
    val tracking=if(useLens)Modifier.onGloballyPositioned{
        location=it.positionOnScreen()
        bounds=it.size
    } else Modifier
    return then(tracking).clip(shape).drawWithCache{
            val r=radius.dp.toPx().coerceAtMost(size.minDimension/2)
            val edge=Brush.linearGradient(listOf(
                Color(0xfff8fdff).copy(alpha=.75f),Color(0xffd9eeff).copy(alpha=.11f),
                Color(0xff94bcff).copy(alpha=.23f),Color(0xfff3fbff).copy(alpha=.8f)),
                Offset.Zero,Offset(size.width,size.height))
            val px=edgeDp.dp.toPx()
            val glint=Brush.radialGradient(listOf(Color.White,Color.Transparent),
                Offset(size.width*.14f,0f),maxOf(1f,size.minDimension*.80f))
            val bounce=Brush.radialGradient(listOf(Color(0xffe1f7ff),Color.Transparent),
                Offset(size.width*.86f,size.height),maxOf(1f,size.minDimension*.68f))
            // In a web sheet the page is a separate surface. Draw a
            // highlight only when tint is requested. Never read pixels from the page.
            val ice=if(crystal)Brush.linearGradient(listOf(
                Color(0xffe4f9ff).copy(alpha=if(dark).21f else .43f),Color.Transparent,
                Color(0xff739dff).copy(alpha=.19f),Color.Transparent),
                Offset.Zero,Offset(size.width*.84f,size.height*1.45f)) else null
            val rim=Stroke(px)
            val extent=IntSize(size.width.toInt()+2*pad,size.height.toInt()+2*pad)
            val margin=Offset(pad.toFloat(),pad.toFloat())
            val fallback=!useLens || Build.VERSION.SDK_INT<33 || effect==null || fill>.5f
            val shoulder=Brush.linearGradient(listOf(Color.White,Color.Transparent,
                Color(0xff081838).copy(alpha=.56f),Color.Transparent,Color(0xffc6edff)),
                Offset.Zero,Offset(size.width,size.height))
            onDrawWithContent{
                if(layer!=null&&size.minDimension>0f){
                    layer.renderEffect=effect
                    layer.record(size=extent){
                        if(image!=null){
                            val shift=image.origin-location+margin
                            translate(shift.x,shift.y){drawImage(image.bitmap,dstSize=image.bounds)}
                        }else if(plane!=null){
                            val shift=scene.origin-location+margin
                            translate(shift.x,shift.y){drawLayer(plane)}
                        }
                    }
                    translate(-margin.x,-margin.y){drawLayer(layer)}
                }
                if(fill>0f)drawRect(tint.copy(alpha=fill))
                if(ice!=null && fill>0f)drawRect(ice,alpha=fill)
                if(fallback && r>0f && luster>0f){
                    // Soft reflections for surfaces without a usable wallpaper.
                    for(i in 1..6){
                        val width=r*.12f*i
                        drawRoundRect(shoulder,cornerRadius=CornerRadius(r),style=Stroke(width),
                            alpha=luster*.048f*(7-i)/6f)
                    }
                }
                if(fallback && r>0f && luster>0f && px>0f){
                    val gloss=Stroke(px*1.6f)
                    drawRoundRect(glint,cornerRadius=CornerRadius(r),style=gloss,alpha=luster)
                    drawRoundRect(bounce,cornerRadius=CornerRadius(r),style=gloss,alpha=luster*.86f)
                }
                drawContent()
                if(fallback&&px>0f&&size.minDimension>px)drawRoundRect(edge,Offset(px/2,px/2),Size(size.width-px,size.height-px),
                    CornerRadius((r-px/2).coerceAtLeast(0f)),style=rim)
            }
        }
}

@Composable
fun GlassPanel(modifier:Modifier=Modifier,radius:Int=20,content:@Composable BoxScope.()->Unit){
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface){
        Box(modifier.lens(radius),content=content)
    }
}

// Record only Compose content, never read website pixels or capture the display.
@Composable
internal fun GlassHeaderScreen(header:@Composable ()->Unit,body:@Composable ColumnScope.(Modifier)->Unit){
    Column(Modifier.fillMaxSize()){
        Box(if(LocalGlass.current)Modifier.padding(8.dp).lens(28) else Modifier.fillMaxWidth()){header()}
        body(Modifier)
    }
}

@Composable
internal fun Modifier.glassRow():Modifier = if(!LocalGlass.current)this else
    padding(horizontal=12.dp,vertical=5.dp).glassMotion().lens(28,MaterialTheme.colorScheme.surfaceVariant,.48f,4)

// Track the touch in the initial pass so normal clicks, scrolling and dragging keep ownership.
@Composable
internal fun Modifier.glassMotion():Modifier{
    if(!LocalGlass.current||!android.animation.ValueAnimator.areAnimatorsEnabled())return this
    var held by remember{mutableStateOf(false)}
    var point by remember{mutableStateOf(Offset.Zero)}
    val pressure=animateFloatAsState(if(held)1f else 0f,
        animationSpec=if(held)tween(90)else spring(dampingRatio=.49f,stiffness=480f),label="Glass pressure")
    return pointerInput(Unit){
        awaitEachGesture{
            val start=awaitFirstDown(false,PointerEventPass.Initial)
            held=true
            point=start.position
            try{
                do{
                    val e=awaitPointerEvent(PointerEventPass.Initial)
                    val finger=e.changes.firstOrNull{it.id==start.id}?:break
                    point=finger.position
                    if(point.y !in 0f..size.height.toFloat()||point.x !in 0f..size.width.toFloat())break
                }while(finger.pressed)
            }finally{held=false}
        }
    }.graphicsLayer{
        val p=pressure.value
        scaleX=1f+.021f*p
        scaleY=1f-.044f*p
        rotationY=(point.x/size.width.coerceAtLeast(1f)-.5f)*5f*p
        rotationX=(.5f-point.y/size.height.coerceAtLeast(1f))*6f*p
        cameraDistance=22*density
    }.drawWithContent{
        drawContent()
        val intensity=pressure.value.coerceIn(0f,1f)
        if(intensity>.01f&&size.minDimension>0){
            val spot=Brush.radialGradient(
                0f to Color.White.copy(alpha=.17f*intensity),
                .54f to Color.Transparent,
                .71f to Color(0xffc7efff).copy(alpha=.13f*intensity),
                1f to Color.Transparent,
                center=point,radius=size.minDimension*(.24f+intensity))
            drawRoundRect(spot,cornerRadius=CornerRadius(size.minDimension/2))
        }
    }
}

@androidx.annotation.RequiresApi(31)
@Composable
private fun glassEffect(bounds:IntSize,radius:Int,pad:Int):androidx.compose.ui.graphics.RenderEffect?{
    val optics=LocalOptics.current
    val blur=with(androidx.compose.ui.platform.LocalDensity.current){optics.blur.dp.toPx()}
    val r=with(androidx.compose.ui.platform.LocalDensity.current){radius.dp.toPx()}.coerceAtMost(minOf(bounds.width,bounds.height)/2f)
    val bend=optics.refraction/100f
    val depth=optics.depth/100f
    val shine=optics.shine/100f
    val rim=with(androidx.compose.ui.platform.LocalDensity.current){(optics.edge/10f).dp.toPx()}
    val separation=optics.dispersion/100f
    return remember(bounds,r,blur,bend,depth,shine,rim,pad,separation){
        if(r<=0f)return@remember null
        val soft=if(blur>0f)android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP) else null
        val lens=if(Build.VERSION.SDK_INT>=33&&(bend*depth>0f||shine>0f||rim>0f))
            try{Refraction.effect(bounds,r,bend,depth,shine,rim,pad,separation)}catch(_:IllegalArgumentException){null}
        else null
        when{
            lens!=null&&soft!=null->android.graphics.RenderEffect.createChainEffect(lens,soft)
            else->lens?:soft
        }?.asComposeRenderEffect()
    }
}

@androidx.annotation.RequiresApi(33)
private object Refraction {
    private val shader by lazy {
        try { android.graphics.RuntimeShader(LIQUID_LENS) }
        catch(e:IllegalArgumentException){
            android.util.Log.w("VeloxGlass","Using fallback reflections",e)
            null
        }
    }
    fun effect(bounds:IntSize,r:Float,bend:Float,depth:Float,shine:Float,rim:Float,pad:Int,separation:Float):android.graphics.RenderEffect?{
        val shader=this.shader?:return null
        shader.setFloatUniform("bounds",bounds.width.toFloat(),bounds.height.toFloat())
        shader.setFloatUniform("pad",pad.toFloat())
        shader.setFloatUniform("separation",separation)
        shader.setFloatUniform("radius",r)
        shader.setFloatUniform("strength",bend)
        shader.setFloatUniform("depth",depth)
        shader.setFloatUniform("shine",shine)
        shader.setFloatUniform("rim",rim)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"source")
    }
}

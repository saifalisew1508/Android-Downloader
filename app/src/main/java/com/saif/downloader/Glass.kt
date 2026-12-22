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
    var edge by mutableFloatStateOf(settings.choice("glassEdge","10").toFloatOrNull()?.coerceIn(0f,35f)?:10f)
    var shine by mutableFloatStateOf(settings.choice("glassShine","65").toFloatOrNull()?.coerceIn(0f,100f)?:65f)
    var depth by mutableFloatStateOf(settings.choice("glassDepth","50").toFloatOrNull()?.coerceIn(0f,100f)?:50f)
    var blur by mutableFloatStateOf(settings.choice("glassBlur","6").toFloatOrNull()?.coerceIn(0f,24f)?:6f)
    var refraction by mutableFloatStateOf(settings.choice("glassBend","65").toFloatOrNull()?.coerceIn(0f,100f)?:65f)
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
internal fun Modifier.lens(radius:Int=24,tint:Color=MaterialTheme.colorScheme.surface,opacity:Float=.74f,elevation:Int=3):Modifier{
    val shape=RoundedCornerShape(radius.dp)
    if(!LocalGlass.current)return clip(shape).background(tint)
    val dark=tint.luminance()<.38f
    val edgeDp=LocalOptics.current.edge/10f
    val luster=LocalOptics.current.shine/100f
    val depth=LocalOptics.current.depth/100f
    val image=LocalBackdrop.current
    val plane=LocalPlane.current
    val scene=LocalScene.current
    val useLens=Build.VERSION.SDK_INT>=31 && (image!=null || plane!=null)
    var location by remember{mutableStateOf(Offset.Zero)}
    var bounds by remember{mutableStateOf(IntSize.Zero)}
    val layer=if(useLens)rememberGraphicsLayer()else null
    val effect=if(useLens&&Build.VERSION.SDK_INT>=31)glassEffect(bounds,radius)else null
    val tracking=if(useLens)Modifier.onGloballyPositioned{
        location=it.positionOnScreen()
        bounds=it.size
    } else Modifier
    return then(tracking).clip(shape).drawWithCache{
            val r=radius.dp.toPx().coerceAtMost(size.minDimension/2)
            val edge=Brush.linearGradient(listOf(Color.White.copy(alpha=if(dark).55f else .98f),
                Color.White.copy(alpha=.10f),Color(0xff79b8ef).copy(alpha=.16f),Color.White.copy(alpha=.65f)),Offset.Zero,Offset(size.width,size.height))
            val shine=Brush.verticalGradient(listOf(Color.White.copy(alpha=if(dark).13f else .46f),Color.Transparent),endY=10.dp.toPx())
            val foot=Brush.verticalGradient(listOf(Color.Transparent,Color(0xff0c3457).copy(alpha=.09f)),startY=(size.height-7.dp.toPx()).coerceAtLeast(0f),endY=size.height.coerceAtLeast(1f))
            val px=edgeDp.dp.toPx()
            val glint=Brush.radialGradient(listOf(Color.White.copy(alpha=.7f),Color.Transparent),
                Offset(size.width*.19f,0f),maxOf(1f,size.minDimension*.95f))
            val bounce=Brush.radialGradient(listOf(Color.White.copy(alpha=.6f),Color.Transparent),
                Offset(size.width*.81f,size.height),maxOf(1f,size.minDimension*.76f))
            val rim=Stroke(px)
            onDrawWithContent{
                if(layer!=null&&size.minDimension>0f){
                    layer.renderEffect=effect
                    layer.record{
                        drawRect(tint)
                        if(image!=null){
                            val shift=image.origin-location
                            translate(shift.x,shift.y){drawImage(image.bitmap,dstSize=image.bounds)}
                        }else if(plane!=null){
                            val shift=scene.origin-location
                            translate(shift.x,shift.y){drawLayer(plane)}
                        }
                    }
                    drawLayer(layer)
                }
                drawRect(tint.copy(alpha=if(useLens)if(dark).39f else .48f else opacity))
                drawRect(shine,alpha=luster*.68f)
                drawRect(foot,alpha=depth*.7f)
                if(r>0f && luster>0f){
                    val gloss=Stroke(minOf(r*.24f,4.dp.toPx()))
                    drawRoundRect(glint,cornerRadius=CornerRadius(r),style=gloss,alpha=luster)
                    drawRoundRect(bounce,cornerRadius=CornerRadius(r),style=gloss,alpha=luster)
                }
                drawContent()
                if(px>0f&&size.minDimension>px)drawRoundRect(edge,Offset(px/2,px/2),Size(size.width-px,size.height-px),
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
            val spot=Brush.radialGradient(listOf(Color.White.copy(alpha=.29f*intensity),Color.Transparent),point,size.minDimension*1.65f)
            drawRoundRect(spot,cornerRadius=CornerRadius(size.minDimension/2))
        }
    }
}

@androidx.annotation.RequiresApi(31)
@Composable
private fun glassEffect(bounds:IntSize,radius:Int):androidx.compose.ui.graphics.RenderEffect?{
    val optics=LocalOptics.current
    val blur=with(androidx.compose.ui.platform.LocalDensity.current){optics.blur.dp.toPx()}
    val r=with(androidx.compose.ui.platform.LocalDensity.current){radius.dp.toPx()}.coerceAtMost(minOf(bounds.width,bounds.height)/2f)
    val bend=optics.refraction/100f
    val depth=optics.depth/100f
    val shine=optics.shine/100f
    return remember(bounds,r,blur,bend,depth,shine){
        if(r<=0f)return@remember null
        val soft=if(blur>0f)android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP) else null
        val lens=if(Build.VERSION.SDK_INT>=33&&(bend*depth>0f||shine>0f))
            try{Refraction.effect(bounds,r,bend,depth,shine)}catch(_:IllegalArgumentException){null}
        else null
        when{
            lens!=null&&soft!=null->android.graphics.RenderEffect.createChainEffect(lens,soft)
            else->lens?:soft
        }?.asComposeRenderEffect()
    }
}

@androidx.annotation.RequiresApi(33)
private object Refraction {
    private val shader by lazy {try{android.graphics.RuntimeShader("""
        uniform shader source;
        uniform float2 bounds;
        uniform float radius;
        uniform float strength;
        uniform float depth;
        uniform float shine;
        half4 main(float2 p) {
            float2 q=p-bounds*0.5;
            // A rounded box with a curved transition from the flat center to the rim.
            float2 delta=abs(q)-bounds*0.5+radius;
            float2 corner=max(delta,0.0);
            float dist=length(corner);
            float inset=max(0.0,radius-dist-min(max(delta.x,delta.y),0.0));
            float2 n=sign(q)*corner/max(dist,0.001);
            float band=max(1.0,radius*(0.28+0.70*depth));
            float slope=1.0-smoothstep(0.0,band,inset);
            float height=sqrt(max(0.0,1.0-slope*slope));
            // Refract along the lens normal. Depth controls both optical path and shoulder width.
            float travel=radius*depth*strength*slope*(0.80+0.45*height);
            float2 uv=clamp(p-n*travel,float2(0.5),bounds-0.5);
            half4 color=source.eval(uv);
            float facing=dot(n,float2(-0.55,-0.835));
            float reflection=pow(max(0.0,facing),5.0)+0.55*pow(max(0.0,-facing),6.0);
            float line=exp(-abs(inset-radius*0.055)*12.0/radius);
            float caustic=4.0*slope*(1.0-slope)*max(-facing,0.0);
            float spec=shine*(line*(0.18+0.72*reflection)+0.26*reflection*slope+0.24*caustic*depth);
            return half4(mix(color.rgb,half3(color.a),half(clamp(spec,0.0,1.0))),color.a);
        }
    """.trimIndent())}catch(_:IllegalArgumentException){null}}
    fun effect(bounds:IntSize,r:Float,bend:Float,depth:Float,shine:Float):android.graphics.RenderEffect?{
        val shader=this.shader?:return null
        shader.setFloatUniform("bounds",bounds.width.toFloat(),bounds.height.toFloat())
        shader.setFloatUniform("radius",r)
        shader.setFloatUniform("strength",bend)
        shader.setFloatUniform("depth",depth)
        shader.setFloatUniform("shine",shine)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"source")
    }
}

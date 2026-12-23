package app.twinwave

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import app.twinwave.core.Moment
import kotlin.math.*

enum class Glyph { MARK, PHOTO, FILE, INBOX, TUNE, CHECK, CONTACT, CLIPBOARD }

@Composable
fun Symbol(kind:Glyph,desc:String?=null,tint:Color=LocalContentColor.current,dp:Int=23) {
    Canvas(Modifier.size(dp.dp).semantics { if(desc!=null) contentDescription=desc }) {
        val factor=size.width/24
        scale(factor,factor,pivot=Offset.Zero) {
            val stroke=Stroke(1.9f,cap=StrokeCap.Round,join=StrokeJoin.Round)
            fun line(x:Int,y:Int,u:Int,v:Int)=drawLine(tint,Offset(x.toFloat(),y.toFloat()),
                Offset(u.toFloat(),v.toFloat()),1.9f,StrokeCap.Round)
            when(kind) {
                Glyph.CLIPBOARD -> {
                    drawRoundRect(tint,Offset(4f,4f),Size(16f,18f),CornerRadius(3f),style=stroke)
                    drawRoundRect(tint,Offset(8f,1.5f),Size(8f,5f),CornerRadius(2f),style=stroke)
                    line(8,12,16,12);line(8,16,13,16)
                }
                Glyph.MARK -> {
                    for(y in listOf(9f,15f))drawPath(Path().apply {
                        moveTo(2f,y+1);cubicTo(8f,y-10,15f,y+10,22f,y-1)
                    },tint,style=Stroke(2.8f,cap=StrokeCap.Round))
                }
                Glyph.CHECK -> {line(4,12,10,18);line(10,18,20,6)}
                Glyph.PHOTO -> {
                    drawRoundRect(tint,Offset(3f,3f),Size(18f,18f),CornerRadius(4f),style=stroke)
                    drawCircle(tint,1.8f,Offset(8.5f,8.5f))
                    line(4,18,9,13);line(9,13,12,16);line(12,16,17,10);line(17,10,21,14)
                }
                Glyph.FILE -> {
                    drawPath(Path().apply {
                        moveTo(5f,2f);lineTo(14f,2f);lineTo(20f,8f);lineTo(20f,22f);lineTo(5f,22f);close()
                    },tint,style=stroke)
                    line(14,3,14,8);line(14,8,19,8);line(9,13,15,13);line(9,17,13,17)
                }
                Glyph.INBOX -> {
                    drawRoundRect(tint,Offset(2f,4f),Size(20f,16f),CornerRadius(4f),style=stroke)
                    line(3,7,12,13);line(12,13,21,7)
                }
                Glyph.TUNE -> {
                    line(3,7,6,7);line(12,7,21,7);line(3,17,12,17);line(18,17,21,17)
                    drawCircle(tint,3f,Offset(9f,7f),style=stroke)
                    drawCircle(tint,3f,Offset(15f,17f),style=stroke)
                }
                Glyph.CONTACT -> {
                    drawRoundRect(tint,Offset(2f,4f),Size(20f,16f),CornerRadius(3f),style=stroke)
                    drawCircle(tint,2.2f,Offset(8f,10f))
                    drawArc(tint,180f,180f,true,Offset(4.5f,13f),Size(7f,6f))
                    line(14,10,18,10);line(14,14,17,14)
                }
            }
        }
    }
}

// Curves share endpoints but turn in opposite directions, like two passing signals.
internal fun DrawScope.ribbon(color:Color,intensity:Float=1f,offset:Float=0f) {
    val w=size.width
    val h=size.height
    repeat(18) { index->
        val n=index/17f
        val path=Path().apply {
            moveTo(-.03f*w,(.57f+.38f*n+offset)*h)
            cubicTo(.3f*w,(.03f+.52f*n+offset)*h,.48f*w,(1.56f-.94f*n+offset)*h,1.04f*w,(.08f+.5f*n+offset)*h)
        }
        drawPath(path,Brush.horizontalGradient(listOf(color.copy(alpha=.05f*intensity),
            color.copy(alpha=.48f*intensity),color.copy(alpha=.75f*intensity))),style=Stroke(1.dp.toPx()))
    }
}

@Composable
internal fun Portal(moment:Moment,modifier:Modifier=Modifier,media:Boolean=false,text:Boolean=false) {
    val glow=Color(LocalPresentation.current.glow.hex)
    val motion=LocalMotion.current
    val success=moment in listOf(Moment.SENT,Moment.COMPLETE,Moment.RETURNED)
    val incoming=moment==Moment.RETURNED
    val flying=moment==Moment.SENDING
    val flight=remember { Animatable(0f) }
    val seal=remember { Animatable(if(success && !motion)1f else 0f) }
    LaunchedEffect(moment,motion) {
        if(!motion){ flight.snapTo(0f);seal.snapTo(if(success)1f else 0f);return@LaunchedEffect }
        if (!success) seal.snapTo(0f)
        if (incoming){
            flight.snapTo(1f)
            flight.animateTo(0f,tween(340,easing=FastOutSlowInEasing))
        } else if(flying||success) {
            flight.animateTo(1f,tween(if(success)290 else 480,easing=FastOutSlowInEasing))
        } else flight.snapTo(0f)
        if(success)seal.animateTo(1f,spring(dampingRatio=.65f,stiffness=240f))
    }
    val pulse=if(motion && !success) {
        val loop=rememberInfiniteTransition(label="Listening")
        loop.animateFloat(0f,1f,infiniteRepeatable(tween(2300,easing=LinearEasing)),label="Signal")
    } else null
    val background=Color(0xff091719)
    Box(modifier.clip(RoundedCornerShape(32.dp,32.dp,12.dp,32.dp)).background(background),contentAlignment=Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val t=pulse?.value ?: .4f
            val origin=Offset(size.width*.5f,size.height*.46f)
            val r=minOf(33.dp.toPx(),size.minDimension*.23f)
            val s=seal.value
            drawRect(Brush.radialGradient(listOf(glow.copy(alpha=.34f),Color.Transparent),origin,r*3.8f))
            ribbon(glow,.36f,.08f*sin(2*PI*t).toFloat()-.1f)
            repeat(3) { index->
                val f=(t+index/3f)%1f
                drawCircle(glow.copy(alpha=.6f*(1f-f)),r*(1.05f+f*1.8f),origin,style=Stroke(1.2.dp.toPx()))
            }
            // A miniature card moves toward the same edge as the receiving page's entry.
            if (s<1f && (!success || motion)) {
                val k=flight.value.coerceIn(0f,1f)
                val p=origin-Offset(0f,k*(origin.y+r))
                val w=r*2.28f*(1-.44f*k)
                val h=w*.64f
                if(k<1f)rotate(-7f+12f*k,p) {
                    val corner=CornerRadius(w*.15f)
                    val cornerPt=p-Offset(w*.5f,h*.5f)
                    drawRoundRect(glow.copy(alpha=.35f),cornerPt+Offset(-w*.06f,-h*.13f),Size(w,h),corner)
                    drawRoundRect(glow,cornerPt,Size(w,h),corner)
                    if(text) {
                        repeat(3) { i->
                            val start=p+Offset(-w*.29f,(i-1)*h*.19f)
                            drawLine(background,start,start+Offset(w*(if(i==2).32f else .58f),0f),
                                w*.048f,StrokeCap.Round)
                        }
                    } else if(media) {
                        drawCircle(background,h*.105f,p-Offset(w*.23f,h*.15f))
                        drawPath(Path().apply {
                            moveTo(p.x-w*.34f,p.y+h*.27f);lineTo(p.x-w*.16f,p.y)
                            lineTo(p.x,p.y+h*.14f);lineTo(p.x+w*.18f,p.y-h*.2f)
                            lineTo(p.x+w*.35f,p.y+h*.27f);close()
                        },background)
                    } else {
                        drawCircle(background,h*.23f,p-Offset(w*.23f,0f))
                        for(i in 0..1) {
                            val start=p+Offset(0f,(i-.5f)*h*.22f)
                            drawLine(background,start,start+Offset(w*(.34f-.13f*i),0f),w*.046f,StrokeCap.Round)
                        }
                    }
                }
            }
            if(s>0f) {
                val radius=r*1.05f*s
                drawCircle(glow,radius,origin)
                val a=origin+Offset(-.44f,.01f)*radius
                val b=origin+Offset(-.12f,.32f)*radius
                val c=origin+Offset(.47f,-.32f)*radius
                drawLine(background,a,a+(b-a)*(s*2.5f).coerceAtMost(1f),radius*.15f,StrokeCap.Round)
                if(s>.4f)drawLine(background,b,b+(c-b)*((s-.4f)/.6f).coerceAtMost(1f),radius*.15f,StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun MovingPreview(leave:Boolean,content:@Composable ()->Unit) {
    val motion=LocalMotion.current
    val offset by animateFloatAsState(if(leave)1f else 0f,
        animationSpec=if(motion)spring(dampingRatio=.81f,stiffness=135f) else snap(),label="Lift card")
    Box(Modifier.graphicsLayer {
        translationY=-offset*14.dp.toPx()
        rotationX=offset*8f
        scaleX=1f-.075f*offset
        scaleY=scaleX
    }){content()}
}

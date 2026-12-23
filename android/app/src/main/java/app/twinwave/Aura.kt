package app.twinwave

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import app.twinwave.core.Moment
import kotlinx.coroutines.delay
import kotlin.math.*

/** Two independent light bands follow the perimeter. Only the halo is blurred.
 * Drawing behind the layout leaves the content sharp and all controls interactive. */
@Composable
internal fun EdgeWaves(moment:Moment,modifier:Modifier=Modifier) {
    if(moment==Moment.IDLE || !LocalMotion.current)return
    val primary=Color(LocalPresentation.current.glow.hex)
    val palette=remember(primary) { listOf(primary,Color(0xff4cbcff),Color(0xff696aff),
        Color(0xffdd79ff),Color(0xffff8fa7),primary,Color(0xff51eaff),Color(0xff7282ff)) }
    val energy=remember { Animatable(0f) }
    val spin=remember { Animatable(0f) }
    val delivered=moment in listOf(Moment.SENT,Moment.COMPLETE,Moment.RETURNED)
    LaunchedEffect(moment) {
        val peak=when(moment){Moment.READY->.68f;Moment.READ->1.15f;Moment.SENDING->.98f;else->1.25f}
        energy.animateTo(peak,spring(dampingRatio=.69f,stiffness=225f))
        if(delivered) {
            delay(460)
            energy.animateTo(0f,tween(980,easing=FastOutSlowInEasing))
        }
    }
    LaunchedEffect(moment,delivered) {
        val end=spin.value+1f
        val speed=when(moment) {Moment.READY->7600;Moment.SENDING->3000;else->4200}
        if(delivered)spin.animateTo(spin.value+.36f,tween(1770,easing=LinearOutSlowInEasing))
        else spin.animateTo(end,infiniteRepeatable(tween(speed,easing=LinearEasing)))
    }
    Box(modifier.fillMaxSize()) {
        fun DrawScope.paint(blurred:Boolean) {
            val e=energy.value.coerceIn(0f,1.3f)
            if(e<.001f)return
            val t=spin.value
            val cycle=(2*PI*t).toFloat()
            val width=size.minDimension
            val colors=List(25) { i->
                val f=((i/24f+t)%1f)*palette.size
                val index=f.toInt()%palette.size
                val color=lerp(palette[index],palette[(index+1)%palette.size],f-f.toInt())
                val light=.72f+.28f*sin(cycle*2f+i*PI.toFloat()/4f)
                color.copy(alpha=(light*e).coerceIn(0f,1f))
            }
            val edge=Brush.sweepGradient(colors,center)
            val curve=CornerRadius(minOf(34.dp.toPx(),width*.1f))
            val stroke=if(blurred)minOf(width*.15f,55.dp.toPx())*(.92f+.1f*sin(cycle*3f))*e else 4.dp.toPx()*e
            if(blurred) {
                // Feather the halo even on a canvas without GPU blur support.
                repeat(12) { i->
                    drawRoundRect(edge,cornerRadius=curve,alpha=.105f-.006f*i,
                        style=Stroke(stroke*(.13f+.115f*i)))
                }
                // Light gathers along opposing edges, then moves toward the corners.
                repeat(3) { i->
                    val x=size.width*(.5f+.42f*sin(cycle+i*2.1f))
                    val y=if(i==1)0f else size.height
                    val at=Offset(x,y)
                    val r=width*(.46f+.1f*cos(cycle*2f+i))
                    val c=colors[(i*8+2)%24]
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha=c.alpha*.88f),c.copy(alpha=0f)),at,r),r,at)
                }
            } else {
                drawRoundRect(edge,cornerRadius=curve,style=Stroke(stroke))
                val at=Offset(center.x,0f)
                drawRect(Brush.radialGradient(listOf(primary.copy(alpha=.19f*e),primary.copy(alpha=0f)),at,width*.82f))
            }
        }
        Canvas(Modifier.matchParentSize().blur(19.dp,BlurredEdgeTreatment.Unbounded)){paint(true)}
        Canvas(Modifier.matchParentSize()){paint(false)}
    }
}

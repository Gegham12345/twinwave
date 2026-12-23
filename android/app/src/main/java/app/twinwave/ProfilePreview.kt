package app.twinwave

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.twinwave.core.Card
import app.twinwave.core.Look
import java.util.Base64

private data class Palette(val start: Color, val end: Color, val accent: Color, val shape: RoundedCornerShape)
private fun palette(design:String) = when(design) {
    "Dusk" -> Palette(Color(0xff2c225b),Color(0xff704288),Color(0xfff9dbff),RoundedCornerShape(12.dp,36.dp,12.dp,36.dp))
    "Ember" -> Palette(Color(0xff642527),Color(0xffa74325),Color(0xffffe0a9),RoundedCornerShape(32.dp,12.dp,32.dp,12.dp))
    "Ink" -> Palette(Color(0xff101728),Color(0xff284866),Color(0xffc1e8ff),RoundedCornerShape(16.dp))
    else -> Palette(Color(0xff123f35),Color(0xff126952),Color(0xffd6faa1),RoundedCornerShape(30.dp,30.dp,10.dp,30.dp))
}

/** Only a newly received card rises. Editor previews and profile changes stay still.
 * Keep the final size in layout so the save buttons never move under a finger. */
@Composable
internal fun RisingContactCard(card:Card) {
    val motion=LocalMotion.current
    val glow=Color(LocalPresentation.current.glow.hex)
    val silhouette=palette(card.look.style).shape
    var played by rememberSaveable { mutableStateOf(false) }
    val progress=remember { Animatable(if(motion && !played)0f else 1f) }
    LaunchedEffect(motion) {
        if(played || !motion)progress.snapTo(1f)
        else {
            played=true
            progress.animateTo(1f,spring(dampingRatio=.78f,stiffness=118f,visibilityThreshold=.001f))
        }
    }
    Box(Modifier.fillMaxWidth().zIndex(1f).graphicsLayer {
        val t=progress.value
        val lift=1f-t
        translationY=lift*minOf(380.dp.toPx(),size.height+160.dp.toPx())
        scaleX=1f-.16f*lift
        scaleY=scaleX
        rotationX=-13f*lift
        cameraDistance=18f*density
        alpha=(t*3.5f).coerceIn(0f,1f)
        shape=silhouette
        clip=true
        shadowElevation=(5f+17f*(1f-t.coerceIn(0f,1f))).dp.toPx()
        ambientShadowColor=glow
        spotShadowColor=glow
    }.drawWithContent {
        drawContent()
        val t=progress.value
        if(t in 0f..1f && motion) {
            val x=size.width*(t*2.1f-.55f)
            val width=size.width*.48f
            drawRect(Brush.linearGradient(listOf(Color.Transparent,Color.White.copy(.17f),Color.Transparent),
                start=androidx.compose.ui.geometry.Offset(x-width,0f),
                end=androidx.compose.ui.geometry.Offset(x+width,size.height*.34f)))
        }
    }) { ProfilePreview(card) }
}

@Composable
fun ProfilePreview(card: Card) {
    val tr=uiWords()
    val p=palette(card.look.style)
    val font=MaterialTheme.typography
    val jpeg=card.look.jpeg
    val img=remember(jpeg) {
        if(jpeg.isEmpty())null else runCatching {
            val bytes=Base64.getDecoder().decode(jpeg)
            val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
            require(opts.outWidth in 1..512 && opts.outHeight in 1..512)
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.asImageBitmap()
        }.getOrNull()
    }
    Box(Modifier.fillMaxWidth().clip(p.shape).background(Brush.linearGradient(listOf(p.start,p.end)))) {
        Canvas(Modifier.matchParentSize()) {
            ribbon(p.accent,.44f,.08f)
            drawRect(Brush.horizontalGradient(listOf(p.start.copy(alpha=.64f),Color.Transparent)))
        }
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.padding(21.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(62.dp).clip(RoundedCornerShape(50,50,16,50)).background(p.accent),
                        contentAlignment=Alignment.Center) {
                        if(img!=null) Image(img,tr(R.string.tw_profile_picture),Modifier.fillMaxSize())
                        else Text(card.display.split(' ').filter(String::isNotBlank).take(2).joinToString("") { it.take(1) }.uppercase(),
                            fontWeight=FontWeight.Bold,color=p.start,style=font.titleLarge)
                    }
                    Column {
                        Text(card.display,style=font.headlineSmall,fontWeight=FontWeight.Bold,letterSpacing=(-.4).sp)
                        val job=listOf(card.title,card.company).filter { it.isNotBlank() && it!=card.display }
                        if(job.isNotEmpty()) Text(job.joinToString(" · "),style=font.bodyMedium)
                    }
                }
                if(card.phones.isNotEmpty() || card.emails.isNotEmpty()) Spacer(Modifier.height(3.dp))
                (card.phones+card.emails).forEach { Text(it.value,style=font.bodyLarge) }
                if(card.look.links.isNotEmpty()) FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    card.look.links.forEach {
                        Text(it.label+" ↗",style=font.labelLarge,color=p.accent,modifier=Modifier
                            .background(Color.White.copy(alpha=.12f),RoundedCornerShape(18.dp)).padding(10.dp,6.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun Designs(look:Look,change:(Look)->Unit) {
    val tr=uiWords()
    FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Look.styles.forEach { style->
            FilterChip(look.style==style,{ change(look.copy(style=style)) },label={Text(tr.message(style))},
                leadingIcon={ Box(Modifier.size(15.dp).background(palette(style).end, RoundedCornerShape(6.dp))) })
        }
    }
}

package app.twinwave

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import app.twinwave.core.*
import kotlinx.coroutines.delay

object WaveStyle {
    fun prefs(context:Context)=context.getSharedPreferences("appearance",Context.MODE_PRIVATE)
    fun read(context:Context)=with(prefs(context)){
        Presentation.restore(getString("theme",null),getString("glow",null),getString("touch",null),
            getBoolean("reduce",false))
    }
    fun save(context:Context,p:Presentation)=prefs(context).edit {
        putString("theme",p.theme.name)
        putString("glow",p.glow.name)
        putString("touch",p.touch.name)
        putBoolean("reduce",p.reduce)
    }
    fun play(context:Context,p:Presentation,m:Moment) {
        val effect=when(p.pulse(m)){
            Pulse.NONE -> return
            Pulse.TICK -> VibrationEffect.EFFECT_TICK
            Pulse.CLICK -> VibrationEffect.EFFECT_CLICK
            Pulse.DOUBLE -> VibrationEffect.EFFECT_DOUBLE_CLICK
            Pulse.HEAVY -> VibrationEffect.EFFECT_HEAVY_CLICK
        }
        // Keep feedback subject to device controls. A blocked effect must never cancel a transfer.
        runCatching {
            @Suppress("DEPRECATION")
            if(Settings.System.getInt(context.contentResolver,Settings.System.HAPTIC_FEEDBACK_ENABLED,1)==0)return
            val vibrator=context.getSystemService(VibratorManager::class.java).defaultVibrator
            if (vibrator.hasVibrator()) {
                @Suppress("DEPRECATION")
                vibrator.vibrate(VibrationEffect.createPredefined(effect),AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
            }
        }
    }
}

val LocalPresentation=staticCompositionLocalOf { Presentation() }
val LocalMotion=staticCompositionLocalOf { true }

@Composable
fun TwinTheme(owner:Activity,content:@Composable ()->Unit) {
    var pref by remember(owner) { mutableStateOf(WaveStyle.read(owner)) }
    DisposableEffect(owner) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener { _,_->pref=WaveStyle.read(owner) }
        val source=WaveStyle.prefs(owner)
        source.registerOnSharedPreferenceChangeListener(listener)
        onDispose { source.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dark=when(pref.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        else -> true
    }
    val base=if(dark)dynamicDarkColorScheme(owner) else dynamicLightColorScheme(owner)
    val palette=if(pref.theme==ThemeMode.BLACK)base.copy(
        surface=Color.Black,background=Color.Black,surfaceDim=Color.Black,
        surfaceContainerLowest=Color.Black,surfaceContainerLow=Color(0xff0b0c0e),surfaceContainer=Color(0xff111315),
        surfaceContainerHigh=Color(0xff191b1e),surfaceContainerHighest=Color(0xff222427)) else base
    SideEffect {
        WindowCompat.getInsetsController(owner.window,owner.window.decorView).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
    }
    CompositionLocalProvider(LocalPresentation provides pref,
        LocalMotion provides (!pref.reduce && ValueAnimator.areAnimatorsEnabled())) {
        MaterialTheme(colorScheme=palette,motionScheme=MotionScheme.expressive(),content=content)
    }
}

@Composable
fun Appearance(onClose:()->Unit) {
    val tr=uiWords()
    BackHandler(onBack=onClose)
    val ctx=LocalContext.current
    val style=LocalPresentation.current
    val colors=MaterialTheme.colorScheme
    val font=MaterialTheme.typography
    var preview by remember { mutableIntStateOf(0) }
    var moment by remember { mutableStateOf(Moment.READY) }
    val current by rememberUpdatedState(style)
    LaunchedEffect(preview) {
        if(preview==0) return@LaunchedEffect
        moment=Moment.READ
        WaveStyle.play(ctx,current,Moment.READ)
        delay(420)
        moment=Moment.SENDING
        delay(525)
        moment=Moment.SENT
        WaveStyle.play(ctx,current,Moment.SENT)
        delay(1650)
        moment=Moment.READY
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp,12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(tr(R.string.tw_look_feel),style=font.headlineLarge,fontWeight=FontWeight.Bold,
                    letterSpacing=(-1).sp,modifier=Modifier.weight(1f))
                FilledTonalButton(onClick=onClose){ Text(tr(R.string.tw_done)) }
            }
            LanguagePicker()
            Box {
                Portal(moment,modifier=Modifier.fillMaxWidth().height(182.dp))
                EdgeWaves(moment,Modifier.matchParentSize().clip(RoundedCornerShape(32.dp,32.dp,12.dp,32.dp)))
                Text(tr(R.string.tw_preview),modifier=Modifier.padding(17.dp),color=Color.White.copy(alpha=.82f),
                    style=font.labelSmall,letterSpacing=1.6.sp)
                TextButton(onClick={preview++},modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=2.dp),
                    colors=ButtonDefaults.textButtonColors(contentColor=Color(style.glow.hex))) {
                    Text(tr(R.string.tw_play_tap_effect),fontWeight=FontWeight.Bold)
                }
            }
            Text(tr(R.string.tw_theme),style=font.titleMedium,fontWeight=FontWeight.Bold)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                ThemeMode.entries.forEach { mode->
                    FilterChip(style.theme==mode,{WaveStyle.save(ctx,style.copy(theme=mode))},{Text(tr.message(mode.label))})
                }
            }
            Text(tr(R.string.tw_transfer_glow),style=font.titleMedium,fontWeight=FontWeight.Bold)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp),maxItemsInEachRow=4) {
                Glow.entries.forEach { glow->
                    val chosen=style.glow==glow
                    Surface(onClick={ WaveStyle.save(ctx,style.copy(glow=glow)) },
                        modifier=Modifier.widthIn(min=79.dp).weight(1f).semantics { selected=chosen },
                        shape=RoundedCornerShape(if(chosen) 25.dp else 14.dp),
                        color=if(chosen)colors.primaryContainer else colors.surfaceContainer) {
                        Column(Modifier.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.size(30.dp).background(Color(glow.hex),CircleShape)
                                .border(1.dp,Color.Black.copy(alpha=.18f),CircleShape),contentAlignment=Alignment.Center) {
                                if(chosen) Symbol(Glyph.CHECK,tr(R.string.tw_selected_alt),Color(0xff0d2a23),19)
                            }
                            Text(tr.message(glow.label),style=font.labelLarge)
                        }
                    }
                }
            }
            Text(tr(R.string.tw_the_other_phone_sees_this_glow),style=font.bodySmall,color=colors.onSurfaceVariant)
            Text(tr(R.string.tw_tap_feedback),style=font.titleMedium,fontWeight=FontWeight.Bold)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Touch.entries.forEach { effect->
                    FilterChip(style.touch==effect,{
                        val next=style.copy(touch=effect)
                        WaveStyle.save(ctx,next)
                        WaveStyle.play(ctx,next,Moment.SENT)
                    },{Text(tr.message(effect.label))})
                }
            }
            Text(tr(R.string.tw_wave_gives_a_short_tap_on),
                style=font.bodySmall,color=colors.onSurfaceVariant)
            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()
                .background(colors.surfaceContainer,RoundedCornerShape(25.dp)).padding(16.dp,10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(tr(R.string.tw_reduce_motion),style=font.titleMedium)
                    Text(tr(R.string.tw_keep_transfer_indicators_still_on_this),style=font.bodySmall,color=colors.onSurfaceVariant)
                }
                Switch(style.reduce,onCheckedChange={WaveStyle.save(ctx,style.copy(reduce=it))})
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

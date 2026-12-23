package app.twinwave

import app.twinwave.core.*
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import android.nfc.*
import android.content.Intent
import android.net.Uri
import org.robolectric.shadows.ShadowNfcAdapter
import org.robolectric.shadows.ShadowBuild
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import org.junit.runner.RunWith
import org.junit.Test
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import java.io.File
import java.time.Duration
import androidx.lifecycle.ViewModelProvider

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w412dp-h916dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderTest {
    @Test fun drawScreens(){
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(33))
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_NFC,true)
        org.robolectric.shadows.ShadowNfcAdapter.setNfcHardwareExists(true)
        val nfc=shadowOf(requireNotNull(android.nfc.NfcAdapter.getDefaultAdapter(app)))
        nfc.setEnabled(true)
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        val vm=ViewModelProvider(a)[WaveModel::class.java]
        fun snap(name:String,initial:Long=370L,screen:android.app.Activity=a) {
            val v=screen.window.decorView
            val w=1236
            val h=2748
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(initial))
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            v.layout(0,0,w,h)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(330))
            val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bitmap))
            File("native-$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
        }
        val card=Card("Անի Սարգսյան",phones=listOf(Entry("+1 202 555 0123","mobile")),
            emails=listOf(Entry("ani@example.test","work")),title="Դիզայներ",company="Studio",look=Look(label="Աշխատանք"))
        vm.card=card
        vm.cards=listOf(PersonalCard("abc",card),PersonalCard("def",card.copy(look=Look(label="Անձնական"))))
        vm.chosenId="abc"

        AppLanguage.change(a,"en")
        vm.linksEnabled=true
        val box=BackgroundMode.inbox(a)
        box.all().forEach {box.remove(it.id)}
        val older=box.save(Draft(given="Other",mobile="+12025550123"))
        val incoming=box.saveReply(ReceivedCard(card,VCard.encode(card).toByteArray()))
        val newest=box.save(Draft(given="Unrelated",mobile="+12025550124"))
        check(BackgroundMode.unseenReplies(a)==3)
        fun setFlag(method:String,value:Boolean){
            val f=WaveModel::class.java.getDeclaredMethod(method,Boolean::class.javaPrimitiveType)
            f.isAccessible=true
            f.invoke(vm,value)
        }
        val phaseSetter=WaveModel::class.java.getDeclaredMethod("setPhase",Phase::class.java)
        phaseSetter.isAccessible=true
        phaseSetter.invoke(vm,Phase.WEB_LIVE)
        setFlag("setTagRead",true)
        setFlag("setExchanging",true)
        setFlag("setNativePeer",true)
        check(!vm.awaitingNativeReturn)
        setFlag("setWaitingReply",true)
        check(vm.awaitingNativeReturn)
        controller.pause().stop()
        check(vm.awaitingNativeReturn)
        check(!TapService.foreground)
        check(BackgroundMode.unlocked(a))
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        AutoOpen.set(a,true)
        fun next()=shadowOf(app).nextStartedActivity
        while(next()!=null) {}
        ReplyReview.arrived(a,incoming.id,false,true)
        check(next()==null)
        ReplyReview.arrived(a,incoming.id,true,false)
        check(next()==null)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(false)
        ReplyReview.arrived(a,incoming.id,true,true)
        check(next()==null)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        ReplyReview.arrived(a,incoming.id,true,true)
        val review=checkNotNull(next())
        val store=GoogleBookAndroidTest().enableSave()
        val save=ContactAuto.received(a,card,ContactAuto.capture(a,true),true,incoming.id)!!
        check(review.component!!.className==ReplyActivity::class.java.name)
        check(review.getStringExtra(ReplyReview.EXTRA)==incoming.id)
        check(review.extras!!.keySet()==setOf(ReplyReview.EXTRA))
        val reply=Robolectric.buildActivity(ReplyActivity::class.java,review).setup()
        val ar=reply.get()
        val clock=shadowOf(Looper.getMainLooper())
        clock.idleFor(Duration.ofMillis(60))
        Thread.sleep(130)
        snap("start18",90,ar)
        repeat(25) {clock.idleFor(Duration.ofMillis(35))}
        snap("reply18",850,ar)
        check(!ar.isFinishing)
        check(BackgroundMode.unseenReplies(ar)==2)
        check(save.outcome==ContactOutcome.SAVED && store.raw.size==1)
        check(ContactAuto.result(ar,incoming.id)==ContactOutcome.SAVED)
        check(ContactAuto.result(ar,older.id)==null)
        val seen=app.getSharedPreferences("reply-review",0).getStringSet("seen",emptySet())!!
        check(incoming.id in seen && older.id !in seen && newest.id !in seen)
        clock.idleFor(Duration.ofSeconds(6))
        check(!ar.isFinishing)
        snap("late18",130,ar)
        reply.pause().stop().destroy()
        AutoOpen.set(a,false)
        ReplyReview.arrived(a,newest.id,true,true)
        check(next()==null)
        controller.destroy()
    }
}

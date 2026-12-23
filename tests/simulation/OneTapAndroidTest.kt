package app.twinwave

import app.twinwave.core.*
import android.content.Intent
import android.net.Uri
import android.nfc.*
import android.os.*
import android.app.Application
import java.io.File
import java.time.Duration
import java.util.concurrent.*
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.junit.runner.RunWith
import org.junit.Test
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.view.View
import android.graphics.Bitmap
import android.graphics.Canvas
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w412dp-h916dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OneTapAndroidTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val mine=Card("Անի Սարգսյան",phones=listOf(Entry("+1 202 555 0123","mobile")),
        emails=listOf(Entry("ani@example.test","work")),title="Դիզայներ",company="Studio",look=Look(label="Աշխատանք"))
    private val friend=Card("Lena Hart",phones=listOf(Entry("+1 202 555 0184","mobile")),
        emails=listOf(Entry("lena@example.test","home")),title="Photographer",company="Field Studio",look=Look("Dusk"))
    private val url="https://test.here.now/twinwave/tap"
    private fun activate() {
        BackgroundMode.approve(app,ApprovedCard(mine,"mine",null))
        BackgroundMode.enabled=true
        BackgroundMode.setRequested(app,true)
        check(!BackgroundMode.oneTap(app))
        BackgroundMode.setOneTap(app,true,BackgroundMode.load(app)!!)
        check(BackgroundMode.oneTap(app))
        check(BackgroundMode.unlocked(app))
    }
    private fun scanned(uri:String):Intent {
        val msg=NdefMessage(NdefRecord.createUri(uri))
        val bytes=byteArrayOf(1,2,3,4)
        val data=Bundle().apply {
            putParcelable("ndefmsg",msg)
            putInt("ndefmaxlength",1024)
            putInt("ndefcardstate",1)
            putInt("ndeftype",4)
        }
        val creator=Tag::class.java.getDeclaredMethod("createMockTag",ByteArray::class.java,IntArray::class.java,
            Array<Bundle>::class.java,java.lang.Long.TYPE)
        val tag=creator.invoke(null,bytes,intArrayOf(1,3,6),arrayOf(Bundle(),Bundle(),data),0L) as Tag
        return Intent(Intent.ACTION_VIEW,Uri.parse(uri))
            .putExtra(NfcAdapter.EXTRA_ID,bytes)
            .putExtra(NfcAdapter.EXTRA_TAG,tag)
            .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,arrayOf(msg))
    }
    @Test fun appLinkAndLegacyDispatch() {
        activate()
        GoogleBookAndroidTest().enableSave()
        val uri=Exchange(friend,url).readerUrl
        val record=NdefRecord.createUri(uri)
        val i=scanned(uri)
        check(i.discovered(record))
        check(!i.discovered(NdefRecord.createUri(uri+"a")))
        check(!Intent(Intent.ACTION_VIEW,Uri.parse(uri)).discovered(record))
        check(!Intent(i).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).discovered(record))
        check(!Intent(i).putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES,arrayOf(NdefMessage(NdefRecord.createUri(uri+"a")))).discovered(record))
        Robolectric.buildActivity(BrowserTapActivity::class.java,i).setup()
        val handoff=shadowOf(app).nextStartedActivity!!
        check(handoff.component!!.className==ReceiveActivity::class.java.name)
        check(handoff.getStringExtra(NativeDispatch.EXTRA)==NativeInvite.packet(uri))
        check(NativeDispatch.takeSave(NativeInvite.parse(TapLinks.packet(uri)))!=null)
        check(NativeDispatch.takeOneTap()!=null)
        check(NativeDispatch.takeOneTap()==null)
        val new=Exchange(friend,url).readerUrl
        Robolectric.buildActivity(LegacyAppTapActivity::class.java,scanned(new).setAction(NfcAdapter.ACTION_NDEF_DISCOVERED)).setup()
        check(NativeDispatch.takeOneTap()!=null)
        val active=Exchange(friend,url).readerUrl
        Robolectric.buildActivity(ForegroundTapActivity::class.java,scanned(active).setAction(NfcAdapter.ACTION_NDEF_DISCOVERED)).setup()
        check(NativeDispatch.takeOneTap()!=null)
        val link=Exchange(friend,url).readerUrl
        val viewed=Intent(Intent.ACTION_VIEW,Uri.parse(link)).putExtra("nearby",true)
        Robolectric.buildActivity(BrowserTapActivity::class.java,viewed).setup()
        check(NativeDispatch.takeOneTap()==null)
        check(NativeDispatch.takeSave(NativeInvite.parse(TapLinks.packet(link)))==null)
    }
    @Test fun approvalOnlyForTheReviewedSnapshot() {
        activate()
        val first=BackgroundMode.oneTapApproval(app)
        val previous=BackgroundMode.load(app)!!
        BackgroundMode.approve(app,ApprovedCard(friend,"them",null))
        check(BackgroundMode.oneTapApproval(app)==null)
        BackgroundMode.setOneTap(app,true,previous)
        check(BackgroundMode.oneTapApproval(app)==null)
        BackgroundMode.setOneTap(app,true,BackgroundMode.load(app)!!)
        check(BackgroundMode.oneTapApproval(app)!=first)
        BackgroundMode.setRequested(app,false)
        check(!BackgroundMode.oneTap(app))
    }
    private fun testReceipt(mode:String) {
        activate()
        val pool=Executors.newSingleThreadExecutor()
        val paths=ConcurrentHashMap<String,SynchronousQueue<ByteArray>>()
        val client=OkHttpClient.Builder().addInterceptor { chain->
            val request=chain.request()
            val pipe=paths.computeIfAbsent(request.url.encodedPath){ SynchronousQueue() }
            val contents=if(request.method=="GET")requireNotNull(pipe.poll(5,TimeUnit.SECONDS)) else {
                val buffer=Buffer()
                request.body!!.writeTo(buffer)
                check(pipe.offer(buffer.readByteArray(),5,TimeUnit.SECONDS))
                "received successfully".toByteArray()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(contents.toResponseBody()).build()
        }.build()
        val clock=shadowOf(Looper.getMainLooper())
        val vm=ReceiveModel(app)
        val sender=Exchange(friend,url,client).sender(false)
        val invite=NativeInvite.parse(TapLinks.packet(sender.readerUrl))
        val approval=OneTap.begin(invite,mode!="link",BackgroundMode.oneTapApproval(app),SystemClock.elapsedRealtime())
        if(mode=="stopped") BackgroundMode.setOneTap(app,false,BackgroundMode.load(app)!!)
        if(mode!="old")sender.enableTapReturn()
        vm.visible=true
        val job=pool.submit<ReceivedCard?>{sender.run{}}
        fun waitFor(cond:()->Boolean) {
            repeat(240){
                if(cond())return
                clock.idleFor(Duration.ofMillis(10))
                Thread.sleep(10L)
            }
            error("timeout in "+mode+" state "+vm.replyState+" error "+vm.failure)
        }
        try {
            val store=if(mode=="auto")GoogleBookAndroidTest().enableSave() else null
            vm.start(invite,approval,NativeTransfer(invite,client),ContactAuto.capture(app,mode=="auto"))
            if(mode=="paused")vm.pause()
            waitFor{vm.replyState==ReplyState.SENT || vm.replyState==ReplyState.OFFER}
            check((vm.result as Arrival.Contact).card.display==friend.display)
            if(mode=="auto"){
                check(vm.replyState==ReplyState.SENT)
                check(vm.automaticName==mine.display)
                check(job.get(1,TimeUnit.SECONDS)?.card?.display==mine.display)
                check(vm.profiles.isEmpty())
                waitFor{vm.contactSave?.outcome==ContactOutcome.SAVED}
                check(store!!.raw.size==1)
                val host=Robolectric.buildActivity(ComponentActivity::class.java).setup()
                val a=host.get()
                AppLanguage.change(a,"en")
                a.setContent { TwinTheme(a) { ReceiptScreen(vm){} } }
                val v=a.window.decorView
                repeat(50){
                    clock.idleFor(Duration.ofMillis(33))
                    v.measure(View.MeasureSpec.makeMeasureSpec(1236,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(2748,View.MeasureSpec.EXACTLY))
                    v.layout(0,0,1236,2748)
                }
                val bitmap=Bitmap.createBitmap(1236,2748,Bitmap.Config.ARGB_8888)
                v.draw(Canvas(bitmap))
                File("native-auto18.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                bitmap.recycle()
                host.pause().stop().destroy()
            } else {
                check(vm.replyState==ReplyState.OFFER)
                check(!job.isDone)
                vm.reply(null)
                waitFor{vm.replyState==ReplyState.DECLINED}
                check(job.get(1,TimeUnit.SECONDS)==null)
            }
        } finally {sender.close();pool.shutdownNow()}
    }
    @Test fun automaticallyReturnOnlyApprovedCard() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(33))
        testReceipt("auto")
    }
    @Test fun fallbackToApprovalIfPausedDisabledOrNotNfc() {
        listOf("old","link","stopped","paused").forEach {testReceipt(it)}
    }
}

package app.twinwave

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.twinwave.core.*
import kotlinx.coroutines.*
import java.io.File

class ReceiveActivity:ComponentActivity() {
    private val m by viewModels<ReceiveModel>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        if(!BackgroundMode.unlocked(this)){finish();return}
        val packet=intent.getStringExtra(NativeDispatch.EXTRA)
        setIntent(Intent())
        if(!m.started) {
            val invite=runCatching { NativeInvite.parse(requireNotNull(packet)) }.getOrNull()
            if(invite==null || savedInstanceState!=null){finish();return}
            m.start(invite,NativeDispatch.takeOneTap(),saveGrant=NativeDispatch.takeSave(invite))
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            TwinTheme(this) {
                val pref=LocalPresentation.current
                CompositionLocalProvider(LocalPresentation provides pref.copy(glow=m.glow ?: pref.glow)) {
                    ReceiptScreen(m,{finish()})
                }
                DisposableEffect(m.awaiting) {
                    if(m.awaiting)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }
            }
        }
    }
    override fun onStart() { super.onStart();NativeDispatch.receiving=true }
    override fun onResume() { super.onResume();m.visible=true }
    override fun onPause() { m.pause();super.onPause() }
    override fun onStop() { NativeDispatch.receiving=false;super.onStop() }
}

internal enum class ReplyState { NONE, OFFER, SENDING, SENT, DECLINED, FAILED, EXPIRED }

class ReceiveModel(private val app:Application):AndroidViewModel(app) {
    internal var started=false
    internal var result by mutableStateOf<Arrival?>(null)
    internal var failure by mutableIntStateOf(0)
    internal var profiles by mutableStateOf<List<PersonalCard>>(emptyList())
    internal var replyState by mutableStateOf(ReplyState.NONE)
    internal var contactSave by mutableStateOf<ContactTask?>(null)
        private set
    internal var automaticName by mutableStateOf<String?>(null)
        private set
    @Volatile internal var visible=false
    private var grant:OneTap?=null
    internal fun pause() {
        visible=false
        grant?.revoke()
    }
    internal var seconds by mutableIntStateOf(0)
    internal var glow by mutableStateOf<Glow?>(null)
    internal var progress by mutableLongStateOf(0L)
    internal var total by mutableLongStateOf(0L)
    internal var saving by mutableStateOf(false)
    internal var saved by mutableStateOf(false)
    internal var saveError by mutableStateOf(false)
    internal val awaiting get()=result==null && failure==0 || replyState==ReplyState.SENDING
    private var transfer:NativeTransfer?=null
    private val area=File(app.cacheDir,"exchange")
    @Volatile private var folder:File?=null

    internal fun start(invite:NativeInvite,permission:OneTap?=null,endpoint:NativeTransfer=NativeTransfer(invite),
                       saveGrant:String?=null) {
        if(started)return
        started=true
        grant=permission
        transfer=endpoint
        val job=viewModelScope.launch {
            try {
                val data=withContext(Dispatchers.IO) {
                    val item=endpoint.receive(area,isPixelPhone(),{color->
                        viewModelScope.launch {glow=color}
                    }) { n,size->viewModelScope.launch { progress=n;total=size } }
                    if(item is Arrival.Files) {
                        val dir=item.batch.first().file.parentFile
                        folder=dir
                        if(!isActive)dir?.deleteRecursively()
                    }
                    item
                }
                if(data is Arrival.Contact) {
                    contactSave=ContactAuto.received(app,data.card,saveGrant,true)
                    val approval=BackgroundMode.oneTapApproval(app)
                    val card=if(approval!=null && permission?.claim(invite,data,approval,
                            BackgroundMode.unlocked(app),visible,SystemClock.elapsedRealtime(),System.currentTimeMillis())==true)
                        BackgroundMode.load(app)?.card else null
                    if(card!=null) {
                        // Publish the incoming card before sending the one approved
                        // snapshot. Never choose the first or most recently edited profile.
                        automaticName=card.display
                        result=data
                        sendReply(card,automatic=true,approval=approval)
                        return@launch
                    }
                    profiles=withContext(Dispatchers.IO) {
                        PersonalCards(File(app.noBackupFilesDir,"my-cards")).all().mapNotNull { p->
                            runCatching { Exchange.publicCard(p.card);p }.getOrNull()
                        }
                    }
                    replyState=ReplyState.OFFER
                } else endpoint.close()
                result=data
            } catch(e:CancellationException) { throw e }
            catch(_:UnsupportedPhone) { failure=R.string.tw_native_pixel }
            catch(_:Exception) { failure=R.string.tw_native_interrupted }
            finally { if(result !is Arrival.Contact) endpoint.close() }
        }
        viewModelScope.launch {
            while(isActive && failure==0 && (result==null || replyState==ReplyState.OFFER || replyState==ReplyState.SENDING)) {
                seconds=((invite.deadline-System.currentTimeMillis()+999)/1000).toInt().coerceAtLeast(0)
                if(seconds==0) {
                    endpoint.close()
                    if(result==null) {
                        job.cancel()
                        failure=R.string.tw_native_interrupted
                    } else replyState=ReplyState.EXPIRED
                    break
                }
                delay(500)
            }
        }
    }

    internal fun reply(profile:PersonalCard?,after:()->Unit={}) {
        if(replyState!=ReplyState.OFFER)return
        sendReply(profile?.card,after=after)
    }

    private fun sendReply(card:Card?,automatic:Boolean=false,approval:String?=null,after:()->Unit={}) {
        val channel=transfer ?: return
        replyState=ReplyState.SENDING
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if(automatic) {
                        check(visible && BackgroundMode.unlocked(app) && approval!=null &&
                            BackgroundMode.oneTapApproval(app)==approval)
                        channel.replyAutomatically(requireNotNull(card))
                    } else channel.reply(card)
                }
                if(replyState==ReplyState.SENDING)
                    replyState=if(card==null)ReplyState.DECLINED else ReplyState.SENT
            } catch(e:CancellationException){throw e}
            catch(_:Exception){if(replyState==ReplyState.SENDING)replyState=ReplyState.FAILED}
            finally { channel.close() }
            after()
        }
    }

    // MediaStore creates unique display names. Only publish after every copy finishes.
    internal fun save(batch:List<Payload>) {
        if(saving || saved)return
        saving=true
        saveError=false
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val resolver=app.contentResolver
                    val rows=mutableListOf<Uri>()
                    try {
                        for((item,file) in batch) {
                            ensureActive()
                            val (store,path)=when {
                                item.type.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures"
                                item.type.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies"
                                else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "Download"
                            }
                            val uri=checkNotNull(resolver.insert(store,ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME,item.name)
                                put(MediaStore.MediaColumns.MIME_TYPE,item.type)
                                put(MediaStore.MediaColumns.RELATIVE_PATH,"$path/Twinwave")
                                put(MediaStore.MediaColumns.IS_PENDING,1)
                            }))
                            rows.add(uri)
                            requireNotNull(resolver.openOutputStream(uri,"w")).use { out->
                                file.inputStream().use { check(it.copyTo(out,128*1024)==item.size) }
                            }
                        }
                        ensureActive()
                        for(uri in rows)check(resolver.update(uri,ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING,0)
                        },null,null)==1)
                    } catch(e:Exception) {
                        rows.forEach { runCatching { resolver.delete(it,null,null) } }
                        throw e
                    }
                }
                saved=true
            } catch(e:CancellationException){throw e}
            catch(_:Exception){saveError=true}
            finally { saving=false }
        }
    }
    override fun onCleared() {
        transfer?.close()
        folder?.let { dir->Thread {dir.deleteRecursively()}.start() }
        result=null
    }
}

package app.twinwave

import android.app.Application
import android.content.*
import android.net.*
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.twinwave.core.*
import kotlinx.coroutines.*
import java.io.Closeable
import java.io.File
import java.net.Inet4Address
import java.util.UUID

enum class Phase { IDLE, QUICK_TAP, WEB_TAP, WEB_LIVE, OPENING, INVITE, MATCH, MOVING, DONE }

class WaveModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val area = File(app.cacheDir,"exchange")
    private val book = PersonalCards(File(app.noBackupFilesDir,"my-cards"))
    var cards by mutableStateOf<List<PersonalCard>>(emptyList())
    var bookOpen by mutableStateOf(false)
    var draft by mutableStateOf<Draft?>(null)
    var editId by mutableStateOf<String?>(null)
    var chosenId by mutableStateOf<String?>(null)
    private val prefs=app.getSharedPreferences("profiles",Context.MODE_PRIVATE)
    var linksEnabled by mutableStateOf(false)
    private var handedOff=false
    var autoGallery by mutableStateOf(prefs.getBoolean("auto",false))
        private set
    var galleryConfigured by mutableStateOf(prefs.contains("auto"))
        private set
    fun rememberGalleryPreference(enabled:Boolean) {
        prefs.edit { putBoolean("auto",enabled) }
        autoGallery=enabled
        galleryConfigured=true
    }
    var files by mutableStateOf<List<Payload>>(emptyList())
        private set
    val total get()=files.sumOf { it.item.size }
    var gallery by mutableStateOf(false)
        private set
    // A clipboard draft temporarily covers the current selection. It never enters
    // the file cache, the profile store, saved-instance state or background mode.
    var textDraft by mutableStateOf<String?>(null)
        private set
    val manual get()=textDraft!=null || styling || session || error.isNotBlank() || busy || draft!=null || bookOpen || exchangeConsent || receiving ||
        files.isNotEmpty() || (card!=null && (chosenId==null || chosenId!=backgroundSource))
    private val backgroundSource get()=BackgroundMode.source(getApplication())
    var exchangeConsent by mutableStateOf(false)
    var exchanging by mutableStateOf(false)
        private set
    var browserConnected by mutableStateOf(false)
        private set
    var listening by mutableStateOf(false)
    var blockedNfcLaunch by mutableStateOf(false)
    var nativePeer by mutableStateOf(false)
        private set
    var appOnly by mutableStateOf(false)
        private set
    fun reviewAutomaticRoute() {
        if(!appOnly || phase!=Phase.WEB_TAP || tagRead)return
        cancelSession()
        // Reconfirm the hosting choice before switching back to a web invitation.
        gallery=false
        exchangeConsent=textDraft==null
    }
    var styling by mutableStateOf(false)
    var waitingReply by mutableStateOf(false)
        private set
    val exchangeCard get() = card?.let { runCatching { Exchange.publicCard(it) }.getOrNull() }
    var viaInternet by mutableStateOf(false)
        private set
    var showLink by mutableStateOf(false)
        private set
    var seconds by mutableIntStateOf(120)
        private set
    private var relay: Closeable? = null
    private val main = Handler(Looper.getMainLooper())
    var phase by mutableStateOf(Phase.IDLE)
    var receiving by mutableStateOf(false)
    var selected by mutableStateOf<Payload?>(null)
    var card by mutableStateOf<Card?>(null)
    var invite by mutableStateOf("")
    var code by mutableStateOf("")
    var current by mutableStateOf<Item?>(null)
    var count by mutableLongStateOf(0L)
    var error by mutableStateOf("")
    var busy by mutableStateOf(false)
    var gesture by mutableStateOf(false)
    var saved by mutableStateOf(false)
    internal var contactSave by mutableStateOf<ContactTask?>(null)
        private set
    var account by mutableStateOf("")
    var authAction: GoogleAction? = null
    private var saveToken: String? = null
    var tag by mutableStateOf<Type4Tag?>(null)
        private set
    var nfcAvailable by mutableStateOf(false)
    var tagRead by mutableStateOf(false)
        private set
    private var active: PeerHost? = null
    private var attempt = 0
    val session get() = phase != Phase.IDLE && phase != Phase.DONE
    val awaitingNativeReturn get()=phase==Phase.WEB_LIVE && exchanging && tagRead &&
        nativePeer && (waitingReply || (relay as? Exchange)?.receiptConfirmed==true)

    init {
        viewModelScope.launch {
            val initial = withContext(Dispatchers.IO) { book.all() }
            if (cards.isEmpty()) cards = initial
            if (!busy && !session && !bookOpen && draft==null && textDraft==null && selected==null && !gallery && error.isEmpty())
                initial.find { it.id==prefs.getString("chosen",null) }?.let(::choose)
        }
        viewModelScope.launch(Dispatchers.IO) {
            area.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }
                ?.forEach { it.deleteRecursively() }
        }
    }
    private fun job(action: suspend () -> Unit) {
        if (busy || session) return
        busy = true
        error = ""
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Could not complete that action" }
            finally { busy = false }
        }
    }
    private fun local(name: String): File {
        val dir = File(area,UUID.randomUUID().toString())
        check(dir.mkdirs())
        return File(dir,safeName(name))
    }
    private fun disposeSelection() {
        contactSave=null
        // FileProvider grants may still be in use after the receiving activity opens.
        // Handed-off files are removed by the normal age-based cache sweep.
        if(handedOff){ handedOff=false;return }
        val old = files.ifEmpty { listOfNotNull(selected) }
        if (old.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) {
            old.forEach { it.file.parentFile?.deleteRecursively() }
        }
    }
    private fun select(payload: Payload, parsed: Card?) {
        disposeSelection()
        gallery=false
        files=emptyList()
        exchangeConsent=false
        exchanging = false; waitingReply = false
        chosenId = null
        viaInternet = false
        selected = payload
        card = parsed
        receiving = false
        phase = Phase.IDLE
        saved = false
    }
    private fun parse(p: Payload): Card? {
        if (!p.item.name.endsWith(".vcf",true) && !p.item.type.contains("vcard",true)) return null
        require(p.item.size <= VCard.MAX_BYTES) { "Card too large to preview. Save the original file." }
        return VCard.decode(p.file.readText())
    }
    private fun copyOne(uri:Uri, remaining:Long, fallbackType:String?):Payload {
        require(uri.scheme=="content") { "Choose an item from Photos or Files." }
        val type=resolver.getType(uri)?.substringBefore(';')?.lowercase()
            ?: fallbackType?.takeUnless { '*' in it } ?: "application/octet-stream"
        val name=runCatching {
            resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                if(it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: ("Shared."+(android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "bin"))
        val f=local(name)
        try {
            val max=minOf(remaining,f.parentFile!!.usableSpace - 32L*1024*1024)
            val stream=resolver.openInputStream(uri) ?: error("File unavailable. Choose it again.")
            stream.use { source ->
                f.outputStream().use { out ->
                    val buf=ByteArray(128*1024)
                    var size=0L
                    while(true){
                        val n=source.read(buf)
                        if(n<0)break
                        size+=n
                        require(size<=max) { "Choose up to 128 MiB in total and check free space." }
                        out.write(buf,0,n)
                    }
                    require(size>0) { "Empty files can’t be shared." }
                }
            }
            return Payload(Item(f.name,f.length(),type),f)
        } catch(e:Exception){ f.parentFile?.deleteRecursively();throw e }
    }
    fun beginText(value:String) {
        if (session || busy || draft!=null || account.isNotBlank() || authAction!=null) return
        if (phase==Phase.DONE) clear()
        styling=false
        bookOpen=false
        exchangeConsent=false
        error=""
        updateText(value)
    }
    fun updateText(value:String) {
        if (session) return
        if(value.length>Exchange.MAX_TEXT) {
            if(textDraft==null)textDraft=""
            error="Choose a shorter message."
            return
        }
        textDraft=value
        error=""
    }
    fun closeText() {
        if(session)return
        textDraft=null
        error=""
        phase=Phase.IDLE
        viaInternet=false
        if(selected==null && !busy)cards.find { it.id==prefs.getString("chosen",null) }?.let(::choose)
    }
    fun pick(uri:Uri)=pickMany(listOf(uri))
    fun pickMany(uris:List<Uri>,external:Boolean=false,type:String?=null,text:String?=null) {
        // A second Android share can arrive before the sender presses Done.
        if(phase==Phase.DONE && textDraft!=null)textDraft=null
        if (busy || session || draft!=null || textDraft!=null || authAction!=null || account.isNotBlank()) {
            error="Finish the current action, then share again."
            return
        }
        styling=false
        bookOpen=false
        exchangeConsent=false
        if(text!=null && uris.isEmpty()) {
            beginText(text)
            return
        }
        job {
            val results=mutableListOf<Payload>()
            try {
                val parsed=withContext(Dispatchers.IO) {
                    require(uris.size in 1..Exchange.MAX_FILES) { "Choose 1–20 items to share." }
                    for(uri in uris)results.add(copyOne(uri,Exchange.MAX_MEDIA-results.sumOf { it.item.size },type))
                    if(results.size>1)require(results.none { it.item.type.contains("vcard",true) || it.item.name.endsWith(".vcf",true) }) { "Open one contact card at a time." }
                    parse(results.first())
                }
                select(results.first(),parsed)
                if(parsed==null) {
                    files=results.toList()
                    gallery=external
                    // All external shares use the HTTPS invitation, including upgrades
                    // from 0.11.1 where the persistent paired-app default was enabled.
                    exchangeConsent=external
                }
            } catch(e:Exception) {
                results.forEach { it.file.parentFile?.deleteRecursively() }
                if(e is CancellationException)throw e
                error=if(e is IllegalArgumentException)e.message.orEmpty() else "Can’t open this item. Choose it again from Photos or Files."
            }
        }
    }
    fun importProfile() {
        if (session || busy || card==null) return
        editId=null
        draft=Draft.from(requireNotNull(card))
        error=""
    }
    fun portrait(uri:Uri)=job {
        val original=draft ?: return@job
        val result=withContext(Dispatchers.IO) { cropPortrait(resolver,uri) }
        draft=original.copy(look=original.look.copy(jpeg=result))
    }
    private suspend fun stage(c: Card) {
        val p = withContext(Dispatchers.IO) {
            val f = local("Contact.vcf")
            f.writeText(VCard.encode(c))
            Payload(Item(f.name,f.length(),"text/vcard"),f)
        }
        select(p,c)
    }
    fun edit(person: PersonalCard? = null) {
        if (session || busy) return
        error = ""
        editId = person?.id
        draft = person?.let { Draft.from(it.card) } ?: Draft()
    }
    fun quitEditor() {
        if (!busy) { draft = null; editId = null; error = "" }
    }
    fun choose(person: PersonalCard) = job {
        stage(person.card)
        chosenId = person.id
        prefs.edit { putString("chosen",person.id) }
        bookOpen = false
    }
    fun saveDraft() = job {
        val fields = requireNotNull(draft)
        val id = editId
        val person = withContext(Dispatchers.IO) { book.save(fields,id) }
        if (id != null) BackgroundMode.invalidate(getApplication(),id)
        cards = listOf(person) + cards.filterNot { it.id == person.id }
        editId = person.id
        stage(person.card)
        chosenId = person.id
        prefs.edit { putString("chosen",person.id) }
        draft = null
        editId = null
        bookOpen = false
    }
    fun remove(person: PersonalCard) = job {
        BackgroundMode.invalidate(getApplication(),person.id)
        withContext(Dispatchers.IO) { book.remove(person.id) }
        cards = cards.filterNot { it.id == person.id }
        if(prefs.getString("chosen",null)==person.id) prefs.edit { remove("chosen") }
        if (chosenId == person.id) clear()
    }
    fun authorized(action: GoogleAction, token: String) = job {
        if (action == GoogleAction.PROFILE) {
            stage(withContext(Dispatchers.IO) { Google.me(token) })
        } else {
            val email = withContext(Dispatchers.IO) { Google.account(token) }
            require(email.isNotBlank())
            saveToken = token
            account = email
        }
    }
    fun dismissSave() { account = ""; saveToken = null }
    fun saveGoogle() {
        val token = saveToken ?: return
        val c = card ?: return
        dismissSave()
        job {
            withContext(Dispatchers.IO) { Google.save(token,c) }
            saved = true
        }
    }
    fun export(uri: Uri) = job {
        val p = requireNotNull(selected)
        withContext(Dispatchers.IO) {
            resolver.openOutputStream(uri,"wt")!!.use { out -> p.file.inputStream().use { it.copyTo(out,128*1024) } }
        }
    }
    fun onBackTap() {
        if (textDraft!=null || styling || BackgroundMode.setupOpen || draft != null || bookOpen || busy || account.isNotEmpty() || exchangeConsent || authAction != null ||
            selected == null || phase != Phase.IDLE) return
        if(exchangeCard!=null || files.isNotEmpty()) exchangeConsent=true
    }

    // Explicit, single-use choice in More options. Never route Gallery or a back tap here.
    fun armPairedQuick(){
        if(files.isEmpty() || busy || phase!=Phase.IDLE)return
        exchangeConsent=false
        error=""
        viaInternet=false
        count=0
        nfcAvailable=false
        val id=++attempt
        phase=Phase.QUICK_TAP
        tag=Type4Tag.quick {
            // Leave time to return the final APDU before switching activities.
            main.postDelayed({
                if(attempt==id && phase==Phase.QUICK_TAP && TapService.foreground)tagRead=true
            },380L)
        }
        viewModelScope.launch {
            delay(120000)
            if(attempt==id && phase==Phase.QUICK_TAP){
                cancelSession()
                error="Quick Share tap expired. Choose it again to retry."
            }
        }
    }
    fun openQuick(owner:android.app.Activity){
        if(files.isEmpty() || busy || phase !in listOf(Phase.IDLE,Phase.QUICK_TAP) || !TapService.foreground)return
        cancelSession()
        TapService.pauseAfterQuick()
        if(QuickShare.send(owner,files))handedOff=true
        else error="Couldn’t open Quick Share. Choose Tap to share instead."
    }
    fun useBrowser(){
        if(phase==Phase.QUICK_TAP)cancelSession()
        if(!session && !busy && files.isNotEmpty())exchangeConsent=true
    }

    // The host receives only a static asset. The personal fields are encoded
    // separately after the host is ready, and sent on a full NFC read or QR.
    fun prepareExchange(customPage: String?,direct:Boolean=false) {
        val message=textDraft
        if ((!exchangeConsent && message==null) || busy || phase!=Phase.IDLE || draft != null || bookOpen || authAction != null) return
        if(message!=null && !Exchange.validText(message)) { error="Choose a shorter message.";return }
        val offer=if(message==null)exchangeCard else null
        if(offer==null && files.isEmpty() && message==null)return
        exchangeConsent = false
        browserConnected = false
        nativePeer=false
        appOnly=direct
        val id = ++attempt
        val publisher = PageHost()
        relay = publisher
        exchanging = offer!=null
        waitingReply = false
        receiving = false
        viaInternet = true
        current = if (offer==null && message==null) selected?.item else null
        error = ""
        phase = Phase.OPENING
        if(direct) {
            publisher.close()
            // This placeholder is stripped before encoding the app-only record.
            // No page preparation or HTTP request occurs until the actual tap.
            val swap=Exchange(offer,"https://twinwave.invalid/").sender(isPixelPhone(),true)
            relay=swap
            armWeb(id,swap)
            return
        }
        viewModelScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    ExchangePage.prepare(getApplication(),publisher,customPage).url
                }
                if (attempt != id) return@launch
                val swap = Exchange(offer,page).sender(isPixelPhone())
                relay = swap
                armWeb(id,swap)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (attempt == id) {
                    cancelSession()
                    error = "Couldn’t prepare the exchange page. Check internet access and try again."
                }
            } finally { publisher.close() }
        }
    }

    private fun armWeb(id: Int, swap: Exchange) {
        browserConnected=false
        swap.presentation(WaveStyle.read(getApplication()).glow) {
            main.post {
                if (attempt==id && phase==Phase.WEB_LIVE) {
                    browserConnected=true
                    nativePeer=swap.nativePeer
                    showLink=false
                }
            }
        }
        val duration=Exchange.SECONDS
        count = 0
        error = ""
        showLink = false
        tagRead = false
        seconds = duration
        invite = if(textDraft==null)swap.readerUrl else swap.textReaderUrl(
            QuickBatch.skipDevice(android.os.Build.MANUFACTURER,android.os.Build.MODEL))
        phase = Phase.WEB_TAP
        armInvitation(id)
        viewModelScope.launch {
            val deadline = android.os.SystemClock.elapsedRealtime() + duration * 1000L
            while (id == attempt && session) {
                val left = deadline - android.os.SystemClock.elapsedRealtime()
                if (left <= 0) {
                    val warning = when {
                        waitingReply -> "Your card was sent. The return window has closed."
                        receiving -> "No card received in time. Request a new link."
                        else -> "Share timed out. Start a fresh tap."
                    }
                    cancelSession()
                    error = warning
                    break
                }
                seconds = ((left + 999)/1000).toInt()
                delay(500)
            }
        }
    }
    private fun armInvitation(id:Int) {
        val read:()->Unit = {
            main.post {
                if (id == attempt && phase == Phase.WEB_TAP && TapService.foreground) {
                    tagRead = true
                    connectInternet()
                }
            }
        }
        tag=if(appOnly)Type4Tag.direct(NativeInvite.packet(invite),read)
            else Type4Tag.browser(invite,read)
    }
    fun revealQR() {
        if (appOnly || browserConnected || (phase != Phase.WEB_TAP && phase != Phase.WEB_LIVE)) return
        showLink = true
        if (phase == Phase.WEB_TAP) connectInternet()
    }
    private fun connectInternet() {
        val transfer = relay ?: return
        if (phase != Phase.WEB_TAP) return
        // The sender has explicitly prepared this card. A QR handoff keeps manual returns.
        if(tagRead && exchanging) (transfer as? Exchange)?.enableTapReturn()
        val saveGrant=ContactAuto.capture(getApplication(),tagRead && exchanging)
        val id = attempt
        phase = Phase.WEB_LIVE
        // Allow the NFC controller to return the final chunk. Keep the link
        // available on screen for a manual QR retry but stop further NFC reads.
        viewModelScope.launch {
            delay(450)
            if (attempt == id && phase == Phase.WEB_LIVE) { tag = null; TapService.tag = null }
        }
        viewModelScope.launch {
            try {
                require(transfer is Exchange)
                val message=textDraft
                if(message!=null) {
                    withContext(Dispatchers.IO) { transfer.sendText(message) }
                    if(attempt!=id)return@launch
                    textDraft="" // Only the success indicator is needed now.
                } else if(!exchanging) {
                    val batch=files
                    withContext(Dispatchers.IO) {
                        transfer.sendMedia(batch) { n ->
                            main.post { if (attempt==id && phase==Phase.WEB_LIVE) { count=n; showLink=false } }
                        }
                    }
                    if(attempt!=id)return@launch
                    count=total
                } else {
                    val received = withContext(Dispatchers.IO) {
                        transfer.confirmReplies().run {
                            main.post {
                                if (id == attempt && phase == Phase.WEB_LIVE) {
                                    waitingReply = true
                                    showLink = false
                                    invite = ""
                                }
                            }
                        }
                    }
                    if (attempt != id) return@launch
                    if (received == null) {
                        phase = Phase.DONE
                        return@launch
                    }
                    // If the sender minimized a manual share while waiting, a
                    // temporary cache file alone would leave no visible reply.
                    val app=getApplication<Application>()
                    var task:ContactTask?=null
                    if(transfer.nativePeer && !TapService.foreground) {
                        val stored=withContext(Dispatchers.IO) {
                            runCatching { BackgroundMode.inbox(app).saveReply(received) }.getOrNull()
                        }
                        if(id!=attempt)return@launch
                        task=ContactAuto.received(app,received.card,saveGrant,true,stored?.id)
                        if(stored!=null) ReplyReview.arrived(app,stored.id,true,tagRead)
                    } else if(transfer.nativePeer) {
                        task=ContactAuto.received(app,received.card,saveGrant,true)
                    }
                    val incoming = withContext(Dispatchers.IO) {
                        val file = local("Received.vcf")
                        try {
                            file.writeBytes(received.bytes)
                            Payload(Item(file.name,file.length(),"text/vcard"),file)
                        } catch (e: Exception) {
                            file.parentFile?.deleteRecursively()
                            throw e
                        }
                    }
                    if (id != attempt) {
                        withContext(Dispatchers.IO) { incoming.file.parentFile?.deleteRecursively() }
                        return@launch
                    }
                    receiving = true
                    disposeSelection()
                    contactSave=task
                    selected = incoming
                    current = incoming.item
                    card = received.card
                    chosenId = null
                    saved = false
                    count = incoming.item.size
                }
                if (id == attempt) phase = Phase.DONE
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (id == attempt) {
                    phase = Phase.IDLE
                    viaInternet = false
                    // Errors from network libraries may include the private link.
                    error = when {
                        e is BadContact -> e.help
                        e is UnsupportedPhone -> "The other phone declined or is unsupported. Nothing was sent."
                        waitingReply -> "Your card was sent. Check the other phone for a reply."
                        else -> "Transfer not confirmed. Check both connections and try another tap."
                    }
                }
            } finally {
                if (id == attempt) {
                    disarm(); relay = null; showLink = false; waitingReply = false
                    if (phase != Phase.DONE) exchanging = false
                }
            }
        }
    }
    private fun wifi(): Inet4Address {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstNotNullOfOrNull { network ->
            if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) null
            else cm.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<Inet4Address>()?.firstOrNull { it.isSiteLocalAddress }
        } ?: error("Join the same private Wi-Fi as the iPhone. The Pixel must be a Wi-Fi client.")
    }
    fun start(incoming: Boolean) {
        if (session || busy || account.isNotEmpty() || authAction != null) return
        val send = if (incoming) null else selected ?: return
        if (!incoming && files.size>1) return
        viaInternet = false
        exchanging = false
        tagRead = false
        receiving = incoming
        val id = ++attempt
        error = ""
        count = 0
        current = send?.item
        code = ""
        phase = Phase.OPENING
        val events = object: PeerHost.Events {
            fun update(block: () -> Unit) { main.post { if (attempt == id && session) block() } }
            override fun invite(text: String) = update {
                invite = text
                TapService.invitation = text
                phase = Phase.INVITE
            }
            override fun match(code: String, item: Item) = update {
                disarm()
                this@WaveModel.code = code
                current = item
                phase = Phase.MATCH
            }
            override fun start(item: Item) = update { phase = Phase.MOVING }
            override fun progress(bytes: Long) = update { count = bytes }
        }
        viewModelScope.launch {
            val watchdog = launch {
                delay(60*60*1000L)
                if (attempt == id && session) { cancelSession(); error = "One-hour limit reached" }
            }
            try {
                val address = withContext(Dispatchers.IO) { wifi() }
                if (attempt != id) return@launch
                val host = PeerHost(address,send,area)
                active = host
                val result=withContext(Dispatchers.IO) { host.run(events) }
                if (attempt != id) return@launch
                if (result != null) {
                    chosenId = null
                    disposeSelection()
                    files=emptyList()
                    selected = result
                    saved = false
                    card = null
                    val decoded = withContext(Dispatchers.IO) { runCatching { parse(result) } }
                    if (attempt != id) return@launch
                    card = decoded.getOrNull()
                    error = decoded.exceptionOrNull()?.message.orEmpty()
                }
                phase = Phase.DONE
            } catch (e: Exception) {
                if (id == attempt) {
                    phase = Phase.IDLE
                    error = e.message ?: "Peer timed out. Check Wi-Fi and try again."
                }
            } finally {
                watchdog.cancel()
                if (id == attempt) { active = null; disarm() }
            }
        }
    }
    fun allow() { active?.decide(true) }
    private fun disarm() {
        tag = null
        tagRead = false
        invite = ""
        TapService.invitation = null
        TapService.tag = null
    }
    fun cancelSession() {
        attempt++
        disarm()
        exchanging = false
        waitingReply = false
        val oldRelay = relay
        relay = null
        showLink = false
        viaInternet = false
        val old = active
        active = null
        if (old != null || oldRelay != null)
            Thread { oldRelay?.close(); old?.close() }.start()
        phase = Phase.IDLE
    }
    fun clear() {
        textDraft=null
        disposeSelection()
        gallery=false; files=emptyList(); receiving=false; exchangeConsent=false
        chosenId = null; viaInternet = false; exchanging = false
        selected = null; card = null; saved = false; phase = Phase.IDLE; error = ""

    }
    fun home() {
        if(session || busy) return
        clear()
        cards.find { it.id==prefs.getString("chosen",null) }?.let(::choose)
    }
    override fun onCleared() { cancelSession(); dismissSave() }
}

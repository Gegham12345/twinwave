package app.twinwave

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.nfc.*
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.os.Build
import android.os.PatternMatcher
import android.os.SystemClock
import android.os.Bundle
import androidx.core.content.IntentCompat
import app.twinwave.core.*

internal fun isPixelPhone()=QuickBatch.skipDevice(Build.MANUFACTURER,Build.MODEL)

/** Both Android entry points accept the same bounded message. The second
 * record must be a Twinwave URI. Never navigate to its host. */
internal fun NdefMessage.invitationRecord():NdefRecord? {
    val input=records
    if(input.size==1)return input[0]
    if(input.size!=2)return null
    val (marker,uri)=input
    if(marker.id.isNotEmpty() || marker.tnf!=NdefRecord.TNF_MIME_MEDIA ||
        marker.toMimeType()!=Type4Tag.APP_MIME ||
        !marker.payload.contentEquals(byteArrayOf(Type4Tag.APP_MARKER)) ||
        uri.id.isNotEmpty() || uri.tnf!=NdefRecord.TNF_WELL_KNOWN ||
        !uri.type.contentEquals(NdefRecord.RTD_URI) || uri.payload.size !in 2..255 ||
        uri.payload.first()!=4.toByte())return null
    return runCatching {
        val packet=NativeInvite.packet(requireNotNull(uri.toUri()).toString())
        NdefRecord.createMime(Type4Tag.APP_MIME,packet.toByteArray())
    }.getOrNull()
}

/** Ordinary web links never grant automatic return. Compare the invitation
 * against the Type 4 record Android cached at discovery, before separation. */
internal fun Intent.discovered(record:NdefRecord):Boolean = runCatching {
    if(action!=NfcAdapter.ACTION_NDEF_DISCOVERED && action!=Intent.ACTION_VIEW)return false
    if(flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY!=0)return false
    val tag=IntentCompat.getParcelableExtra(this,NfcAdapter.EXTRA_TAG,Tag::class.java) ?: return false
    if(IsoDep::class.java.name !in tag.techList)return false
    val cached=Ndef.get(tag)?.cachedNdefMessage ?: return false
    if(cached.invitationRecord()!=record)return false
    val messages=IntentCompat.getParcelableArrayExtra(this,NfcAdapter.EXTRA_NDEF_MESSAGES,NdefMessage::class.java)
    messages==null || messages.singleOrNull()==cached
}.getOrDefault(false)

/** Foreground only. In one-tap mode use dispatch so two idle phones can
 * both poll and emulate. Dedicated reader mode disables card emulation. */
internal class NativeNfc(private val owner:MainActivity) {
    private val adapter=runCatching { NfcAdapter.getDefaultAdapter(owner) }.getOrNull()
    private var listening=false
    private var dispatch=false
    fun bothWays():Boolean {
        if(dispatch)return true
        stop()
        val nfc=adapter ?: return false
        return runCatching {
            // The NFC service fills in the tag on this explicit private target.
            val target=PendingIntent.getActivity(owner,24,Intent(owner,ForegroundTapActivity::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val web=IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
                addDataScheme("https")
                addDataAuthority(TapLinks.DOMAIN,null)
                addDataPath(TapLinks.PATH,PatternMatcher.PATTERN_LITERAL)
            }
            val app=IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply { addDataType(Type4Tag.APP_MIME) }
            nfc.enableForegroundDispatch(owner,target,arrayOf(web,app),null)
            dispatch=true
            true
        }.getOrDefault(false)
    }
    @Volatile private var generation=0
    fun start():Boolean {
        if(listening)return true
        if(dispatch)stop()
        val nfc=adapter ?: return false
        if(!nfc.isEnabled)return false
        val id=++generation
        return runCatching {
            nfc.enableReaderMode(owner,{tag->
                val record=runCatching read@{
                    val channel=IsoDep.get(tag) ?: return@read null
                    channel.use {
                        it.connect()
                        it.timeout=1800
                        NdefMessage(NativeReader.read(it::transceive)).invitationRecord()
                    }
                }.getOrNull()
                if(record!=null)owner.runOnUiThread {
                    if(generation==id && listening && owner.readyForAppTap() && BackgroundMode.unlocked(owner)) {
                        if(record.toMimeType()==Type4Tag.QUICK_MIME && record.payload.contentEquals(byteArrayOf(1))) {
                            if(!isPixelPhone()) QuickShare.receive(owner)
                        } else NativeDispatch.open(owner,record,true,nearby=true)
                    }
                }
            },NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,null)
            listening=true
            true
        }.getOrDefault(false)
    }
    fun stop() {
        generation++
        if(dispatch)runCatching { adapter?.disableForegroundDispatch(owner) }
        dispatch=false
        if(listening)runCatching { adapter?.disableReaderMode(owner) }
        listening=false
    }
}

internal object NativeDispatch {
    @Volatile var receiving=false
    private val seen=mutableMapOf<String,Long>()
    const val EXTRA="app.twinwave.NATIVE"
    private var pending:OneTap?=null
    private var contactSave:Pair<String,String>?=null
    fun takeSave(invite:NativeInvite):String? {
        val grant=contactSave
        contactSave=null
        return grant?.takeIf { it.first==invite.route }?.second
    }
    fun takeOneTap():OneTap? = pending.also { pending=null }
    fun open(owner:Activity,record:NdefRecord,allowUri:Boolean,nearby:Boolean) {
        if(!BackgroundMode.unlocked(owner)||receiving||BackgroundMode.inFlight)return
        runCatching {
            require(record.id.isEmpty())
            val packet=when {
                record.tnf==NdefRecord.TNF_MIME_MEDIA && record.toMimeType()==Type4Tag.APP_MIME ->
                    record.payload.decodeToString(throwOnInvalidSequence=true)
                allowUri && record.tnf==NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_URI) ->
                    NativeInvite.packet(requireNotNull(record.toUri()).toString())
                else -> return
            }
            val now=System.currentTimeMillis()
            val invitation=NativeInvite.parse(packet,now)
            seen.entries.removeAll { it.value<=now }
            if(invitation.route in seen)return
            contactSave=ContactAuto.capture(owner,nearby && !invitation.textOnly)?.let { invitation.route to it }
            pending=OneTap.begin(invitation,nearby && !BackgroundMode.setupOpen &&
                !(TapService.foreground && TapService.manual),BackgroundMode.oneTapApproval(owner),
                SystemClock.elapsedRealtime())
            owner.startActivity(Intent(owner,ReceiveActivity::class.java).putExtra(EXTRA,packet))
            seen[invitation.route]=invitation.deadline
        }
    }
}

/** A scoped Android web link, or the explicit Chrome handoff from 0.15.
 * Never follow a supplied URL or accept extras as invitation content. */
class BrowserTapActivity:Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val input=intent
        setIntent(Intent())
        runCatching {
            if(savedInstanceState==null && input.action==Intent.ACTION_VIEW &&
                input.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY==0) {
                val link=requireNotNull(input.dataString)
                val packet=if(link.startsWith("https://"))TapLinks.packet(link)
                    else NativeInvite.browserPacket(link)
                val nearby=link.startsWith("https://") && input.discovered(NdefRecord.createUri(link))
                NativeDispatch.open(this,NdefRecord.createMime(Type4Tag.APP_MIME,packet.toByteArray()),false,nearby)
            }
        }
        finish()
    }
}

// Older Android versions send HTTPS tags here. Also accept private MIME tags
// and 0.15 pairs, always requiring agreement between the tag and the intent.
class ForegroundTapActivity:AppTapActivity()
class LegacyAppTapActivity:AppTapActivity()
open class AppTapActivity:Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            if(savedInstanceState==null && intent.action==NfcAdapter.ACTION_NDEF_DISCOVERED &&
                intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY==0 &&
                IntentCompat.getParcelableExtra(intent,NfcAdapter.EXTRA_TAG,Tag::class.java)!=null) {
                val msg=IntentCompat.getParcelableArrayExtra(intent,NfcAdapter.EXTRA_NDEF_MESSAGES,NdefMessage::class.java)
                    ?.singleOrNull() as? NdefMessage
                val record=msg?.invitationRecord() ?: return@runCatching
                if(intent.type==Type4Tag.APP_MIME && intent.data==null) {
                    NativeDispatch.open(this,record,false,intent.discovered(record))
                } else if(intent.type==null && msg.records.size==1 &&
                    record.tnf==NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_URI)) {
                    val link=requireNotNull(intent.dataString)
                    require(record.toUri()?.toString()==link)
                    TapLinks.packet(link)
                    NativeDispatch.open(this,record,true,intent.discovered(record))
                }
            }
        }
        finish()
    }
}

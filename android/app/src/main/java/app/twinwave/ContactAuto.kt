package app.twinwave

import android.accounts.Account
import android.content.Context
import androidx.compose.runtime.*
import androidx.core.content.edit
import app.twinwave.core.*
import kotlinx.coroutines.*
import java.util.UUID

internal class ContactTask {
    var outcome by mutableStateOf(ContactOutcome.SAVING)
}

/** Only the user-selected account and an opaque generation are stored here.
 * A tap captured before opt-in or an account change cannot use the new account. */
internal object ContactAuto {
    private fun settings(c:Context)=c.getSharedPreferences("google-auto-save",Context.MODE_PRIVATE)
    private fun receipts(c:Context)=c.getSharedPreferences("google-auto-results",Context.MODE_PRIVATE)
    private val running=mutableStateMapOf<String,ContactTask>()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    fun destination(c:Context)=settings(c).getString("account",null)
    fun select(c:Context,account:Account?) {
        require(account==null || (account.type==GoogleBook.TYPE && account.name.isNotBlank()))
        settings(c).edit {
            clear()
            if(account!=null) {
                putString("account",account.name)
                putString("generation",UUID.randomUUID().toString())
            }
        }
    }
    fun capture(c:Context,nfc:Boolean)=if(nfc)settings(c).getString("generation",null) else null
    fun result(c:Context,id:String):ContactOutcome? {
        running[id]?.let { return it.outcome }
        val saved=receipts(c).getString(id,null) ?: return null
        return ContactOutcome.entries.find { it.name==saved && it!=ContactOutcome.SAVING } ?: ContactOutcome.REVIEW
    }
    fun remove(c:Context,id:String) { receipts(c).edit {remove(id)} }

    /** Called on the main thread at delivery, independent of screen creation.
     * Do not delay or retry the NFC protocol for a Contacts operation. */
    fun received(c:Context,card:Card,grant:String?,native:Boolean,inboxId:String?=null):ContactTask? {
        if(!native || grant==null || grant!=capture(c,true))return null
        val app=c.applicationContext
        val name=destination(app) ?: return null
        val task=ContactTask()
        if(inboxId!=null) {
            running[inboxId]=task
            receipts(app).edit { putString(inboxId,ContactOutcome.SAVING.name) }
        }
        scope.launch {
            val outcome=withContext(Dispatchers.IO) {
                GoogleBook.save(app,Account(name,GoogleBook.TYPE),card) {
                    grant==capture(app,true) && name==destination(app) && BackgroundMode.unlocked(app)
                }
            }
            task.outcome=outcome
            if(inboxId!=null) {
                if(receipts(app).contains(inboxId))receipts(app).edit { putString(inboxId,outcome.name) }
                running.remove(inboxId)
            }
        }
        return task
    }
}

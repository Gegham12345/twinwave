package app.twinwave

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Application
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import app.twinwave.core.*
import java.time.Duration
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

/** No device address book, Google service or real credentials. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class GoogleBookAndroidTest {
    private val app:Application get()=RuntimeEnvironment.getApplication()
    private val selected=Account("one@example.test","com.google")
    private val other=Account("two@example.test","com.google")
    private val contact=Card("Ani Example",name=listOf("Example","Ani","","",""),
        phones=listOf(Entry("+374 91 123456","mobile")),emails=listOf(Entry("ani@example.test","home")),
        title="Design",company="Field",note="Private",look=Look("Dusk","Private",links=listOf(Look.link("GitHub","test-ani"))))
    private val authority=ContactsContract.AUTHORITY
    class Store:ContentProvider() {
        val raw=mutableListOf<ContentValues>()
        val rows=mutableListOf<ContentValues>()
        var failScan=false
        var race=false
        var uncertain=false
        override fun onCreate()=true
        override fun query(uri:Uri,cols:Array<out String>?,where:String?,args:Array<out String>?,order:String?):MatrixCursor? {
            if(uri==Data.CONTENT_URI && failScan)return null
            val fields=cols?.toList() ?: listOf(Data._ID)
            val cursor=MatrixCursor(fields.toTypedArray())
            if(uri==Data.CONTENT_URI) {
                check(where!=null && args?.size==4)
                for(row in rows) if(row.getAsString(Data.MIMETYPE) in args)
                    cursor.addRow(fields.map { row[it] })
                if(race) {
                    rows.add(ContentValues().apply {
                        put(Data.MIMETYPE,Phone.CONTENT_ITEM_TYPE)
                        put(Data.CONTACT_ID,900L)
                        put(Phone.NUMBER,"+37491123456")
                    })
                    race=false
                }
            } else {
                if(uncertain)return null
                check(uri.toString().startsWith(RawContacts.CONTENT_URI.toString()+"/"))
                val account=raw[ContentUris.parseId(uri).toInt()-1]
                cursor.addRow(fields.map{account[it]})
            }
            return cursor
        }
        override fun insert(uri:Uri,values:ContentValues?):Uri {
            val copy=ContentValues(checkNotNull(values))
            if(uri==RawContacts.CONTENT_URI) {
                raw.add(copy)
                return ContentUris.withAppendedId(uri,raw.size.toLong())
            }
            check(uri==Data.CONTENT_URI)
            copy.put(Data.CONTACT_ID,copy.getAsLong(Data.RAW_CONTACT_ID))
            rows.add(copy)
            return ContentUris.withAppendedId(uri,rows.size.toLong())
        }
        override fun update(u:Uri,v:ContentValues?,w:String?,a:Array<out String>?):Int=error("No updates allowed")
        override fun delete(u:Uri,w:String?,a:Array<out String>?):Int=error("No deletes allowed")
        override fun getType(u:Uri):String?=null
    }
    private fun init():Store {
        val store=Robolectric.setupContentProvider(Store::class.java,authority)
        shadowOf(app).grantPermissions(*GoogleBook.permissions)
        ContentResolver.setMasterSyncAutomatically(true)
        for(account in listOf(selected,other)) {
            shadowOf(AccountManager.get(app)).addAccount(account)
            ContentResolver.setIsSyncable(account,authority,1)
            ContentResolver.setSyncAutomatically(account,authority,true)
        }
        check(GoogleBook.ready(app,selected))
        return store
    }
    fun enableSave():Store {
        val store=init()
        ContactAuto.select(app,selected)
        return store
    }
    private fun put(card:Card=contact)=GoogleBook.save(app,selected,card){true}
    @Test fun oneAccountOneContactAndPublicFieldsOnly() {
        val s=init()
        assertEquals(ContactOutcome.SAVED,put())
        assertEquals("one@example.test",s.raw.single().getAsString(RawContacts.ACCOUNT_NAME))
        assertEquals("com.google",s.raw.single().getAsString(RawContacts.ACCOUNT_TYPE))
        assertEquals(setOf(StructuredName.CONTENT_ITEM_TYPE,Phone.CONTENT_ITEM_TYPE,Email.CONTENT_ITEM_TYPE,
            Organization.CONTENT_ITEM_TYPE,Website.CONTENT_ITEM_TYPE),s.rows.map{it.getAsString(Data.MIMETYPE)}.toSet())
        assertTrue(s.rows.all { it.getAsLong(Data.RAW_CONTACT_ID)==1L })
        assertFalse(s.rows.toString().contains("Private"))
        assertEquals(ContactOutcome.EXISTING,put())
        assertEquals(ContactOutcome.EXISTING,put(Card("Other",phones=listOf(Entry("00374 91-12-34-56")))))
        assertEquals(ContactOutcome.EXISTING,put(Card("Another",emails=listOf(Entry("ANI@EXAMPLE.TEST")))))
        assertEquals(ContactOutcome.REVIEW,put(Card("Ani Example",phones=listOf(Entry("+12025550132")))))
        assertEquals(ContactOutcome.SAVED,put(Card("Different Person",phones=listOf(Entry("+12025550132")))))
        assertEquals(2,s.raw.size)
    }
    @Test fun simultaneousTapsInsertOnce() {
        val s=init()
        val workers=Executors.newFixedThreadPool(4)
        try {
            val results=(1..8).map {workers.submit<ContactOutcome>{put()}}.map{it.get(8,TimeUnit.SECONDS)}
            assertEquals(1,results.count{it==ContactOutcome.SAVED})
            assertEquals(7,results.count{it==ContactOutcome.EXISTING})
            assertEquals(1,s.raw.size)
        } finally {workers.shutdownNow()}
    }
    @Test fun noWriteWhenSyncIsOffAccountMissingOrAccessRevoked() {
        val s=init()
        ContentResolver.setSyncAutomatically(selected,authority,false)
        assertEquals(ContactOutcome.UNAVAILABLE,put())
        ContentResolver.setSyncAutomatically(selected,authority,true)
        assertEquals(ContactOutcome.UNAVAILABLE,GoogleBook.save(app,Account("missing@example.test","com.google"),contact){true})
        var active=true
        assertEquals(ContactOutcome.UNAVAILABLE,GoogleBook.save(app,selected,contact){active.also {active=false}})
        shadowOf(app).denyPermissions(android.Manifest.permission.WRITE_CONTACTS)
        assertEquals(ContactOutcome.UNAVAILABLE,put())
        assertTrue(s.raw.isEmpty())
    }
    @Test fun scanFailureAndInterveningChangesStopTheBatch() {
        val s=init()
        s.failScan=true
        assertEquals(ContactOutcome.FAILED,put())
        s.failScan=false
        s.race=true
        assertEquals(ContactOutcome.FAILED,put())
        assertTrue(s.raw.isEmpty())
        assertEquals(ContactOutcome.EXISTING,put())
    }
    @Test fun uncertainWriteIsNeverRepeated() {
        val s=init()
        s.uncertain=true
        assertEquals(ContactOutcome.FAILED,put())
        assertEquals(1,s.raw.size)
        s.uncertain=false
        assertEquals(ContactOutcome.EXISTING,put())
        assertEquals(1,s.raw.size)
    }
    @Test fun optInNativeOnlyPinnedToTheSameAccountAndSavedReceipt() {
        val s=init()
        ContactAuto.select(app,null)
        assertNull(ContactAuto.capture(app,true))
        ContactAuto.select(app,selected)
        val token=ContactAuto.capture(app,true)!!
        assertNull(ContactAuto.capture(app,false))
        assertNull(ContactAuto.received(app,contact,token,false))
        ContactAuto.select(app,other)
        assertNull(ContactAuto.received(app,contact,token,true))
        assertTrue(s.raw.isEmpty())
        val task=ContactAuto.received(app,contact,ContactAuto.capture(app,true),true,"saved-id")!!
        repeat(100){
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            if(task.outcome==ContactOutcome.SAVING)Thread.sleep(10)
        }
        assertEquals(ContactOutcome.SAVED,task.outcome)
        assertEquals(ContactOutcome.SAVED,ContactAuto.result(app,"saved-id"))
        assertEquals(other.name,s.raw.single().getAsString(RawContacts.ACCOUNT_NAME))
        ContactAuto.remove(app,"saved-id")
        assertNull(ContactAuto.result(app,"saved-id"))
    }
}

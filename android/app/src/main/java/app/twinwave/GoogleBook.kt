package app.twinwave

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.*
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import app.twinwave.core.*
import java.util.Locale

/** Write a Google raw contact through Android's sync provider. No account
 * fallback, no OAuth token and no address book upload by Twinwave. */
internal object GoogleBook {
    const val TYPE="com.google"
    val permissions=arrayOf(Manifest.permission.READ_CONTACTS,Manifest.permission.WRITE_CONTACTS)
    fun allowed(c:Context)=permissions.all { c.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }
    fun ready(c:Context,account:Account):Boolean=runCatching {
        val authority=ContactsContract.AUTHORITY
        account.type==TYPE && account.name.isNotBlank() && allowed(c) &&
            AccountManager.get(c).getAccountsByType(TYPE).contains(account) &&
            ContentResolver.getIsSyncable(account,authority)>0 &&
            ContentResolver.getMasterSyncAutomatically() &&
            ContentResolver.getSyncAutomatically(account,authority)
    }.getOrDefault(false)

    private fun country(c:Context):String {
        val telephony=c.getSystemService(TelephonyManager::class.java)
        return sequenceOf(runCatching { telephony?.simCountryIso }.getOrNull(),
            runCatching { telephony?.networkCountryIso }.getOrNull(),Locale.getDefault().country)
            .firstOrNull { it?.length==2 }?.uppercase(Locale.ROOT).orEmpty()
    }
    private val types=arrayOf(Phone.CONTENT_ITEM_TYPE,Email.CONTENT_ITEM_TYPE,
        StructuredName.CONTENT_ITEM_TYPE,Website.CONTENT_ITEM_TYPE)
    private const val filter=Data.MIMETYPE+" IN (?,?,?,?)"
    private val columns=arrayOf(Data.CONTACT_ID,Data.MIMETYPE,Data.DATA1,Phone.NORMALIZED_NUMBER)

    private fun scan(r:ContentResolver,match:ContactMatch):Int {
        val cursor=checkNotNull(r.query(Data.CONTENT_URI,columns,filter,types,null))
        return cursor.use { rows->
            var count=0
            while(rows.moveToNext()) {
                count++
                val value=rows.getString(2) ?: continue
                val id=rows.getLong(0)
                when(rows.getString(1)) {
                    Phone.CONTENT_ITEM_TYPE -> match.phone(id,value,rows.getString(3))
                    Email.CONTENT_ITEM_TYPE -> match.mail(id,value)
                    StructuredName.CONTENT_ITEM_TYPE -> match.display(value)
                    Website.CONTENT_ITEM_TYPE -> match.website(id,value)
                }
            }
            check(count==rows.count)
            count
        }
    }

    private fun create(r:ContentResolver,account:Account,card:Card,count:Int) {
        val ops=ArrayList<ContentProviderOperation>()
        // Fail the whole batch if the address book gained or lost rows since the scan.
        ops.add(ContentProviderOperation.newAssertQuery(Data.CONTENT_URI)
            .withSelection(filter,types).withExpectedCount(count).build())
        val raw=ops.size
        ops.add(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
            .withValue(RawContacts.ACCOUNT_TYPE,account.type)
            .withValue(RawContacts.ACCOUNT_NAME,account.name).build())
        val name=ContentValues().apply {
            put(Data.MIMETYPE,StructuredName.CONTENT_ITEM_TYPE)
            put(StructuredName.DISPLAY_NAME,card.display)
            val parts=listOf(StructuredName.FAMILY_NAME,StructuredName.GIVEN_NAME,
                StructuredName.MIDDLE_NAME,StructuredName.PREFIX,StructuredName.SUFFIX)
            parts.zip(card.name).forEach { (key,value)->if(value.isNotBlank())put(key,value) }
        }
        for(row in listOf(name)+contactRows(card)) {
            ops.add(ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID,raw).withValues(row).build())
        }
        val result=r.applyBatch(ContactsContract.AUTHORITY,ops)
        check(result.size==ops.size)
        val uri=checkNotNull(result[raw].uri)
        checkNotNull(r.query(uri,arrayOf(RawContacts.ACCOUNT_TYPE,RawContacts.ACCOUNT_NAME),
            null,null,null)).use {
            check(it.moveToFirst() && it.getString(0)==account.type && it.getString(1)==account.name)
        }
    }

    // All callbacks (first card, foreground reply and standby reply) use this
    // one lock. A second tap sees the first committed write before deciding.
    @Synchronized
    fun save(c:Context,account:Account,incoming:Card,current:()->Boolean):ContactOutcome {
        if(!current() || !ready(c,account))return ContactOutcome.UNAVAILABLE
        return try {
            val card=Exchange.publicCard(incoming)
            val region=country(c)
            val match=ContactMatch(card) { value->
                if(region.isEmpty())null else PhoneNumberUtils.formatNumberToE164(value,region)
            }
            val count=scan(c.contentResolver,match)
            match.skip()?.let { return it }
            if(!current() || !ready(c,account))return ContactOutcome.UNAVAILABLE
            create(c.contentResolver,account,card,count)
            ContactOutcome.SAVED
        } catch(_:SecurityException) {
            ContactOutcome.UNAVAILABLE
        } catch(_:Exception) {
            // An ambiguous write is never repeated, even if the provider disconnected.
            ContactOutcome.FAILED
        }
    }
}

package app.twinwave

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.twinwave.core.ContactOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun GoogleSavePanel(owner:Activity) {
    val tr=uiWords()
    val scope=rememberCoroutineScope()
    var selected by remember { mutableStateOf(ContactAuto.destination(owner)) }
    var candidate by remember { mutableStateOf<Account?>(null) }
    var issue by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    val ready by produceState(true,selected,BackgroundMode.inboxVersion) {
        val name=selected
        value=name==null || withContext(Dispatchers.IO){GoogleBook.ready(owner,Account(name,GoogleBook.TYPE))}
    }
    val accountPicker=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result->
        if(result.resultCode==Activity.RESULT_OK) {
            val data=result.data
            val name=data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            val type=data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE)
            if(type==GoogleBook.TYPE && !name.isNullOrBlank()) {
                val account=Account(name,type)
                checking=true
                scope.launch {
                    val ok=withContext(Dispatchers.IO){GoogleBook.ready(owner,account)}
                    checking=false
                    if(ok)candidate=account else issue=R.string.tw_google_unavailable
                }
            } else issue=R.string.tw_google_unavailable
        }
    }
    fun choose() {
        runCatching {
            accountPicker.launch(AccountManager.newChooseAccountIntent(null,null,arrayOf(GoogleBook.TYPE),
                null,null,null,null))
        }.onFailure { issue=R.string.tw_google_unavailable }
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if(GoogleBook.allowed(owner))choose() else issue=R.string.tw_google_permissions
    }
    fun start() {
        issue=0
        if(GoogleBook.allowed(owner))choose() else request.launch(GoogleBook.permissions)
    }
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(tr(R.string.tw_google_autosave),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                    Text(selected ?: tr(R.string.tw_google_hint),style=MaterialTheme.typography.bodyMedium)
                }
                Switch(checked=selected!=null,enabled=!checking,onCheckedChange={on->
                    if(on)start() else {
                        ContactAuto.select(owner,null)
                        issue=0
                        selected=null
                    }
                })
            }
            if(checking)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(issue!=0 || !ready)Text(tr(if(issue!=0)issue else R.string.tw_google_unavailable),
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            if(selected!=null)TextButton(onClick={start()},enabled=!checking){ Text(tr(R.string.tw_google_choose)) }
        }
    }
    candidate?.let { account->
        AlertDialog(onDismissRequest={candidate=null},
            title={Text(tr(R.string.tw_google_autosave))},
            text={Text(tr(R.string.tw_google_consent,account.name))},
            confirmButton={Button(onClick={
                ContactAuto.select(owner,account)
                selected=account.name
                candidate=null
            }) {Text(tr(R.string.tw_enable))}},
            dismissButton={TextButton(onClick={candidate=null}) {Text(tr(R.string.tw_cancel))}})
    }
}

@Composable
internal fun ContactActions(status:ContactOutcome?,manual:@Composable ()->Unit) {
    if(status==null) { manual();return }
    val tr=uiWords()
    val context=LocalContext.current
    val label=when(status) {
        ContactOutcome.SAVING -> R.string.tw_google_saving
        ContactOutcome.SAVED -> R.string.tw_google_saved
        ContactOutcome.EXISTING -> R.string.tw_google_existing
        ContactOutcome.REVIEW -> R.string.tw_google_review
        ContactOutcome.UNAVAILABLE -> R.string.tw_google_unavailable
        ContactOutcome.FAILED -> R.string.tw_google_failed
    }
    val positive=status==ContactOutcome.SAVED || status==ContactOutcome.EXISTING
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        if(status==ContactOutcome.SAVING)CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
        if(positive)Symbol(Glyph.CHECK,tint=MaterialTheme.colorScheme.primary,dp=21)
        Text(tr(label),style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold)
    }
    if(status==ContactOutcome.UNAVAILABLE)manual()
    if(status==ContactOutcome.REVIEW || status==ContactOutcome.FAILED) {
        var failed by remember {mutableStateOf(false)}
        OutlinedButton(onClick={
            failed=runCatching {context.startActivity(Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,Intent.CATEGORY_APP_CONTACTS))}.isFailure
        }){Text(tr(R.string.tw_google_open))}
        if(failed)Text(tr(R.string.tw_native_contacts_error))
    }
}

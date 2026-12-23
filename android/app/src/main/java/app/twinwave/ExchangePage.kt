package app.twinwave

import android.content.Context
import androidx.core.content.edit
import app.twinwave.core.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Called on Dispatchers.IO. In-app and background exchanges share a single
// generic site, never a session, secret or contact. Refresh before host expiry.
object ExchangePage {
    private val guard = Mutex()
    data class Verified(val url: String, val refreshAt: Long, val template:String)
    suspend fun prepare(app: Context, host: PageHost, custom: String?): Verified = guard.withLock {
        val sites = app.getSharedPreferences("exchange-page-v12",Context.MODE_PRIVATE)
        val asset = app.assets.open("exchange.html").use { it.readBytes() }
        val now = System.currentTimeMillis()
        var until = sites.getLong("until",0)
        val site = if (custom != null) {
            until = now+23L*3600*1000
            requireNotNull(Exchange.pageUrl(custom))
        } else {
            sites.getString("url",null)?.takeIf {
                TapLinks.isRoot(it) && until-now in 300_000L..83_000_000L
            } ?: host.publish(asset).also {
                until = now+23L*3600*1000
                sites.edit { putString("url",it); putLong("until",until) }
            }
        }
        val route=try {
            if(custom==null)host.verifiedRoute(site,asset)
            else site.also { host.verify(it,asset) }
        }
        catch (e: Exception) {
            if (e is IllegalArgumentException && custom == null) sites.edit { clear() }
            throw e
        }
        Verified(route,until,"exchange.html")
    }
}

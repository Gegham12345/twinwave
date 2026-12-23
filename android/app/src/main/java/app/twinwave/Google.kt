package app.twinwave

import app.twinwave.core.*
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

enum class GoogleAction { PROFILE, CREATE }
object Google {
    fun scopes(action: GoogleAction) =
        (if (action == GoogleAction.CREATE) listOf("contacts","userinfo.email")
        else listOf("userinfo.profile","userinfo.email","user.phonenumbers.read"))
            .map { Scope("https://www.googleapis.com/auth/" + it) }

    private fun call(token: String, endpoint: String, body: JSONObject? = null): JSONObject {
        val conn = URL("https://people.googleapis.com/v1/" + endpoint).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 12_000
            conn.readTimeout = 25_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Authorization","Bearer " + token)
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type","application/json; charset=UTF-8")
                val bytes = body.toString().toByteArray()
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            check(conn.responseCode in 200..299) {
                "People API returned " + conn.responseCode + ". Check OAuth, granted scopes and API setup."
            }
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally { conn.disconnect() }
    }
    fun me(token: String) = People.read(call(token,"people/me?personFields=names,emailAddresses,phoneNumbers"))
    fun account(token: String) = call(token,"people/me?personFields=emailAddresses")
        .getJSONArray("emailAddresses").getJSONObject(0).getString("value")
    fun save(token: String, card: Card) {
        call(token,"people:createContact?personFields=names",People.create(card))
    }
}

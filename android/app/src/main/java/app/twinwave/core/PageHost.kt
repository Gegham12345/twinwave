package app.twinwave.core

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Accepts the bundled static template only. Never pass a contact or a session URL
 * into the publisher. API responses, signed upload addresses and claim links are private.
 */
class PageHost(transport: OkHttpClient = shared) : Closeable {
    companion object {
        const val API = "https://here.now/api/v1/publish"
        private val shared by lazy { OkHttpClient() }
        private const val TYPE = "text/html; charset=utf-8"
    }
    private val closed = AtomicBoolean()
    private val client = transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES).cache(null)
        .connectTimeout(16,TimeUnit.SECONDS).callTimeout(35,TimeUnit.SECONDS).build()
    @Volatile private var call: Call? = null
    private fun get(req: Request): ByteArray {
        val op = client.newCall(req)
        call = op
        if (closed.get()) throw IOException()
        op.execute().use { res ->
            val body = res.body ?: throw IOException()
            if (!res.isSuccessful || body.contentLength()>131072 || body.source().request(131073))
                throw IOException("Page unavailable")
            return body.source().readByteArray()
        }
    }
    private fun api(url:String, json:JSONObject):JSONObject {
        val req = Request.Builder().url(url).header("X-HereNow-Client","android/twinwave")
            .post(json.toString().toRequestBody("application/json".toMediaType())).build()
        return JSONObject(get(req).decodeToString())
    }
    fun publish(template: ByteArray): String {
        require(template.size in 2048..65536 && template.decodeToString().contains("name=\"twinwave\" content=\"exchange-1\""))
        val file = JSONObject().put("path","index.html").put("contentType",TYPE).put("size",template.size)
        // Serve the same blank template at the path registered with Android.
        val out = api(API,JSONObject().put("files",JSONArray().put(file)).put("spaMode",true)
            .put("displayName","Twinwave contact exchange"))
        val slug = out.getString("slug")
        require(slug.matches(Regex("[a-z0-9-]{1,63}")) && out.optBoolean("anonymous"))
        val site = "https://$slug.here.now/"
        require(Exchange.pageUrl(out.getString("siteUrl"))==site)
        val upload = out.getJSONObject("upload")
        val finish = "$API/$slug/finalize"
        require(upload.getString("finalizeUrl")==finish)
        val files = upload.getJSONArray("uploads")
        require(files.length()==1)
        val signed = files.getJSONObject(0)
        require(signed.getString("path")=="index.html" && signed.getString("method")=="PUT")
        val address = signed.getString("url").toHttpUrl()
        require(address.isHttps && address.host.endsWith(".r2.cloudflarestorage.com") &&
            address.username.isEmpty() && address.password.isEmpty() && address.port==443)
        val contentType = signed.getJSONObject("headers").getString("Content-Type")
        require(contentType.startsWith("text/html"))
        get(Request.Builder().url(address).put(template.toRequestBody(contentType.toMediaType())).build())
        val result = api(finish,JSONObject().put("versionId",upload.getString("versionId")))
        require(result.getBoolean("success") && Exchange.pageUrl(result.getString("siteUrl"))==site)
        return site
    }
    // If the host does not support path routing, keep browser sharing working
    // with the verified root. Never substitute an unverified web page.
    fun verifiedRoute(root:String,template:ByteArray):String {
        val route=TapLinks.endpoint(root)
        try {
            verify(route,template)
            return route
        } catch(e:Exception) {
            if(closed.get() || (e !is IllegalArgumentException && e !is IOException)) throw e
        }
        verify(root,template)
        return root
    }
    // Hosts may add social preview metadata before </head>. The template code must match.
    @JvmOverloads fun verify(site: String,template:ByteArray, tap:String?=null) {
        val base = requireNotNull(Exchange.pageUrl(site))
        val url = if (tap==null) base else {
            require(tap.matches(Regex("[a-zA-Z0-9_-]{8}")))
            base+"?tap="+tap
        }
        val actual = get(Request.Builder().url(url).header("Accept","text/html").build()).decodeToString()
        val expected = template.decodeToString()
        val prefix = expected.substringBefore("</head>")
        val suffix = expected.substringAfter("</head>")
        require(actual.startsWith(prefix) && actual.endsWith("</head>"+suffix))
        val added = actual.removePrefix(prefix).removeSuffix("</head>"+suffix)
        require(added.replace(Regex("<meta [^<>]*>"),"").isBlank())
    }
    override fun close() {
        closed.set(true)
        call?.cancel()
    }
}

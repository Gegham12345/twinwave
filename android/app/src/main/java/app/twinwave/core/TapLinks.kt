package app.twinwave.core

/** The Android filters are restricted to this exact path. Only a link matching
 * the default publisher can start a cold receiver. Never fetch an input URL. */
object TapLinks {
    const val DOMAIN="*.here.now"
    const val PATH="/twinwave/tap"
    private val site=Regex("https://[a-z0-9-]{1,63}[.]here[.]now/")

    fun isRoot(url:String)=site.matches(url)

    fun endpoint(root:String):String {
        require(isRoot(root))
        return root.dropLast(1)+PATH
    }

    fun packet(url:String):String {
        require(url.length<=260)
        val root=url.substringBefore(PATH+"?tap=","")+"/"
        require(url.startsWith(endpoint(root)+"?tap="))
        return NativeInvite.packet(url)
    }
}

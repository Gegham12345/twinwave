package app.twinwave.core

/** Decide only after a reply is validated and written. The delivery popup can
 * already have closed. Browser and QR exchanges retain the inbox-only route. */
object ReplyPolicy {
    fun shouldOpen(native:Boolean,nfc:Boolean,unlocked:Boolean,foreground:Boolean,
                   optedIn:Boolean,canStart:Boolean,busy:Boolean):Boolean =
        native && nfc && unlocked && !busy && (foreground || (optedIn && canStart))
}

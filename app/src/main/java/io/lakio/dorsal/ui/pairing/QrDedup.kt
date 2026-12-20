package io.lakio.dorsal.ui.pairing

/** The scan's dedup: a distinct text fires once, and a text whose pair failed fires again — the
 * retry the sheet offers (re-present the same QR after an error) is not dead (R-1.6 review). The
 * analyzer thread asks [accepted]; the main thread, once [onCode] answered, calls [settle]. */
internal class QrDedup {
    private var lastText: String? = null

    @Synchronized
    fun accepted(text: String): Boolean = text != lastText

    @Synchronized
    fun settle(text: String, paired: Boolean) {
        lastText = if (paired) text else null
    }
}

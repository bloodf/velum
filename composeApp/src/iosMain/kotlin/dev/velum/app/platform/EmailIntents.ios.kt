package dev.velum.app.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

actual fun openEmailCompose(
    to: String,
    subject: String,
    body: String,
): EmailIntentResult {
    val encTo = percentEncode(to.trim())
    val encSubject = percentEncode(subject)
    val encBody = percentEncode(body.take(4000))
    val url = NSURL.URLWithString("mailto:$encTo?subject=$encSubject&body=$encBody")
        ?: return EmailIntentResult.Blocked("Invalid mailto URL")
    val app = UIApplication.sharedApplication
    return if (app.canOpenURL(url)) {
        app.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
        EmailIntentResult.Launched
    } else {
        EmailIntentResult.Blocked("No mail app available")
    }
}

/** RFC 3986 percent-encoding on raw UTF-8 bytes; only ASCII unreserved bytes pass unencoded. */
private fun percentEncode(value: String): String = buildString(value.length) {
    for (b in value.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        val isAsciiUnreserved =
            c in 0x30..0x39 || // 0-9
                c in 0x41..0x5A || // A-Z
                c in 0x61..0x7A || // a-z
                c == 0x2D || c == 0x5F || c == 0x2E || c == 0x7E // - _ . ~
        if (isAsciiUnreserved) {
            append(c.toChar())
        } else {
            append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }
}

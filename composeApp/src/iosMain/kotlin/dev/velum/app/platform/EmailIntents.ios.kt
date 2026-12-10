package dev.velum.app.platform

import platform.Foundation.NSURL
import platform.UIKit.UIApplication

actual fun openEmailCompose(
    to: String,
    subject: String,
    body: String,
): EmailIntentResult {
    val encSubject = percentEncode(subject)
    val encBody = percentEncode(body.take(4000))
    val url = NSURL.URLWithString("mailto:${to.trim()}?subject=$encSubject&body=$encBody")
        ?: return EmailIntentResult.Blocked("Invalid mailto URL")
    val app = UIApplication.sharedApplication
    return if (app.canOpenURL(url)) {
        app.openURL(url)
        EmailIntentResult.Launched
    } else {
        EmailIntentResult.Blocked("No mail app available")
    }
}

private fun percentEncode(value: String): String = buildString(value.length) {
    for (b in value.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        val ch = c.toChar()
        if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '~') append(ch)
        else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
    }
}

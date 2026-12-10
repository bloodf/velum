package dev.velum.app.platform

import java.awt.Desktop
import java.net.URI
import java.net.URLEncoder

actual fun openEmailCompose(
    to: String,
    subject: String,
    body: String,
): EmailIntentResult = runCatching {
    if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.MAIL)) {
        return EmailIntentResult.Blocked("System mail app unavailable")
    }
    val encSubject = URLEncoder.encode(subject, "UTF-8").replace("+", "%20")
    val encBody = URLEncoder.encode(body.take(4000), "UTF-8").replace("+", "%20")
    val recipient = to.trim()
    Desktop.getDesktop().mail(URI("mailto:$recipient?subject=$encSubject&body=$encBody"))
    EmailIntentResult.Launched
}.getOrElse { err ->
    EmailIntentResult.Blocked(err.message ?: "Could not open email app")
}

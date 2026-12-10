package dev.velum.app.platform

import android.content.Intent
import android.net.Uri

actual fun openEmailCompose(
    to: String,
    subject: String,
    body: String,
): EmailIntentResult {
    val ctx = ShareTextHolder.context
        ?: return EmailIntentResult.Blocked("Android context unavailable")
    return runCatching {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        EmailIntentResult.Launched
    }.getOrElse { err ->
        EmailIntentResult.Blocked(err.message ?: "No email app available")
    }
}

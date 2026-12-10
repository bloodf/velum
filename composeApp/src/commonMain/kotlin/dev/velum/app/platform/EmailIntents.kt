package dev.velum.app.platform

/** Opens the device's default email app (Gmail, Apple Mail, etc.) with a pre-filled draft. */
expect fun openEmailCompose(
    to: String = "",
    subject: String,
    body: String,
): EmailIntentResult

sealed class EmailIntentResult {
    data object Launched : EmailIntentResult()
    data class Blocked(val message: String) : EmailIntentResult()
}

package dev.velum.app.platform

/** True when Compose `Modifier.blur()` renders native hardware backdrop blur (Android 12+, Desktop, iOS). */
expect fun supportsBackdropBlur(): Boolean

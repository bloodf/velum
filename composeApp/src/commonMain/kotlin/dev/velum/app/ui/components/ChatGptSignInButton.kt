package dev.velum.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import dev.velum.app.ui.theme.VelumBlack
import dev.velum.app.ui.theme.VelumDivider
import dev.velum.app.ui.theme.VelumOnBlack

/**
 * Monochrome pill Sign in with ChatGPT button (modeled on Vezuna's ChatGptSignInButton).
 * R8-safe: single clickable semantics node, no trailing graphicsLayer after clickable.
 */
@Composable
fun ChatGptSignInButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
    label: String = "Continue with ChatGPT",
) {
    val haptics = LocalHaptics.current
    val pill = RoundedCornerShape(999.dp)
    val effectiveEnabled = enabled && !loading
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(pill)
            .background(if (effectiveEnabled) VelumBlack else VelumBlack.copy(alpha = 0.55f))
            .border(1.dp, VelumDivider.copy(alpha = 0.35f), pill)
            .clickable(
                enabled = effectiveEnabled,
                role = Role.Button,
                onClick = {
                    haptics.perform(HapticKind.Light)
                    onClick()
                },
            )
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                if (effectiveEnabled) {
                    onClick {
                        onClick()
                        true
                    }
                }
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = VelumOnBlack,
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = VelumOnBlack,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (loading) "Signing in…" else label,
            color = VelumOnBlack,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

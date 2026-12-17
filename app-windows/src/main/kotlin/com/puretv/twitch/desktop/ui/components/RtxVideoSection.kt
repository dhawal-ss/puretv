package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.player.RtxHdrState
import com.puretv.twitch.desktop.player.RtxVideoStatus
import com.puretv.twitch.desktop.player.SuperResolutionState
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType

/**
 * What the player's NVIDIA RTX Video status means, in words, for the in-player menu
 * and Settings. Pure, so the wording is tested. Every line says what the viewer can
 * do about it when there is something to do.
 */
object RtxVideoText {
    // The Windows Settings paths (System > Display, ... > Graphics) live inside the
    // translated sentences: Windows names them in the same language as the viewer's UI.

    /**
     * The driver decides how much Super Resolution does: its RTX Video Enhancement switch
     * and quality level (1 to 4) live in the NVIDIA app, and with it off or at a low level
     * PureTV asking for Super Resolution changes little. Shown wherever the switch is.
     */
    val DRIVER_HINT: String get() = tr(Str.RtxDriverHint)

    fun superResolution(s: RtxVideoStatus): String = when (s.superResolution) {
        SuperResolutionState.OFF -> tr(Str.RtxStateOff)
        SuperResolutionState.WAITING -> tr(Str.RtxStateWaiting)
        SuperResolutionState.ACTIVE -> {
            val from = s.sourceHeight?.let { "${it}p" }
            val to = s.outputHeight?.let { "${it}p" }
            if (from != null && to != null) tr(Str.RtxSrWorkingFromTo, "from" to from, "to" to to) else tr(Str.RtxStateWorking)
        }
        SuperResolutionState.STANDBY ->
            s.sourceHeight?.let { tr(Str.RtxSrStandbyFrom, "from" to "${it}p") } ?: tr(Str.RtxSrStandby)
        SuperResolutionState.UNSUPPORTED -> wrongGpu(s) ?: tr(Str.RtxSrUnsupported)
    }

    fun hdr(s: RtxVideoStatus): String = when (s.hdr) {
        RtxHdrState.OFF -> tr(Str.RtxStateOff)
        RtxHdrState.WAITING -> tr(Str.RtxStateWaiting)
        RtxHdrState.ACTIVE -> tr(Str.RtxHdrWorking)
        RtxHdrState.DISPLAY_SDR -> tr(Str.RtxHdrDisplaySdr)
        RtxHdrState.UNSUPPORTED -> wrongGpu(s) ?: tr(Str.RtxHdrUnsupported)
    }

    /** When Windows runs PureTV on another graphics chip, nothing RTX can work: say how to fix it. */
    private fun wrongGpu(s: RtxVideoStatus): String? =
        if (s.adapterIsNvidia == false) {
            tr(Str.RtxWrongGpu, "adapter" to (s.adapter ?: tr(Str.RtxAnotherChip)))
        } else null
}

/**
 * The "RTX Video" section of the in-player menu: one switch each for Super Resolution
 * and HDR (when the player offers it, see [hdr]), with what each is doing right now
 * under it. Stateless.
 */
@Composable
fun RtxVideoMenuSection(
    status: RtxVideoStatus,
    superResolution: Boolean,
    onSuperResolutionChange: (Boolean) -> Unit,
    hdr: Boolean?,
    onHdrChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RtxSwitchRow("Super Resolution", superResolution, onSuperResolutionChange, RtxVideoText.superResolution(status))
        if (hdr != null) RtxSwitchRow("HDR", hdr, onHdrChange, RtxVideoText.hdr(status))
        if (superResolution) {
            Text(
                RtxVideoText.DRIVER_HINT,
                style = MaterialTheme.typography.bodySmall,
                color = PureTvTheme.colors.outline,
                modifier = Modifier.widthIn(max = 640.dp),
            )
        }
    }
}

@Composable
private fun RtxSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String) {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = c.onSurface)
            // Tabular figures keep "upscaling 1080p to 1440p" steady while the window resizes.
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = PureTvType.tabular),
                color = c.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 640.dp),
            )
        }
        ExpressiveSwitch(checked = checked, onCheckedChange = onChange)
    }
}

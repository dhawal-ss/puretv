package com.puretv.twitch.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretv.twitch.android.ui.LoginViewModel
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.ShieldPill
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.pureTvMark
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.api.signInDetails
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

/**
 * SECTION 03.2: Twitch login via the Device Code Grant flow (the same flow the
 * desktop app uses). The user opens twitch.tv/activate, enters the shown code,
 * and [LoginViewModel] polls until Twitch authorizes it. No browser redirect is
 * involved (Twitch does not accept custom-scheme redirect URIs), so this works
 * on phone, tablet, and the TV app alike.
 */
@Composable
fun LoginScreen(onLoggedIn: () -> Unit, onBack: () -> Unit) {
    val viewModel: LoginViewModel = koinViewModel()
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val c = PureTvTheme.colors

    LaunchedEffect(state.isLoggedIn) {
        if (state.isLoggedIn) onLoggedIn()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(Str.LogInToTwitch), color = c.onSurface) },
                navigationIcon = {
                    ExpressiveIconButton(icon = ExpressiveIcons.Back, contentDescription = tr(Str.Back), onClick = onBack)
                },
            )
        },
        containerColor = c.surfaceLowest,
    ) { padding ->
        // Scrollable, because this card is taller than a landscape phone and taller
        // again than a split-screen window, and once Twitch answers it grows by the
        // activation code and its buttons. Without this the code is the part that
        // falls off the bottom, which is the one thing on the screen the viewer
        // has to be able to read (issue #20 was the television version of this).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(c.surfaceContainer)
                    .padding(28.dp),
            ) {
                AppMark()

                Spacer(Modifier.height(20.dp))
                Text(
                    tr(Str.LoginHeadline),
                    style = MaterialTheme.typography.displaySmall,
                    color = c.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    tr(Str.LoginBodyPhone),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(24.dp))

                val code = state.userCode
                if (code == null) {
                    ExpressiveButton(
                        text = tr(if (state.isAuthenticating) Str.StartingShort else Str.SignInWithTwitch),
                        onClick = viewModel::beginLogin,
                        style = ExpressiveButtonStyle.Filled,
                        size = ExpressiveButtonSize.XLarge,
                        icon = ExpressiveIcons.SignIn,
                        enabled = !state.isAuthenticating,
                    )
                } else {
                    AuthenticatingArea(
                        userCode = code,
                        isAuthenticating = state.isAuthenticating,
                        onCopyCode = { clipboard.setText(AnnotatedString(code)) },
                        onOpenTwitch = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TwitchConfig.ACTIVATE_URL)))
                        },
                    )
                }

                state.error?.let { error ->
                    Spacer(Modifier.height(20.dp))
                    Box(
                        modifier = Modifier
                            .clip(PureTvTheme.shapes.smShape)
                            .background(c.errorContainer)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(error, style = MaterialTheme.typography.bodyMedium, color = c.onErrorContainer, textAlign = TextAlign.Center)
                    }
                    state.failure?.let { failure ->
                        var copied by remember { mutableStateOf(false) }
                        Spacer(Modifier.height(8.dp))
                        ExpressiveButton(
                            text = tr(if (copied) Str.SignInDetailsCopied else Str.SignInCopyDetails),
                            onClick = {
                                val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
                                clipboard.setText(AnnotatedString(signInDetails(failure, "PureTV $version", "Android ${android.os.Build.VERSION.RELEASE}")))
                                copied = true
                            },
                            style = ExpressiveButtonStyle.Text,
                            size = ExpressiveButtonSize.Small,
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
                ShieldPill(text = tr(Str.LoginAdBlockPill))
            }
        }
    }
}

/**
 * The primary action while a code is on screen. Copying is silent on Android, so
 * without an acknowledgement the button reads as dead and viewers tap it twice.
 * The label flips to "Copied" for a couple of seconds and back. Shared with the
 * welcome sheet, which shows the same code.
 */
@Composable
internal fun CopyCodeButton(onCopyCode: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    // Keyed on `copied` so a second tap restarts the countdown rather than
    // letting the first one clear the label early.
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    ExpressiveButton(
        text = tr(if (copied) Str.Copied else Str.CopyCode),
        onClick = { onCopyCode(); copied = true },
        style = ExpressiveButtonStyle.Filled,
        size = ExpressiveButtonSize.Small,
        icon = if (copied) ExpressiveIcons.Check else ExpressiveIcons.Copy,
    )
}

/** The 80dp app mark: a rounded square at rest that rounds all the way into a
 *  circle under the finger. Purely decorative (no destination), so the click is
 *  a no-op and only the interaction source's press state drives the morph. */
@Composable
private fun AppMark() {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(80.dp)
            .height(80.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = {},
                restRadius = 28.dp,
                pressRadius = 40.dp,
                color = c.primary,
            ),
    ) {
        Icon(pureTvMark(), contentDescription = null, tint = c.onPrimary, modifier = Modifier.fillMaxSize(0.58f))
    }
}

/** Waiting on the device-code grant: the user code to enter, then the poll status. */
@Composable
private fun AuthenticatingArea(
    userCode: String,
    isAuthenticating: Boolean,
    onCopyCode: () -> Unit,
    onOpenTwitch: () -> Unit,
) {
    val c = PureTvTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(PureTvTheme.shapes.mdShape)
                .background(c.surfaceHigh)
                .padding(horizontal = 24.dp, vertical = 18.dp),
        ) {
            Text(tr(Str.LoginEnterCode).uppercase(), style = PureTvType.kicker, color = c.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Text(
                userCode,
                style = MaterialTheme.typography.displaySmall.copy(fontFamily = PureTvType.mono, letterSpacing = 6.sp),
                color = c.onSurface,
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CopyCodeButton(onCopyCode = onCopyCode)
            ExpressiveButton(text = tr(Str.OpenTwitch), onClick = onOpenTwitch, style = ExpressiveButtonStyle.Outlined, size = ExpressiveButtonSize.Small)
        }

        if (isAuthenticating) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(color = c.primary, strokeWidth = 2.dp, modifier = Modifier.width(16.dp).height(16.dp))
                Text(tr(Str.WaitingToAuthorize), style = PureTvType.dataSmall, color = c.onSurfaceVariant)
            }
        }
    }
}

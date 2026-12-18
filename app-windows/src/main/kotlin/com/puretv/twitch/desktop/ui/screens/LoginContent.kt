package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.api.signInDetails
import com.puretv.twitch.desktop.AppBuildConfig
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.platform.openInBrowser
import com.puretv.twitch.desktop.ui.LoginViewModel
import com.puretv.twitch.desktop.ui.SettingsViewModel
import com.puretv.twitch.desktop.ui.components.AnimatedReveal
import com.puretv.twitch.desktop.ui.components.DuotoneFill
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ShieldPill
import com.puretv.twitch.desktop.ui.components.expressiveSurface
import com.puretv.twitch.desktop.ui.components.pureTvMark
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import org.koin.core.Koin

/**
 * The Account tab: PureTV's whole pitch (local-only, ad-free, private) plus
 * whichever step of the device-code sign-in the user is currently on. One card,
 * one narrative: the mark, the promise, then a single action area that swaps
 * between "sign in", "waiting on the browser" and "signed in" without moving
 * anything else on the screen.
 *
 * [SettingsViewModel] is pulled in only for [SettingsViewModel.state]'s
 * `loginUsername` and its already-real `logOut()`. The sign-in flow itself
 * still runs entirely through [LoginViewModel], unchanged.
 */
@Composable
fun LoginContent(koin: Koin) {
    val viewModel = rememberDesktopViewModel { koin.get<LoginViewModel>() }
    val state by viewModel.state.collectAsState()
    val settingsViewModel = rememberDesktopViewModel { koin.get<SettingsViewModel>() }
    val settingsState by settingsViewModel.state.collectAsState()
    val c = PureTvTheme.colors

    Box(Modifier.fillMaxSize()) {
        // Full-bleed art behind the card: a deterministic wash (same fallback
        // every missing-thumbnail surface uses) veiled toward `surface` so the
        // card sitting on top of it always reads clearly regardless of hue.
        DuotoneFill(seed = "puretv-account", modifier = Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to c.surface.copy(alpha = 0.90f),
                    0.4f to c.surface.copy(alpha = 0.55f),
                    1f to c.surface.copy(alpha = 0.95f),
                ),
            ),
        )

        // Scrolls, and tightens up, when the window is shorter than the card. At a
        // non-maximised size the card used to run off the bottom with no way to
        // reach the code or its Copy button (issue #25).
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < COMPACT_HEIGHT
            val scroll = rememberScrollState()
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .heightIn(min = maxHeight)
                    .padding(if (compact) 20.dp else 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        // A one-off radius, not one of the shape-intensity steps: the
                        // single largest, calmest surface on the app deliberately
                        // doesn't flex with the user's shape-intensity dial.
                        .clip(RoundedCornerShape(48.dp))
                        .background(c.surfaceContainer)
                        .padding(if (compact) 32.dp else 48.dp),
                ) {
                    // While a code is on screen it is the only thing that matters, so
                    // a short window drops the mark to keep the code in view. It folds
                    // away (and back) rather than vanishing in one frame.
                    AnimatedReveal(Unit.takeIf { !(compact && state.isAuthenticating) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AppMark()
                            Spacer(Modifier.height(sectionGap(compact, 28.dp)))
                        }
                    }
                    Text(
                        tr(Str.LoginHeadline),
                        style = MaterialTheme.typography.displayMedium,
                        color = c.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        tr(Str.LoginBody),
                        style = MaterialTheme.typography.bodyLarge,
                        color = c.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(sectionGap(compact, 32.dp)))

                    // Sign in → waiting on the browser → signed in: the action area
                    // cross-fades while the card eases to its new height, so the step
                    // change reads as one surface changing, not a page reload.
                    val step = when {
                        state.isLoggedIn -> LoginStep.SignedIn
                        state.isAuthenticating -> LoginStep.Authenticating
                        else -> LoginStep.SignedOut
                    }
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = { PureTvMotion.contentSwap() },
                        contentAlignment = Alignment.TopCenter,
                        label = "loginStep",
                    ) { shown ->
                        when (shown) {
                            LoginStep.SignedIn -> SignedInArea(
                                username = settingsState.loginUsername,
                                onSignOut = settingsViewModel::logOut,
                            )
                            LoginStep.Authenticating -> AuthenticatingArea(
                                userCode = state.userCode,
                                browserOpened = state.browserOpened,
                                onCopyCode = ::copyToClipboard,
                                onOpenActivatePage = { openInBrowser(TwitchConfig.ACTIVATE_URL) },
                            )
                            LoginStep.SignedOut -> SignedOutArea(onSignIn = viewModel::beginLogin)
                        }
                    }

                    AnimatedReveal(state.error) { error ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(Modifier.height(24.dp))
                            Box(
                                modifier = Modifier
                                    .clip(PureTvTheme.shapes.smShape)
                                    .background(c.errorContainer)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    error,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.onErrorContainer,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            state.failure?.let { failure ->
                                Spacer(Modifier.height(8.dp))
                                ExpressiveButton(
                                    text = tr(Str.SignInCopyDetails),
                                    onClick = {
                                        val version = AppBuildConfig.VERSION
                                        copyToClipboard(signInDetails(failure, "PureTV $version", System.getProperty("os.name").orEmpty()))
                                    },
                                    style = ExpressiveButtonStyle.Text,
                                    size = ExpressiveButtonSize.Small,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(sectionGap(compact, 32.dp)))
                    ShieldPill(text = tr(Str.LoginAdBlockPill))
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scroll),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp, horizontal = 4.dp),
            )
        }
    }
}

/** Which step of sign-in the action area shows. */
private enum class LoginStep { SignedOut, Authenticating, SignedIn }

/** Below this window height the account card scrolls and its spacing tightens. */
private val COMPACT_HEIGHT = 820.dp

private fun sectionGap(compact: Boolean, full: Dp): Dp = if (compact) full / 2 else full

private fun copyToClipboard(text: String) {
    runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard
            .setContents(java.awt.datatransfer.StringSelection(text), null)
    }
}

/** The 88dp app mark: a soft square at rest that rounds all the way into a circle on hover. */
@Composable
private fun AppMark() {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(88.dp)
            .hoverable(interaction)
            .expressiveSurface(
                interaction = interaction,
                restRadius = 32.dp,
                hoverRadius = 44.dp,
                color = c.primary,
            ),
    ) {
        Icon(pureTvMark(), contentDescription = null, tint = c.onPrimary, modifier = Modifier.fillMaxSize(0.58f))
    }
}

/** Logged-out: the one action this whole card is building up to. */
@Composable
private fun SignedOutArea(onSignIn: () -> Unit) {
    val c = PureTvTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ExpressiveButton(
            text = tr(Str.SignInWithTwitch),
            onClick = onSignIn,
            style = ExpressiveButtonStyle.Filled,
            size = ExpressiveButtonSize.XLarge,
            icon = ExpressiveIcons.SignIn,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            tr(Str.LoginOpensBrowser),
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Waiting on the device-code grant: the user code to enter, then the poll status.
 * The code goes on the clipboard the moment it arrives, so the usual path is just
 * paste and Authorize; the button copies it again and the text itself is selectable.
 */
@Composable
private fun AuthenticatingArea(
    userCode: String?,
    browserOpened: Boolean,
    onCopyCode: (String) -> Unit,
    onOpenActivatePage: () -> Unit,
) {
    val c = PureTvTheme.colors
    var copied by remember(userCode) { mutableStateOf(false) }
    LaunchedEffect(userCode) {
        userCode?.let { onCopyCode(it); copied = true }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        // The code arrives a beat after the step starts: it eases in above the status line.
        AnimatedReveal(userCode) { code ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(PureTvTheme.shapes.mdShape)
                    .background(c.surfaceHigh)
                    .padding(horizontal = 28.dp, vertical = 22.dp),
            ) {
                Text(
                    tr(Str.LoginEnterCode).uppercase(),
                    style = PureTvType.kicker,
                    color = c.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                SelectionContainer {
                    Text(
                        code,
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontFamily = PureTvType.mono,
                            fontFeatureSettings = PureTvType.tabular,
                            letterSpacing = 8.sp,
                        ),
                        color = c.onSurface,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpressiveButton(
                    text = tr(if (copied) Str.Copied else Str.CopyCode),
                    onClick = { onCopyCode(code); copied = true },
                    style = ExpressiveButtonStyle.Outlined,
                    size = ExpressiveButtonSize.Small,
                    icon = Icons.Filled.ContentCopy,
                )
                ExpressiveButton(
                    text = tr(Str.OpenActivate),
                    onClick = onOpenActivatePage,
                    style = ExpressiveButtonStyle.Outlined,
                    size = ExpressiveButtonSize.Small,
                    icon = ExpressiveIcons.SignIn,
                )
            }

            Spacer(Modifier.height(18.dp))
        }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                color = c.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.width(16.dp),
            )
            Text(
                if (browserOpened) {
                    tr(Str.LoginBrowserOpened)
                } else {
                    tr(Str.LoginWaiting)
                },
                style = PureTvType.dataSmall,
                color = c.onSurfaceVariant,
            )
        }

        AnimatedReveal(userCode) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(8.dp))
                Text(
                    if (browserOpened) {
                        tr(Str.LoginDidntOpen)
                    } else {
                        tr(Str.LoginNoBrowser)
                    },
                    style = PureTvType.dataSmall,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Signed in: who, plus the real sign-out control ([SettingsViewModel.logOut]). */
@Composable
private fun SignedInArea(username: String?, onSignOut: () -> Unit) {
    val c = PureTvTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                ExpressiveIcons.CheckCircle,
                contentDescription = null,
                tint = c.tertiary,
                modifier = Modifier.width(22.dp),
            )
            Text(
                tr(Str.SignedInAs, "name" to (username ?: tr(Str.YourTwitchAccount))),
                style = MaterialTheme.typography.titleLarge,
                color = c.onSurface,
            )
        }
        Spacer(Modifier.height(20.dp))
        ExpressiveButton(
            text = tr(Str.SignOut),
            onClick = onSignOut,
            style = ExpressiveButtonStyle.Outlined,
            size = ExpressiveButtonSize.Medium,
            icon = ExpressiveIcons.SignOut,
        )
    }
}

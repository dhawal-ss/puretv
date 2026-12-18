package com.puretv.twitch.android.ui.components

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.Intent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import com.puretv.twitch.android.LocalSkipPipForNextLeave
import com.puretv.twitch.android.data.ImageUploader
import com.puretv.twitch.android.ui.ImageUploadResult
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.chat.BadgeIndex
import com.puretv.twitch.core.chat.ChatRoomModes
import com.puretv.twitch.core.chat.ChatUserCard
import com.puretv.twitch.core.chat.ComposerSuggestion
import com.puretv.twitch.core.chat.RankChip
import com.puretv.twitch.core.chat.canReplyTo
import com.puretv.twitch.core.chat.completeWord
import com.puretv.twitch.core.chat.composerSuggestions
import com.puretv.twitch.core.chat.insertAtCursor
import com.puretv.twitch.core.chat.labels
import com.puretv.twitch.core.chat.mentionNameFor
import com.puretv.twitch.core.chat.missingRankChips
import com.puretv.twitch.core.chat.recentChatters
import com.puretv.twitch.core.chat.replyChain
import com.puretv.twitch.core.chat.suggestionsUseChatters
import com.puretv.twitch.core.chat.wordAtCursor
import com.puretv.twitch.core.emotes.EmotePreview
import com.puretv.twitch.core.emotes.EmoteSource
import com.puretv.twitch.core.emotes.PickableEmote
import com.puretv.twitch.core.emotes.emoteHealthNotice
import com.puretv.twitch.core.emotes.emotePreview
import com.puretv.twitch.core.emotes.twitchEmotePreview
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.i18n.L10n
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/**
 * SECTION 06.4 / 05: live chat list + composer, Material 3 Expressive. Each row
 * is its own rounded container (mirrors the desktop `ChatMessageRow`): sender in
 * their IRC colour, a mono clock, then the body with emotes drawn inline as
 * images. Third-party (7TV/BTTV/FFZ) emotes are matched by word against
 * [emotes] since the live IRC parser only tags first-party emotes in
 * [ChatMessage.parsedParts]; Twitch emotes come from those parsed parts
 * directly. This duplicates the small inline-content builder in [EmoteText]
 * rather than reusing it, because that composable welds the sender name into
 * the same run as the body, and the mock calls for the name and body to carry
 * two different type styles.
 *
 * The composer mirrors desktop's: a suggestion strip above it completes the
 * word being typed (emotes, and recent chatters for "@"), and the emote button
 * opens a searchable grid picker built from [pickableEmotes]. Both share core's
 * `com.puretv.twitch.core.chat` composer helpers with the desktop app.
 */
@Composable
fun ChatPanel(
    messages: List<ChatMessage>,
    onSend: (String) -> Unit,
    emotes: Map<String, String> = emptyMap(),
    pickableEmotes: List<PickableEmote> = emptyList(),
    /** Emote providers that are not loading, named in the picker. */
    emoteProvidersDown: Set<EmoteProvider> = emptySet(),
    /** The picker's refresh button; none when null. */
    onRefreshEmotes: (() -> Unit)? = null,
    selfLogin: String? = null,
    /** The viewer's name colour as chat last reported it (hex), for the appearance sheet. */
    selfColor: String? = null,
    /** Sends a `/color` pick to the command layer. */
    onPickColor: (String) -> Unit = {},
    canSend: Boolean = true,
    /** Settings > Chat > Text size. Scales the whole message list, emotes included. */
    textScale: Float = 1f,
    /** The room's chat modes, shown as a chip row above the composer while any is on. */
    roomModes: ChatRoomModes = ChatRoomModes(),
    /** Chat badge art; until it loads (or for an unknown badge) rows show text chips. */
    badges: BadgeIndex = BadgeIndex.EMPTY,
    /** Settings > Chat > badges. Off shows name and message only. */
    showBadges: Boolean = true,
    /** Shown in place of the composer when [canSend] is false. */
    noComposerText: String = tr(Str.LogInToChat),
    /** The message the composer is replying to, shown as a bar above it. */
    replyingTo: ChatMessage? = null,
    /** Starts a reply (double-tap a message, or Reply on the user card). */
    onReply: (ChatMessage) -> Unit = {},
    onCancelReply: () -> Unit = {},
    /** The chatter whose card is open (a tap on their name), if any. */
    userCard: ChatUserCard? = null,
    onOpenUserCard: (ChatMessage) -> Unit = {},
    onDismissUserCard: () -> Unit = {},
    /** Uploads a picked image (see [ImageUploader]). Null hides the image button. */
    onUploadImage: ((Uri) -> Unit)? = null,
    /** 0..1 while an upload runs; null when idle. */
    imageUploadProgress: Float? = null,
    /** False until the viewer has accepted the "uploads are public" notice once. */
    imageUploadNoticeSeen: Boolean = true,
    onAcceptImageUploadNotice: () -> Unit = {},
    /** Upload outcomes, each handled once: the link goes into the composer and the clipboard. */
    imageUploads: Flow<ImageUploadResult> = emptyFlow(),
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val listState = rememberLazyListState()
    PrefetchChatEmotes(messages, emotes)
    // A TextFieldValue (not a bare String) so completion and picker inserts know
    // where the cursor is. The selection survives losing focus to the picker.
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var pickerOpen by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val composerFocus = remember { FocusRequester() }
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }

    // Key on the newest message id, not messages.size: the list is capped at 200
    // (takeLast(200) in the VM), so size saturates and a size-keyed effect would
    // stop firing, freezing auto-scroll in any busy channel.
    // A quiet chat glides to each new line. A busy one snaps: its batches land
    // about ten times a second, and a scroll animation restarted on every batch
    // never settles, so the list would never stop moving.
    //
    // Only while following the live feed, though: a viewer who drags up to read
    // older lines pauses it (it used to yank them back down ten times a second),
    // and scrolling back to the bottom, or tapping the pill, resumes it. Same rule
    // as desktop's ChatMessageList.
    val lastScrollAt = remember { longArrayOf(0L) }
    var following by remember { mutableStateOf(true) }
    // True while our own glide runs, so it isn't mistaken for the viewer scrolling.
    var autoScrolling by remember { mutableStateOf(false) }
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 1
        }
    }
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (messages.isEmpty() || !following) return@LaunchedEffect
        val now = SystemClock.uptimeMillis()
        val busy = now - lastScrollAt[0] < GLIDE_MIN_GAP_MS
        lastScrollAt[0] = now
        // A whole page of history landing at once snaps too, rather than gliding past it.
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val far = messages.lastIndex - lastVisible > FAR_JUMP_ROWS
        if (busy || far) {
            listState.scrollToItem(messages.lastIndex)
        } else {
            autoScrolling = true
            try {
                listState.animateScrollToItem(messages.lastIndex)
            } finally {
                autoScrolling = false
            }
        }
    }
    // Only a drag back toward older lines pauses it. While a finger is down,
    // isScrollInProgress is true even for a downward nudge at the bottom, and our
    // own snap can't run under it, so the rows arriving meanwhile would make it
    // look like the viewer had scrolled away.
    LaunchedEffect(listState) {
        snapshotFlow {
            val userScrollingBack = listState.isScrollInProgress && !autoScrolling && listState.lastScrolledBackward
            atBottom to userScrollingBack
        }.collect { (bottom, scrollingBack) ->
            following = when {
                scrollingBack && !bottom -> false
                bottom -> true
                else -> following
            }
        }
    }
    val scope = rememberCoroutineScope()

    // What the list draws. While the viewer reads older lines, the 200-row cap
    // would drop the very rows they are looking at, and the list jumped when it
    // did, so those rows stay until they follow the live feed again.
    val readingRows = remember { arrayOf<List<ChatMessage>>(emptyList()) }
    val shown = remember(messages, following) {
        if (following) messages else keepReadRows(readingRows[0], messages)
    }
    readingRows[0] = shown

    // Trimmed like desktop's submit(): a completion leaves a trailing space.
    val send: () -> Unit = {
        val trimmed = draft.text.trim()
        if (trimmed.isNotEmpty()) {
            onSend(trimmed)
            draft = TextFieldValue("")
        }
    }

    // Suggestions for the word the cursor sits in. Skipped for an empty word so a
    // busy chat doesn't rescan its 200 rows on every message while you're idle.
    val (word, _) = wordAtCursor(draft.text, draft.selection.start)
    // Only words that can match a chatter follow the message list (which changes
    // with every chat batch); a ":" emote search doesn't rerun as chat moves.
    val chatterSource = if (suggestionsUseChatters(word)) messages else null
    val suggestions = remember(word, pickableEmotes, chatterSource, selfLogin) {
        if (word.isEmpty()) {
            emptyList()
        } else {
            composerSuggestions(word, pickableEmotes.filter { !it.locked }, chatterSource?.let { recentChatters(it, selfLogin) }.orEmpty())
        }
    }

    // Where history ends and live chat starts. One pass over at most 200 rows,
    // and only when the rows change.
    val lastHistoryId = remember(shown) { shown.lastOrNull { it.isHistory }?.id }

    // ---- Message actions ----
    fun notify(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text, duration = SnackbarDuration.Short)
        }
    }
    // Tap the "replying to" line: scroll to the line it answers and flash it. The parent
    // can be gone (older than the 200 kept rows, or deleted), and then a note says so.
    var flashedId by remember { mutableStateOf<String?>(null) }
    var previewEmote by remember { mutableStateOf<EmotePreview?>(null) }
    var replyChainFor by remember { mutableStateOf<ChatMessage?>(null) }
    var appearanceOpen by remember { mutableStateOf(false) }
    val latestShown by rememberUpdatedState(shown)
    val jumpToReplyParent: (ChatMessage) -> Unit = { reply ->
        val parentId = reply.replyParentId
        val index = if (parentId == null) -1 else latestShown.indexOfFirst { it.id == parentId && !it.deleted }
        if (index < 0) {
            notify(tr(Str.ReplyOriginalGone))
        } else {
            scope.launch {
                // Reading older lines pauses the live feed, as a drag up does.
                following = false
                autoScrolling = true
                try {
                    listState.animateScrollToItem(index)
                } finally {
                    autoScrolling = false
                }
                flashedId = parentId
                delay(REPLY_FLASH_MS)
                if (flashedId == parentId) flashedId = null
            }
        }
    }
    val latestJump by rememberUpdatedState(jumpToReplyParent)
    // After a frame, so a closing sheet has handed focus back first.
    fun focusComposer() {
        if (!canSend) return
        pickerOpen = false
        scope.launch {
            withFrameNanos { }
            runCatching { composerFocus.requestFocus() }
            keyboard?.show()
        }
    }
    fun mention(login: String, displayName: String) {
        if (!canSend) return
        // Same name rule as @-completion: a re-cased login keeps its styling, anything else is the login.
        val (text, cursor) = insertAtCursor(draft.text, draft.selection.end, "@" + mentionNameFor(login, displayName))
        draft = TextFieldValue(text, TextRange(cursor))
        focusComposer()
    }
    // One instance for as long as canSend holds, so a chat batch recomposing the panel
    // does not hand every row new lambdas (and make every row recompose with it).
    val latestOnReply by rememberUpdatedState(onReply)
    val latestOnOpenUserCard by rememberUpdatedState(onOpenUserCard)
    val rowActions = remember(canSend) { ChatRowActions(
        onNameClick = { latestOnOpenUserCard(it) },
        onNameLongClick = if (canSend) {
            { m ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                mention(m.username, m.displayName)
            }
        } else {
            null
        },
        onDoubleTap = if (canSend) {
            { m ->
                if (m.canReplyTo()) {
                    latestOnReply(m)
                    focusComposer()
                }
            }
        } else {
            null
        },
        onReplyParentClick = { m -> latestJump(m) },
        onEmoteClick = { previewEmote = it },
        onLongPress = { m ->
            // A reply opens its conversation (with a copy button); anything else copies at once.
            if (!m.deleted) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                if (m.replyParentDisplayName != null) {
                    replyChainFor = m
                } else {
                    clipboard.setText(AnnotatedString(m.message))
                    notify(tr(Str.MessageCopied))
                }
            }
        },
    ) }

    // ---- Image sharing ----
    // The system photo picker: no storage permission, and only the picked image is shared with us.
    val latestOnUploadImage by rememberUpdatedState(onUploadImage)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) latestOnUploadImage?.invoke(uri)
    }
    var uploadNoticeOpen by remember { mutableStateOf(false) }
    val skipPipForNextLeave = LocalSkipPipForNextLeave.current
    fun pickImage() {
        skipPipForNextLeave()
        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    LaunchedEffect(imageUploads) {
        imageUploads.collect { result ->
            when (result) {
                is ImageUploadResult.Uploaded -> {
                    clipboard.setText(AnnotatedString(result.link))
                    val (text, cursor) = insertAtCursor(draft.text, draft.selection.end, result.link)
                    draft = TextFieldValue(text, TextRange(cursor))
                    notify(tr(Str.LinkCopiedReady))
                }
                is ImageUploadResult.Failed -> notify(result.message)
            }
        }
    }
    if (appearanceOpen) {
        ChatAppearanceSheet(
            currentHex = selfColor,
            onPick = { command ->
                appearanceOpen = false
                onPickColor(command)
            },
            onDismiss = { appearanceOpen = false },
        )
    }
    replyChainFor?.let { pressed ->
        ReplyChainSheet(
            chain = remember(pressed) { replyChain(pressed, latestShown) },
            onCopy = {
                clipboard.setText(AnnotatedString(pressed.message))
                notify(tr(Str.MessageCopied))
                replyChainFor = null
            },
            onDismiss = { replyChainFor = null },
        )
    }
    previewEmote?.let { shown ->
        val context = LocalContext.current
        EmotePreviewSheet(
            preview = shown,
            canSend = canSend,
            onUseInChat = {
                val (text, cursor) = insertAtCursor(draft.text, draft.selection.end, shown.name)
                draft = TextFieldValue(text, TextRange(cursor))
                previewEmote = null
                focusComposer()
            },
            onCopyName = {
                clipboard.setText(AnnotatedString(shown.name))
                notify(tr(Str.EmoteNameCopied, "name" to shown.name))
                previewEmote = null
            },
            onOpenPage = { url ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                }
            },
            onDismiss = { previewEmote = null },
        )
    }
    if (uploadNoticeOpen) {
        ImageUploadNotice(
            onConfirm = {
                uploadNoticeOpen = false
                onAcceptImageUploadNotice()
                pickImage()
            },
            onDismiss = { uploadNoticeOpen = false },
        )
    }

    // The app draws edge to edge, so the keyboard is only an inset: without this the
    // composer sat under it. Only the chat shrinks; the video above stays put.
    BoxWithConstraints(modifier = modifier.fillMaxSize().imePadding()) {
        // The picker takes about half the chat pane, capped so a tall portrait pane
        // still shows plenty of chat. Derived from this pane's own height, so the
        // same rule fits portrait under the player and the landscape side panel.
        val pickerHeight = (maxHeight * 0.5f).coerceAtMost(280.dp)

        Column(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density * textScale, density.fontScale)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(shown, key = { it.id }, contentType = { if (it.isSystem) 1 else 0 }) { message ->
                            val row = @Composable {
                                ChatMessageRow(
                                    message = message,
                                    emotes = emotes,
                                    badges = badges,
                                    showBadges = showBadges,
                                    actions = rowActions,
                                    flashed = message.id == flashedId,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            // The divider rides on the last history row instead of being a
                            // list item of its own, so every index still maps to a message.
                            if (message.id == lastHistoryId) {
                                Column {
                                    row()
                                    HistoryDivider()
                                }
                            } else {
                                row()
                            }
                        }
                    }
                    if (!following) {
                        Text(
                            tr(Str.NewMessagesBelow),
                            color = c.onPrimary,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                                .clip(CircleShape)
                                .background(c.primary)
                                .clickable {
                                    following = true
                                    scope.launch { if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex) }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                    // "Message copied" and friends, over the bottom of the list.
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
            }

            RoomModeChips(roomModes, Modifier.fillMaxWidth().padding(top = 6.dp))

            if (canSend) {
                if (pickerOpen) {
                    EmotePicker(
                        emotes = pickableEmotes,
                        notice = remember(emoteProvidersDown, L10n.language) { emoteHealthNotice(emoteProvidersDown) },
                        onRefresh = onRefreshEmotes,
                        onPick = { code ->
                            val (text, cursor) = insertAtCursor(draft.text, draft.selection.start, code)
                            draft = TextFieldValue(text, TextRange(cursor))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(pickerHeight)
                            .padding(start = 8.dp, end = 8.dp, top = 6.dp),
                    )
                }

                // Autocomplete strip, only while typing a recognised partial. Tapping a
                // chip is the touch stand-in for desktop's Tab.
                if (suggestions.isNotEmpty() && fieldFocused) {
                    SuggestionStrip(
                        suggestions = suggestions,
                        onPick = { s ->
                            val (text, cursor) = completeWord(draft.text, draft.selection.start, s.completion)
                            draft = TextFieldValue(text, TextRange(cursor))
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }

                replyingTo?.let { parent ->
                    ReplyBar(parent, onCancel = onCancelReply, modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp))
                }

                // The composer itself: a surfaceHigh pill that squares off to 16dp the
                // moment the field takes focus, echoing the press-morph language with a
                // focus-driven trigger since a text field is held, not tapped-and-released.
                val composerRadius by animateDpAsState(
                    targetValue = if (fieldFocused) PureTvTheme.shapes.md else PureTvTheme.shapes.pill,
                    animationSpec = PureTvMotion.MorphSpring,
                    label = "composerRadius",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .height(56.dp)
                        .clip(RoundedCornerShape(composerRadius.coerceAtLeast(0.dp)))
                        .background(c.surfaceHigh)
                        .padding(start = 18.dp, end = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (draft.text.isEmpty()) {
                            Text(tr(Str.SendAMessagePhone), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = c.onSurface,
                                fontSize = MaterialTheme.typography.bodyLarge.fontSize,
                            ),
                            cursorBrush = SolidColor(c.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(composerFocus)
                                // Shift+Backspace on a hardware keyboard (typing capitals) is a delete.
                                .onPreviewKeyEvent { onShiftBackspace(it, draft) { next -> draft = next } }
                                .onFocusChanged {
                                fieldFocused = it.isFocused
                                // Picker and keyboard take turns, like Twitch's app: tapping
                                // back into the field brings the keyboard and folds the picker.
                                if (it.isFocused) pickerOpen = false
                            },
                        )
                    }
                    if (onUploadImage != null) {
                        val progress = imageUploadProgress
                        if (progress != null) {
                            // Uploading: the button becomes its progress ring until the link is back.
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    progress = { progress.coerceIn(0f, 1f) },
                                    modifier = Modifier.size(22.dp).semantics { contentDescription = tr(Str.UploadingImage) },
                                    color = c.primary,
                                    trackColor = c.surfaceHighest,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        } else {
                            ExpressiveIconButton(
                                icon = ExpressiveIcons.AddImage,
                                contentDescription = tr(Str.ShareImage),
                                onClick = { if (imageUploadNoticeSeen) pickImage() else uploadNoticeOpen = true },
                                boxSize = 44.dp,
                                iconSize = 22.dp,
                            )
                        }
                    }
                    ExpressiveIconButton(
                        icon = ExpressiveIcons.Palette,
                        contentDescription = tr(Str.ChatAppearance),
                        onClick = { appearanceOpen = true },
                        boxSize = 44.dp,
                        iconSize = 22.dp,
                        tint = c.onSurfaceVariant,
                    )
                    ExpressiveIconButton(
                        icon = ExpressiveIcons.Emote,
                        contentDescription = tr(Str.Emotes),
                        onClick = {
                            pickerOpen = !pickerOpen
                            // Opening the picker drops the keyboard so the grid gets the
                            // room; the draft keeps its cursor for the insert.
                            if (pickerOpen) {
                                keyboard?.hide()
                                focusManager.clearFocus()
                            }
                        },
                        boxSize = 44.dp,
                        iconSize = 22.dp,
                        tint = if (pickerOpen) c.primary else c.onSurfaceVariant,
                    )
                    ExpressiveIconButton(
                        icon = ExpressiveIcons.Send,
                        contentDescription = tr(Str.SendMessage),
                        onClick = send,
                        style = ExpressiveButtonStyle.Filled,
                        boxSize = 44.dp,
                        iconSize = 22.dp,
                        enabled = draft.text.isNotBlank(),
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        noComposerText,
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        userCard?.let { card ->
            ChatUserCardSheet(
                card = card,
                messages = messages,
                emotes = emotes,
                canSend = canSend,
                canReplyToOrigin = card.canReply,
                onMention = {
                    onDismissUserCard()
                    mention(card.login, card.displayName)
                },
                onReply = {
                    card.origin?.let(onReply)
                    onDismissUserCard()
                    focusComposer()
                },
                onCopyName = {
                    clipboard.setText(AnnotatedString(card.login))
                    onDismissUserCard()
                    notify(tr(Str.NameCopied))
                },
                onDismiss = onDismissUserCard,
            )
        }
    }
}

/** What a chat row's gestures do. Null entries are off (signed out: nothing to send). */
private class ChatRowActions(
    /** Tap a name: their user card. */
    val onNameClick: (ChatMessage) -> Unit,
    /** Long-press a name: "@name " into the composer. */
    val onNameLongClick: ((ChatMessage) -> Unit)?,
    /** Double-tap a message: reply to it. */
    val onDoubleTap: ((ChatMessage) -> Unit)?,
    /** Tap the "replying to" line: jump to the message it answers. */
    val onReplyParentClick: (ChatMessage) -> Unit,
    /** Tap an emote: its larger view. */
    val onEmoteClick: (EmotePreview) -> Unit,
    /** Long-press a message: copy its text. */
    val onLongPress: (ChatMessage) -> Unit,
)

/**
 * Shown before the first image upload: where it goes and that it is public. Once
 * accepted it is not asked again (Settings keeps the answer).
 */
@Composable
private fun ImageUploadNotice(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = PureTvTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surfaceContainer,
        titleContentColor = c.onSurface,
        textContentColor = c.onSurfaceVariant,
        title = { Text(tr(Str.ShareImageTitle)) },
        text = {
            Text(tr(Str.ShareImageBody, "host" to ImageUploader.HOST))
        },
        confirmButton = {
            ExpressiveButton(text = tr(Str.ChooseImage), onClick = onConfirm, size = ExpressiveButtonSize.Small)
        },
        dismissButton = {
            ExpressiveButton(text = tr(Str.Cancel), onClick = onDismiss, style = ExpressiveButtonStyle.Text, size = ExpressiveButtonSize.Small)
        },
    )
}

/** "Replying to @name: what they said", with a way out, above the composer while a reply is set. */
@Composable
private fun ReplyBar(parent: ChatMessage, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val nameColor = remember(parent.color) { parseChatColor(parent.color, c.primary) }
    // Keyed on the language: the words around the name are translated, and the name
    // keeps its colour wherever the translation puts it.
    val text = remember(parent, nameColor, L10n.language) {
        val marker = "\u0000"
        val (before, after) = tr(Str.ReplyingToCap, "name" to marker).split(marker).let { it.first() to it.getOrElse(1) { "" } }
        buildAnnotatedString {
            append(before)
            withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)) { append("@" + parent.displayName) }
            append(after)
            append(": " + parent.message)
        }
    }
    Row(
        modifier = modifier
            .clip(PureTvTheme.shapes.mdShape)
            .background(c.surfaceContainer)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ExpressiveIconButton(
            icon = ExpressiveIcons.Close,
            contentDescription = tr(Str.CancelReply),
            onClick = onCancel,
            boxSize = 40.dp,
            iconSize = 18.dp,
        )
    }
}

/**
 * One chat message: its own rounded [PureTvTheme.shapes.md] container that fills
 * [PureTvAndroidColors.surfaceHigh] under the finger, or [PureTvAndroidColors.primaryContainer]
 * standing (not just on press) when it @-mentions the viewer, so a ping is
 * legible while scrolling past rather than only while touched.
 */
@OptIn(ExperimentalFoundationApi::class) // combinedClickable
@Composable
private fun ChatMessageRow(
    message: ChatMessage,
    emotes: Map<String, String>,
    badges: BadgeIndex,
    showBadges: Boolean,
    actions: ChatRowActions,
    flashed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    // Subs, raids, "chat cleared" and Twitch's notices carry no user identity: one
    // centred, muted line instead of the name, badge and emote pipeline.
    if (message.isSystem && message.isMilestone) {
        // A shared watch streak: a filled banner so it stands out from sub and raid lines.
        Text(
            message.message,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = c.onPrimaryContainer,
            textAlign = TextAlign.Center,
            modifier = modifier
                .alpha(if (message.isHistory) HISTORY_ALPHA else 1f)
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .clip(PureTvTheme.shapes.mdShape)
                .background(c.primaryContainer)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
        return
    }
    if (message.isSystem) {
        Text(
            message.message,
            style = MaterialTheme.typography.labelMedium,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = modifier
                .alpha(if (message.isHistory) HISTORY_ALPHA else 1f)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
        return
    }
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    // A mention keeps its fill; any other row lights up while pressed. The press fill
    // is an indication node, not per-row state and animation, which every row in a
    // busy chat paid for whether or not it was ever touched.
    val fill = when {
        flashed -> c.secondaryContainer
        message.mentionsSelf -> c.primaryContainer
        else -> Color.Transparent
    }
    val pressFill = if (message.mentionsSelf) null else PressFill(c.surfaceHigh)
    val nameColor = remember(message.color) { parseChatColor(message.color, c.primary) }
    val timestamp = remember(message.timestamp) { formatClock(message.timestamp) }
    // Keyed on the whole message, not its id: a moderator's delete arrives as a
    // copy with the same id, and an id key would keep showing the original words.
    val taps = remember(message, actions) {
        EmoteTaps(
            onOpen = actions.onEmoteClick,
            onLongPress = { actions.onLongPress(message) },
            onDoubleTap = actions.onDoubleTap?.let { reply -> { reply(message) } },
        )
    }
    val (bodyText, bodyInline) = remember(message, emotes, taps) { buildChatBody(message, emotes, taps) }

    Column(
        modifier = modifier
            // Lines from before the viewer joined (recent-messages history) sit back a little.
            .alpha(if (message.isHistory) HISTORY_ALPHA else 1f)
            .clip(shapes.mdShape)
            .background(fill)
            // The row's one gesture handler (the name has its own): double-tap replies,
            // long-press copies. A plain tap does nothing; the interaction source still
            // drives the press fill. Emotes are inline text content, so they count as
            // the message rather than catching taps of their own.
            .combinedClickable(
                interactionSource = interaction,
                indication = pressFill,
                onLongClickLabel = tr(Str.CopyMessage),
                onLongClick = { actions.onLongPress(message) },
                onDoubleClick = actions.onDoubleTap?.let { reply -> { reply(message) } },
                onClick = {},
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        message.replyParentDisplayName?.let { parent ->
            Text(
                "↪ " + tr(Str.ReplyingTo, "name" to parent) + ": " + message.replyParentBody.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .then(
                        if (message.replyParentId != null) {
                            Modifier.clip(shapes.smShape).clickable(onClickLabel = tr(Str.ReplyingTo, "name" to parent)) { actions.onReplyParentClick(message) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(bottom = 2.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val resolvedBadges = remember(message.badges, badges) {
                if (badges === BadgeIndex.EMPTY) emptyList()
                else message.badges.mapNotNull { badges.resolve(it.setId, it.version) }
            }
            val missingChips = remember(message, badges) { missingRankChips(message, badges) }
            if (!showBadges) {
                // Badges turned off: name and message only.
            } else {
                // Badge art is square (BadgeIndex picks the 2x CDN image).
                resolvedBadges.forEach { badge ->
                    AsyncImage(model = badge.url, contentDescription = badge.title, modifier = Modifier.size(18.dp))
                }
                // Art not loaded yet (or missing for this rank): a text chip keeps it legible.
                missingChips.forEach { chip ->
                    when (chip) {
                        RankChip.HOST -> ChatBadgeChip("HOST", c.primary, c.onPrimary)
                        RankChip.MOD -> ChatBadgeChip("MOD", c.tertiaryContainer, c.onTertiaryContainer)
                        RankChip.SUB -> ChatBadgeChip("SUB", c.secondaryContainer, c.onSecondaryContainer)
                    }
                }
            }
            Text(
                message.displayName,
                color = nameColor,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Tap for their card, long-press to @-mention them.
                modifier = Modifier
                    .weight(1f, fill = false)
                    .combinedClickable(
                        onClickLabel = tr(Str.ShowUserCard),
                        onClick = { actions.onNameClick(message) },
                        onLongClickLabel = tr(Str.Mention),
                        onLongClick = actions.onNameLongClick?.let { mention -> { mention(message) } },
                    ),
            )
            Text(timestamp, style = PureTvType.dataSmall, color = c.onSurfaceVariant.copy(alpha = 0.6f))
        }
        if (message.deleted) {
            // A moderator removed this (timeout, ban or delete). The row stays as a
            // tombstone so the conversation around it still reads.
            Text(
                tr(Str.MessageDeleted),
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                color = c.onSurfaceVariant,
            )
        } else {
            Text(
                text = bodyText,
                inlineContent = bodyInline,
                style = MaterialTheme.typography.bodyLarge,
                color = c.onSurface,
            )
        }
    }
}

/** A hairline with a small label under the last history row: everything above it came before the viewer joined. */
@Composable
private fun HistoryDivider() {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(c.outlineVariant))
        Text(tr(Str.EarlierMessagesAbove), style = PureTvType.dataSmall, color = c.onSurfaceVariant)
        Box(Modifier.weight(1f).height(1.dp).background(c.outlineVariant))
    }
}

/**
 * Slow, emote-only, followers-only and sub-only as muted pills, so a message that
 * will not go through is explained before it is typed. Nothing when the room is open.
 */
@Composable
private fun RoomModeChips(modes: ChatRoomModes, modifier: Modifier = Modifier) {
    val labels = remember(modes, L10n.language) { modes.labels() }
    if (labels.isEmpty()) return
    val c = PureTvTheme.colors
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(labels, key = { it }) { label ->
            Text(
                label,
                style = PureTvType.dataSmall,
                color = c.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(PureTvTheme.shapes.pillShape)
                    .background(c.surfaceHigh)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun ChatBadgeChip(text: String, bg: Color, fg: Color) {
    Text(
        text,
        style = PureTvType.dataSmall,
        color = fg,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/** Section headings in the picker, matching desktop's `EmotePickerPanel`. */
private fun EmoteSource.pickerLabel(): String = when (this) {
    EmoteSource.TWITCH_CHANNEL -> tr(Str.EmoteChannel)
    EmoteSource.TWITCH_USER -> tr(Str.EmoteYours)
    EmoteSource.TWITCH_GLOBAL -> tr(Str.EmoteGlobal)
    EmoteSource.BTTV -> "BetterTTV"
    EmoteSource.FFZ -> "FrankerFaceZ"
    EmoteSource.SEVENTV -> "7TV"
}

/**
 * The emote picker: a search field over a multi-row grid, sectioned by provider
 * (channel Twitch emotes first, in [com.puretv.twitch.core.emotes.buildPickableEmotes]
 * order). The caller bounds its height; the grid scrolls inside it. Tapping a
 * tile hands the emote's code to [onPick], which inserts it at the draft's cursor.
 */
@Composable
private fun EmotePicker(
    emotes: List<PickableEmote>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    notice: String? = null,
    onRefresh: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var lockedNote by remember { mutableStateOf<String?>(null) }
    val grouped = remember(query, emotes) {
        val q = query.trim()
        val filtered = if (q.isEmpty()) emotes else emotes.filter { it.code.contains(q, ignoreCase = true) }
        filtered.groupBy { it.source }
    }

    Column(
        modifier = modifier
            .clip(PureTvTheme.shapes.mdShape)
            .background(c.surfaceContainer)
            .padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(PureTvTheme.shapes.pillShape)
                    .background(c.surfaceHigh)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(tr(Str.SearchEmotes), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = c.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                    cursorBrush = SolidColor(c.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (onRefresh != null) {
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Refresh,
                    contentDescription = tr(Str.RefreshEmotes),
                    onClick = onRefresh,
                    boxSize = 40.dp,
                    iconSize = 20.dp,
                )
            }
        }
        (lockedNote ?: notice)?.let { shownNotice ->
            Text(
                shownNotice,
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))

        if (grouped.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    tr(if (emotes.isEmpty()) Str.EmotesStillLoading else Str.NoEmotesMatch),
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 44.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                grouped.forEach { (source, group) ->
                    item(key = "header:" + source.name, span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            source.pickerLabel().uppercase(),
                            style = PureTvType.dataSmall,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                        )
                    }
                    // buildPickableEmotes de-dupes codes, so source + code is unique.
                    items(group, key = { it.source.name + ":" + it.code }) { emote ->
                        AsyncImage(
                            model = emoteModel(emote.imageUrl, emote.staticUrl),
                            contentDescription = emote.code,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(PureTvTheme.shapes.smShape)
                                .alpha(if (emote.locked) 0.35f else 1f)
                                .clickable {
                                    if (emote.locked) {
                                        lockedNote = tr(Str.EmoteLocked, "emote" to emote.code)
                                    } else {
                                        lockedNote = null
                                        onPick(emote.code)
                                    }
                                }
                                .padding(4.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Horizontally scrolling completion chips for the word being typed: an emote chip
 * shows its image and code, a chatter chip shows the "@Name" it will insert.
 */
@Composable
private fun SuggestionStrip(
    suggestions: List<ComposerSuggestion>,
    onPick: (ComposerSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(suggestions, key = { (if (it is ComposerSuggestion.User) "u:" else "e:") + it.completion }) { s ->
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(PureTvTheme.shapes.pillShape)
                    .background(c.surfaceHigh)
                    .clickable { onPick(s) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (s is ComposerSuggestion.Emote) {
                    AsyncImage(
                        model = emoteModel(s.emote.imageUrl, s.emote.staticUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(s.completion, color = c.onSurfaceVariant, style = PureTvType.dataSmall, maxLines = 1)
            }
        }
    }
}

// twitchEmoteUrl(id) comes from EmoteText.kt (same package): the CDN URL builder
// for first-party Twitch emotes.

internal fun buildChatBody(
    message: ChatMessage,
    emotes: Map<String, String>,
    taps: EmoteTaps? = null,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        message.parsedParts.forEach { part ->
            when (part) {
                is MessagePart.Text -> appendChatWords(part.content, emotes, inline, taps)
                is MessagePart.TwitchEmote -> appendChatEmote("tw_${part.id}", part.name, twitchEmoteUrl(part.id), inline, taps) { twitchEmotePreview(part.id, part.name) }
                is MessagePart.ThirdPartyEmote -> {
                    EmoteStills.record(part.url, part.staticUrl)
                    appendChatEmote("tp_${part.name}", part.name, part.url, inline, taps) { emotePreview(part.name, part.url) }
                }
            }
        }
    }
    return text to inline
}

private fun AnnotatedString.Builder.appendChatWords(
    content: String,
    emotes: Map<String, String>,
    inline: HashMap<String, InlineTextContent>,
    taps: EmoteTaps?,
) {
    val tokens = content.split(" ")
    tokens.forEachIndexed { i, token ->
        val url = if (token.isNotBlank()) emotes[token] else null
        if (url != null) appendChatEmote("tp_$token", token, url, inline, taps) { emotePreview(token, url) } else append(token)
        if (i < tokens.lastIndex) append(" ")
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun AnnotatedString.Builder.appendChatEmote(
    id: String,
    name: String,
    url: String,
    inline: HashMap<String, InlineTextContent>,
    taps: EmoteTaps?,
    preview: () -> EmotePreview,
) {
    appendInlineContent(id, name)
    if (!inline.containsKey(id)) {
        inline[id] = InlineTextContent(
            Placeholder(width = 1.8.em, height = 1.8.em, placeholderVerticalAlign = PlaceholderVerticalAlign.Center),
        ) {
            AsyncImage(
                model = emoteModel(url),
                contentDescription = name,
                modifier = Modifier.fillMaxSize().then(
                    if (taps == null) {
                        Modifier
                    } else {
                        // The emote is its own tap target: tap opens the larger view; long-press and
                        // double-tap do what they do on the rest of the row.
                        Modifier.combinedClickable(
                            onLongClick = taps.onLongPress,
                            onDoubleClick = taps.onDoubleTap,
                            onClick = { taps.onOpen(preview()) },
                        )
                    },
                ),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

/** Twitch sends chat colors as `#RRGGBB` hex strings (or empty for the default). */
internal fun parseChatColor(hex: String, fallback: Color): Color =
    if (hex.isBlank()) {
        fallback
    } else {
        runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
    }

/** "HH:mm" in the device's time zone, for chat rows and the user card. */
internal fun formatClock(epochMs: Long): String =
    runCatching { Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(ClockFormatter) }.getOrDefault("")

// One shared formatter: a SimpleDateFormat per row was built on every chat line.
private val ClockFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** New lines closer together than this snap into view instead of gliding. */
private const val GLIDE_MIN_GAP_MS = 500L

/** How long the line a reply points at stays lit after the jump. */
private const val REPLY_FLASH_MS = 1_400L

/** A jump further than this many rows (chat history arriving) snaps instead of gliding. */
private const val FAR_JUMP_ROWS = 20

/** Rows from before the viewer joined are drawn this faint. */
private const val HISTORY_ALPHA = 0.6f

/** The most rows kept on screen while the viewer reads back (see [keepReadRows]). */
private const val MAX_READING_ROWS = 1_000

/**
 * The rows to draw while the viewer is scrolled up reading: the [live] rows, with
 * any row [shown] had above them put back on top, so nothing the viewer is looking
 * at disappears when the live list drops its oldest rows. Live rows win, so a
 * moderator's delete still shows. History landing on top, or a list with nothing
 * in common with what was shown, simply gives [live].
 */
internal fun keepReadRows(shown: List<ChatMessage>, live: List<ChatMessage>, max: Int = MAX_READING_ROWS): List<ChatMessage> {
    if (shown.isEmpty() || live.isEmpty()) return live
    val firstLive = live[0].id
    val dropped = shown.indexOfFirst { it.id == firstLive }
    if (dropped <= 0) return live
    val out = ArrayList<ChatMessage>(dropped + live.size)
    out.addAll(shown.subList(0, dropped))
    out.addAll(live)
    return if (out.size > max) ArrayList(out.subList(out.size - max, out.size)) else out
}

/**
 * Fills a chat row with [color] while it is pressed, fading in and out. One node
 * per row that only does work when a press arrives.
 */
private class PressFill(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressFillNode(interactionSource, color)
    override fun equals(other: Any?): Boolean = other is PressFill && other.color == color
    override fun hashCode(): Int = color.hashCode()
}

private class PressFillNode(
    private val interactions: InteractionSource,
    private val color: Color,
) : Modifier.Node(), DrawModifierNode {
    private val shown = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var presses = 0
            interactions.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> presses++
                    is PressInteraction.Release, is PressInteraction.Cancel -> presses = (presses - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                val target = if (presses > 0) 1f else 0f
                launch { shown.animateTo(target, tween(PureTvMotion.Fast)) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val alpha = shown.value
        if (alpha > 0f) drawRect(color.copy(alpha = color.alpha * alpha))
        drawContent()
    }
}

/**
 * What tapping an emote inside a chat row does: open its larger view, and keep the
 * row's own long-press (copy) and double-tap (reply) working when they land on one.
 * Null where emotes are only pictures (the user card's message list).
 */
internal class EmoteTaps(
    val onOpen: (EmotePreview) -> Unit,
    val onLongPress: () -> Unit,
    val onDoubleTap: (() -> Unit)?,
)

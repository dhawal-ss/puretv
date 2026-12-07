package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.LocalFollowsFile
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.Koin
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * Settings panel for the PureTV follow list: how many there are, and Export / Import as
 * a JSON file. The file moves the list to another computer or to the phone app, and
 * the phone's export imports here too.
 */
@Composable
fun FollowsBackupPanel(koin: Koin) {
    val c = PureTvTheme.colors
    val store = remember { koin.get<LocalFollowStore>() }
    val status = remember { koin.get<FollowStatus>() }
    val follows by store.follows.collectAsState()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(block: suspend () -> String) {
        busy = true
        scope.launch {
            note = try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: IllegalArgumentException) {
                e.message ?: "That file isn't a PureTV follow list."
            } catch (_: Exception) {
                "Couldn't read or write that file."
            } finally {
                busy = false
            }
        }
    }

    ExpressivePanel {
        Column {
            Text("PureTV follows", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(
                when (follows.size) {
                    0 -> "Channels you follow in PureTV are kept on this computer. Export a copy to move them to another computer or to the phone app."
                    1 -> "1 channel followed in PureTV on this computer. Export a copy to move it to another computer or to the phone app."
                    else -> "${follows.size} channels followed in PureTV on this computer. Export a copy to move them to another computer or to the phone app."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpressiveButton(
                    text = "Export",
                    onClick = {
                        val file = chooseFile("Export PureTV follows", FileDialog.SAVE) ?: return@ExpressiveButton
                        run {
                            val list = store.all()
                            withContext(Dispatchers.IO) {
                                file.writeText(LocalFollowsFile.encode(list, System.currentTimeMillis()), Charsets.UTF_8)
                            }
                            if (list.size == 1) "Saved 1 follow." else "Saved ${list.size} follows."
                        }
                    },
                    style = ExpressiveButtonStyle.Tonal,
                    enabled = !busy && follows.isNotEmpty(),
                )
                ExpressiveButton(
                    text = "Import",
                    onClick = {
                        val file = chooseFile("Import PureTV follows", FileDialog.LOAD) ?: return@ExpressiveButton
                        run {
                            val parsed = withContext(Dispatchers.IO) {
                                if (file.length() > LocalFollowsFile.MAX_BYTES) {
                                    throw IllegalArgumentException("That file is too big to be a follow list.")
                                }
                                LocalFollowsFile.decode(file.readText(Charsets.UTF_8))
                            }
                            val added = withContext(Dispatchers.Default) { status.importLocal(parsed.follows) }
                            importNote(added, alreadySaved = parsed.follows.size - added, skipped = parsed.skipped)
                        }
                    },
                    style = ExpressiveButtonStyle.Outlined,
                    enabled = !busy,
                )
            }
            // The result of an export or import eases in under the buttons.
            AnimatedReveal(note) {
                Column {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = c.primary)
                }
            }
        }
    }
}

/** The system's own open or save dialog. Null when cancelled. */
private fun chooseFile(title: String, mode: Int): File? {
    val dialog = FileDialog(null as Frame?, title, mode)
    if (mode == FileDialog.SAVE) dialog.file = LocalFollowsFile.SUGGESTED_NAME
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory ?: "", name)
}

private fun importNote(added: Int, alreadySaved: Int, skipped: Int): String {
    fun follows(n: Int) = if (n == 1) "1 follow" else "$n follows"
    val parts = buildList {
        add(if (added == 0) "No new follows" else "Added ${follows(added)}")
        if (alreadySaved > 0) add("$alreadySaved already saved")
        if (skipped > 0) add("$skipped skipped")
    }
    return parts.joinToString(", ") + "."
}

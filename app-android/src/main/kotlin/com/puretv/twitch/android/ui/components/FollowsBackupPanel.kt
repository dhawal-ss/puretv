package com.puretv.twitch.android.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.puretv.twitch.android.data.FollowsBackup
import com.puretv.twitch.android.data.FollowsImportResult
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.LocalFollowsFile
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import kotlin.coroutines.cancellation.CancellationException

/**
 * Settings panel for the PureTV follow list: how many there are, and Export / Import
 * through the system file picker. Android does not back the app up, so a file is how
 * the list survives an uninstall or moves to a new phone.
 */
@Composable
fun FollowsBackupPanel() {
    val c = PureTvTheme.colors
    val store = koinInject<LocalFollowStore>()
    val backup = koinInject<FollowsBackup>()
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

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(LocalFollowsFile.MIME_TYPE)) { uri ->
        if (uri != null) run { backup.export(uri).let { n -> "Saved $n ${if (n == 1) "follow" else "follows"}." } }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run { importNote(backup.import(uri)) }
    }

    ExpressivePanel {
        Column {
            Text("PureTV follows", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(
                when (follows.size) {
                    0 -> "Channels you follow in PureTV are kept on this phone. Uninstalling removes them, so export a copy to keep them or move them to a new phone."
                    1 -> "1 channel followed in PureTV on this phone. Uninstalling removes it, so export a copy to keep it or move it to a new phone."
                    else -> "${follows.size} channels followed in PureTV on this phone. Uninstalling removes them, so export a copy to keep them or move them to a new phone."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpressiveButton(
                    text = "Export",
                    onClick = { exportLauncher.launch(LocalFollowsFile.SUGGESTED_NAME) },
                    style = ExpressiveButtonStyle.Tonal,
                    icon = ExpressiveIcons.Download,
                    enabled = !busy && follows.isNotEmpty(),
                )
                ExpressiveButton(
                    text = "Import",
                    // Some file providers label .json as plain text or a generic binary.
                    onClick = { importLauncher.launch(arrayOf(LocalFollowsFile.MIME_TYPE, "text/*", "application/octet-stream")) },
                    style = ExpressiveButtonStyle.Outlined,
                    enabled = !busy,
                )
            }
            note?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = c.primary)
            }
        }
    }
}

private fun importNote(result: FollowsImportResult): String {
    fun follows(n: Int) = if (n == 1) "1 follow" else "$n follows"
    val parts = buildList {
        add(if (result.added == 0) "No new follows" else "Added ${follows(result.added)}")
        if (result.alreadySaved > 0) add("${result.alreadySaved} already saved")
        if (result.skipped > 0) add("${result.skipped} skipped")
    }
    return parts.joinToString(", ") + "."
}

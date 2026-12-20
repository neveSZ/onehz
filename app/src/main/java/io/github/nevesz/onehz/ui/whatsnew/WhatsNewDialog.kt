package io.github.nevesz.onehz.ui.whatsnew

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.nevesz.onehz.R
import io.github.nevesz.onehz.core.ReleaseNotes

/** Dialog for the current version's release notes, shared by the update prompt and About. */
@Composable
fun WhatsNewDialog(
    versionName: String,
    notes: String,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.whats_new_title, versionName)) },
        text = {
            Text(
                text = notes,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.whats_new_got_it))
            }
        },
        dismissButton = {
            TextButton(onClick = {
                runCatching { uriHandler.openUri(ReleaseNotes.FULL_CHANGELOG_URL) }
                onDismiss()
            }) {
                Text(stringResource(R.string.whats_new_changelog))
            }
        }
    )
}

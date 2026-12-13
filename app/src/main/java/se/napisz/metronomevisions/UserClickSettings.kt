package se.napisz.metronomevisions

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun UserClickSettings(
    clicks: UserClicks,
    updating: Boolean,
    onImport: (UserClickSlot, Uri) -> Unit,
    onRemove: (UserClickSlot) -> Unit,
) {
    var pendingSlot by rememberSaveable { mutableStateOf<UserClickSlot?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = pendingSlot
        pendingSlot = null
        if (slot != null && uri != null) onImport(slot, uri)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.user_sound_settings),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.user_sound_formats),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (slot in UserClickSlot.entries) {
            val isRegular = slot == UserClickSlot.REGULAR
            val label = stringResource(if (isRegular) R.string.user_sound_regular else R.string.user_sound_accent)
            val click = if (isRegular) clicks.regular else clicks.accent
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        click?.name ?: stringResource(
                            if (clicks.available) R.string.user_sound_generated else R.string.user_sound_empty,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalButton(
                    enabled = !updating,
                    onClick = {
                        pendingSlot = slot
                        picker.launch(arrayOf("audio/*", "application/ogg"))
                    },
                ) {
                    Text(stringResource(if (click == null) R.string.user_sound_pick else R.string.user_sound_replace))
                }
                if (click != null) {
                    IconButton(enabled = !updating, onClick = { onRemove(slot) }) {
                        Icon(painterResource(R.drawable.ic_cue_delete), stringResource(R.string.user_sound_remove, label))
                    }
                }
            }
        }
        if (updating) Text(stringResource(R.string.user_sound_updating))
    }
}

package se.napisz.metronomevisions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

@Composable
internal fun ClickSoundPicker(sound: ClickSound, onSoundChange: (ClickSound) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val currentSound = stringResource(sound.labelId)
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painterResource(R.drawable.ic_click_sound),
                contentDescription = stringResource(R.string.click_sound, currentSound),
                tint = colors.primary,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = colors.surface,
        ) {
            ClickSound.entries.forEach { option ->
                val isSelected = option == sound
                DropdownMenuItem(
                    text = { Text(stringResource(option.labelId)) },
                    onClick = {
                        onSoundChange(option)
                        expanded = false
                    },
                    modifier = Modifier
                        .background(if (isSelected) colors.secondary else Color.Transparent)
                        .semantics { selected = isSelected },
                )
            }
        }
    }
}

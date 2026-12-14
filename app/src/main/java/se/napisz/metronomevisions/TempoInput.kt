package se.napisz.metronomevisions

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun EditableTempoValue(bpm: Int, onBpmChange: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Text(
        text = stringResource(R.string.bpm_value, bpm),
        modifier = Modifier.clickable(
            onClickLabel = stringResource(R.string.edit_tempo),
            role = Role.Button,
            onClick = { editing = true },
        ),
        style = MaterialTheme.typography.headlineLarge,
    )
    if (editing) {
        TempoDialog(
            bpm = bpm,
            onDismiss = { editing = false },
            onSave = {
                onBpmChange(it)
                editing = false
            },
        )
    }
}

@Composable
private fun TempoDialog(bpm: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val initial = bpm.toString()
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, selection = TextRange(0, initial.length)))
    }
    val value = input.text.toIntOrNull()?.takeIf { it in MIN_BPM..MAX_BPM }
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_tempo)) },
        text = {
            val keyboard = LocalSoftwareKeyboardController.current
            OutlinedTextField(
                value = input,
                onValueChange = { next ->
                    if (next.text.length <= MAX_BPM.toString().length && next.text.all(Char::isDigit)) {
                        input = next
                    }
                },
                modifier = Modifier.focusRequester(focusRequester),
                label = { Text(stringResource(R.string.tempo)) },
                supportingText = { Text(stringResource(R.string.tempo_range, MIN_BPM, MAX_BPM)) },
                isError = input.text.isNotEmpty() && value == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { value?.let(onSave) }),
            )
            LaunchedEffect(Unit) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        },
        confirmButton = {
            TextButton(onClick = { value?.let(onSave) }, enabled = value != null) {
                Text(stringResource(R.string.apply_tempo))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun TapTempoButton(onBpmChange: (Int) -> Unit) {
    val taps = remember { ArrayDeque<Long>() }
    val description = stringResource(R.string.tap_tempo_description)
    FilledTonalButton(
        onClick = {
            val now = SystemClock.elapsedRealtime()
            val previous = taps.lastOrNull()
            if (previous != null && now - previous > 2_500) taps.clear()
            if (taps.lastOrNull()?.let { now - it >= 150 } != false) {
                taps.addLast(now)
                if (taps.size > 5) taps.removeFirst()
                if (taps.size >= 2) {
                    val bpm = 60_000.0 * (taps.size - 1) / (now - taps.first())
                    onBpmChange(bpm.roundToInt().coerceIn(MIN_BPM, MAX_BPM))
                }
            }
        },
        modifier = Modifier.size(80.dp).semantics { contentDescription = description },
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(stringResource(R.string.tap_tempo), style = MaterialTheme.typography.titleMedium)
    }
}

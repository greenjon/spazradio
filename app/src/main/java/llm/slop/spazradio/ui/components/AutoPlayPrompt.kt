package llm.slop.spazradio.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import llm.slop.spazradio.R

/** Asked once, over the already playing radio. Dismissing it counts as no. */
@Composable
fun AutoPlayPrompt(onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        title = { Text(stringResource(R.string.autoplay_ask_title)) },
        text = { Text(stringResource(R.string.autoplay_ask_text)) },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.autoplay_ask_yes)) }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.autoplay_ask_no)) }
        }
    )
}

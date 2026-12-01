package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import app.gamenative.R
import com.winlator.container.Container
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.InputControlsManager

// Older containers use zero to request their orientation-dependent default.
internal fun Container.selectedLayoutId(): Int? =
    sessionLayoutId ?: getExtra("profileId", "0").toIntOrNull()?.takeIf { it != 0 || getExtra("selectedProfileZero", "false") == "true" }

internal fun Container.chooseLayout(id: Int) {
    if (sessionLayoutId != null) sessionLayoutId = id
    else {
        putExtra("profileId", id.toString())
        putExtra("selectedProfileZero", (id == 0).toString())
        saveData()
    }
}

@Composable
internal fun LayoutFileActions(draft: ControlsProfile?, manager: InputControlsManager?, onFinish: (ControlsProfile) -> Unit) {
    if (draft == null || manager == null) return
    val current = manager.getProfile(draft.id) ?: return
    var choose by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    val profiles = manager.getProfiles(false)
    Box {
        TextButton(onClick = { choose = true }) { Text(stringResource(R.string.layout_select), color = Color.White) }
        DropdownMenu(expanded = choose, onDismissRequest = { choose = false }) {
            Text(stringResource(R.string.layout_switch_saves), modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelSmall)
            profiles.forEach { profile ->
                DropdownMenuItem(text = { Text(if (profile.id == current.id) "✓  ${profile.name}" else profile.name) },
                    onClick = {
                        choose = false
                        if (profile.id != current.id) {
                            if (draft.commitLayout()) onFinish(profile) else failed = true
                        }
                    })
            }
        }
    }
    TextButton(onClick = { name = ""; naming = true }) { Text(stringResource(R.string.layout_save_as), color = Color.White) }
    TextButton(onClick = { if (draft.commitLayout()) onFinish(current) else failed = true }) {
        Text(stringResource(R.string.save), color = Color.White)
    }
    TextButton(onClick = { onFinish(current) }) { Text(stringResource(R.string.close), color = Color.White) }

    if (naming) {
        val trimmed = name.trim()
        val duplicate = profiles.any { it.name.equals(trimmed, ignoreCase = true) }
        AlertDialog(onDismissRequest = { naming = false }, title = { Text(stringResource(R.string.layout_save_as)) },
            text = {
                Column {
                    Text(stringResource(R.string.layout_current, current.name))
                    OutlinedTextField(name, { name = it }, singleLine = true, isError = duplicate,
                        label = { Text(stringResource(R.string.layout_name)) })
                    if (duplicate) Text(stringResource(R.string.layout_name_taken), color = MaterialTheme.colorScheme.error)
                }
            }, confirmButton = {
                TextButton(enabled = trimmed.isNotEmpty() && !duplicate, onClick = {
                    val copy = manager.saveLayoutAs(draft, trimmed)
                    if (copy == null) failed = true else { naming = false; onFinish(copy) }
                }) { Text(stringResource(R.string.save)) }
            }, dismissButton = {
                TextButton(onClick = { naming = false }) { Text(stringResource(android.R.string.cancel)) }
            })
    }
    if (failed) AlertDialog(onDismissRequest = { failed = false }, text = { Text(stringResource(R.string.layout_save_failed)) },
        confirmButton = { TextButton(onClick = { failed = false }) { Text(stringResource(android.R.string.ok)) } })
}

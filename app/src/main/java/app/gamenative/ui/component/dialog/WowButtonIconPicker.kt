package app.gamenative.ui.component.dialog

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.gamenative.R
import app.gamenative.input.WowButtonIcons

@Composable
internal fun WowButtonIconPicker(onSelect: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val catalog by produceState<List<app.gamenative.input.WowIcon>>(emptyList(), context) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            WowButtonIcons.entries(context).values.sortedBy {
                when { it.category == 1 -> 0; it.key.startsWith("forever.") -> 1; it.category == 3 -> 3; else -> 2 }
            }
        }
    }
    val chinese = context.resources.configuration.locales[0].language == "zh"
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableIntStateOf(0) }
    val results = remember(query, catalog, category) {
        val terms = query.lowercase().trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        catalog.filter { (category == 0 || it.category == category) && it.matches(terms) }
    }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).padding(16.dp)) {
                Text(stringResource(R.string.wow_button_icon), style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.wow_icon_search)) })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(R.string.wow_filter_all, R.string.wow_filter_menus, R.string.wow_filter_skills, R.string.wow_filter_equipment)
                        .forEachIndexed { index, label ->
                            FilterChip(selected = category == index, onClick = { category = index }, label = { Text(stringResource(label)) })
                        }
                }
                if (catalog.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (results.isEmpty()) Text(stringResource(R.string.wow_icon_no_matches), Modifier.padding(12.dp))
                key(query, category) {
                    LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.weight(1f)) {
                        items(results, key = { it.key }) { item ->
                            val label = (if (chinese) item.chinese else item.english).substringBefore(" / ")
                            Column(Modifier.fillMaxWidth().clickable { onSelect(item.key) }.padding(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                val bitmap = remember(item.key) { WowButtonIcons.bitmap(context, item.key)?.asImageBitmap() }
                                if (bitmap != null) Image(bitmap, null, Modifier.size(48.dp))
                                Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { onSelect("") }) { Text(stringResource(R.string.wow_icon_clear)) }
                    TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) }
                }
            }
        }
    }
}

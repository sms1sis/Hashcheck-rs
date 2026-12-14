package app.hashcheck

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

/** Folder results beyond this many are not drawn (they are still in the copied checksum list). */
private const val MAX_FOLDER_ROWS = 200

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HashScreen(vm: HashViewModel = viewModel()) {
    val clipboard = LocalClipboardManager.current

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onFilePicked(uri)
    }
    val pickChecksum = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onChecksumFilePicked(uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }

    Scaffold { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Hash Checker",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                AppMenu()
            }

            TabRow(selectedTabIndex = vm.mode.ordinal) {
                InputMode.entries.forEach { m ->
                    Tab(
                        selected = vm.mode == m,
                        onClick = { vm.selectMode(m) },
                        text = { Text(m.name) },
                    )
                }
            }

            // ---- what to hash ----
            when (vm.mode) {
                InputMode.Text -> OutlinedTextField(
                    value = vm.text,
                    onValueChange = vm::updateText,
                    label = { Text("Text to hash") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )

                InputMode.File -> PickerRow(
                    label = vm.fileName?.let { it + (vm.fileSize?.let { s -> " · " + formatSize(s) } ?: "") }
                        ?: "No file chosen",
                    button = if (vm.fileName == null) "Choose file" else "Change file",
                    onClick = { pickFile.launch(arrayOf("*/*")) },
                )

                InputMode.Folder -> PickerRow(
                    label = vm.folderName ?: "No folder chosen",
                    button = if (vm.folderName == null) "Choose folder" else "Change folder",
                    onClick = { pickFolder.launch(null) },
                )
            }

            // ---- algorithms ----
            Text("Algorithms", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                vm.algorithmNames.forEach { name ->
                    FilterChip(
                        selected = name in vm.selected,
                        onClick = { vm.toggleAlgorithm(name) },
                        label = { Text(name) },
                        enabled = !vm.busy,
                    )
                }
            }
            if (vm.mode == InputMode.Folder) {
                Text(
                    "A folder is hashed with one algorithm at a time.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // ---- expected hash ----
            if (vm.mode != InputMode.Folder) {
                OutlinedTextField(
                    value = vm.expected,
                    onValueChange = vm::updateExpected,
                    label = { Text("Expected hash (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { clipboard.getText()?.text?.let(vm::updateExpected) }) {
                        Text("Paste")
                    }
                    if (vm.mode == InputMode.File) {
                        TextButton(onClick = { pickChecksum.launch(arrayOf("*/*")) }) {
                            Text("From checksum file")
                        }
                    }
                    if (vm.expected.isNotEmpty()) {
                        TextButton(onClick = { vm.updateExpected("") }) { Text("Clear") }
                    }
                }
            }

            // ---- run / cancel ----
            if (vm.busy) {
                OutlinedButton(onClick = vm::cancel) { Text("Cancel") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::compute) {
                        Text(if (vm.mode == InputMode.Folder) "Hash folder" else "Compute")
                    }
                    if (vm.results.isNotEmpty() || vm.folderItems.isNotEmpty()) {
                        OutlinedButton(onClick = vm::clearResults) { Text("Clear results") }
                    }
                }
            }
            vm.progress?.let { p ->
                if (p < 0f) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }

            vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            vm.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

            // ---- verdict and results ----
            val verdict = vm.matchedAlgorithm()
            if (verdict != null) {
                val ok = verdict.isNotEmpty()
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (ok) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (ok) "Match ($verdict)" else "Does not match",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (!ok) {
                            Text(
                                "Check that the right algorithm is selected for this hash.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            vm.results.forEach { r ->
                ResultCard(
                    result = r,
                    weak = r.algorithm in vm.weakAlgorithms,
                    matched = vm.expected.isNotBlank() && NativeBridge.compare(vm.expected, r.hex),
                    onCopy = { clipboard.setText(AnnotatedString(r.hex)) },
                )
            }

            if (vm.folderItems.isNotEmpty()) {
                Text(
                    "${vm.folderAlgorithm ?: ""} · ${vm.folderItems.size} files",
                    style = MaterialTheme.typography.titleSmall,
                )
                vm.folderItems.take(MAX_FOLDER_ROWS).forEach { FolderRow(it) }
                if (vm.folderItems.size > MAX_FOLDER_ROWS) {
                    Text(
                        "… and ${vm.folderItems.size - MAX_FOLDER_ROWS} more. All of them are in the copied list.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!vm.busy) {
                    Button(onClick = { clipboard.setText(AnnotatedString(vm.folderChecksumFile())) }) {
                        Text("Copy checksum list")
                    }
                }
            }

            Text(
                "Hashing runs on this device in Rust ${NativeBridge.version()}. " +
                    "Your files and text never leave it.",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun PickerRow(label: String, button: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = onClick) { Text(button) }
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ResultCard(result: HashResult, weak: Boolean, matched: Boolean, onCopy: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (matched) "${result.algorithm} · match" else result.algorithm,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCopy) { Text("Copy") }
            }
            SelectionContainer {
                Text(
                    result.hex,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (weak) {
                Text(
                    "Catches accidental corruption, not deliberate tampering.",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun FolderRow(item: FolderItem) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(item.path, style = MaterialTheme.typography.bodyMedium)
        if (item.hex != null) {
            Text(
                item.hex,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
            )
        } else {
            Text(
                "Could not read: ${item.error ?: "unknown error"}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private fun formatSize(bytes: Long): String {
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}

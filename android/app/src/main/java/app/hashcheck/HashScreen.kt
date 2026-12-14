package app.hashcheck

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

/** Folder results beyond this many are not drawn (they are still in the copied checksum list). */
private const val MAX_FOLDER_ROWS = 200

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HashScreen(vm: HashViewModel = viewModel()) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    fun copy(label: String, value: String) {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value)))
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar("Copied")
        }
    }

    fun pasteExpected() {
        scope.launch {
            val clip = clipboard.getClipEntry()?.clipData
            val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
            if (!text.isNullOrBlank()) vm.updateExpected(text.trim())
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onFilePicked(uri)
    }
    val pickChecksum = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onChecksumFilePicked(uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Hash Checker") }, actions = { AppMenu() }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PrimaryTabRow(selectedTabIndex = vm.mode.ordinal) {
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
            Text("Algorithms", style = MaterialTheme.typography.titleSmall)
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
                    TextButton(onClick = { pasteExpected() }) {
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
                OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            } else {
                Button(onClick = vm::compute, modifier = Modifier.fillMaxWidth()) {
                    Text(if (vm.mode == InputMode.Folder) "Hash folder" else "Compute")
                }
                if (vm.results.isNotEmpty() || vm.folderItems.isNotEmpty()) {
                    OutlinedButton(onClick = vm::clearResults, modifier = Modifier.fillMaxWidth()) {
                        Text("Clear results")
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
            if (verdict != null) VerdictCard(ok = verdict.isNotEmpty(), algorithm = verdict)

            vm.results.forEach { r ->
                ResultCard(
                    result = r,
                    weak = r.algorithm in vm.weakAlgorithms,
                    matched = vm.expected.isNotBlank() && NativeBridge.compare(vm.expected, r.hex),
                    onCopy = { copy(r.algorithm, r.hex) },
                )
            }

            if (vm.folderItems.isNotEmpty()) {
                Text(
                    "${vm.folderAlgorithm ?: ""} · ${vm.folderItems.size} files",
                    style = MaterialTheme.typography.titleSmall,
                )
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    vm.folderItems.take(MAX_FOLDER_ROWS).forEachIndexed { index, item ->
                        if (index > 0) HorizontalDivider()
                        FolderRow(item)
                    }
                }
                if (vm.folderItems.size > MAX_FOLDER_ROWS) {
                    Text(
                        "… and ${vm.folderItems.size - MAX_FOLDER_ROWS} more. All of them are in the copied list.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!vm.busy) {
                    Button(onClick = { copy("Checksums", vm.folderChecksumFile()) }) {
                        Text("Copy checksum list")
                    }
                }
            }

            Text(
                "Hashing runs on this device in Rust ${NativeBridge.version()}. " +
                    "Your files and text never leave it.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun VerdictCard(ok: Boolean, algorithm: String) {
    val container = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
    val content = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (ok) "Match ($algorithm)" else "Does not match",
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
}

@Composable
private fun PickerRow(label: String, button: String, onClick: () -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onClick) { Text(button) }
        }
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
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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

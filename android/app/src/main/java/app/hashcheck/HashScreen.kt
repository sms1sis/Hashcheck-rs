package app.hashcheck

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

/** Folder results beyond this many are not drawn (they are still in the copied checksum list). */
private const val MAX_FOLDER_ROWS = 200

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HashScreen(vm: HashViewModel = viewModel()) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val scrollState = rememberScrollState()
    val resultsRequester = remember { BringIntoViewRequester() }
    var showAllAlgorithms by rememberSaveable { mutableStateOf(false) }

    // Scroll straight to the verdict / results whenever a run completes.
    LaunchedEffect(vm.completionId) {
        if (vm.completionId > 0) {
            resultsRequester.bringIntoView()
        }
    }

    fun copy(label: String, value: String) {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, value)))
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar("Copied")
        }
    }

    fun share(label: String, value: String) {
        shareText(context, label, value)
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

    val visibleAlgorithms = remember(showAllAlgorithms, vm.selected, vm.algorithmNames) {
        if (showAllAlgorithms) {
            vm.algorithmNames
        } else {
            val base = vm.commonAlgorithms.toMutableList()
            // Always show any selected uncommon algorithm (e.g. from auto-detect).
            vm.algorithmNames.forEach { name ->
                if (name in vm.selected && name !in base) base.add(name)
            }
            base
        }
    }

    val filteredFolderItems = remember(vm.folderItems.size, vm.folderQuery) {
        val q = vm.folderQuery.trim()
        if (q.isEmpty()) vm.folderItems.toList()
        else vm.folderItems.filter { it.path.contains(q, ignoreCase = true) }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Hash Checker") }, actions = { AppMenu() }) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            ActionBar(
                vm = vm,
                onCompute = { vm.compute() },
                onCancel = vm::cancel,
                onClear = vm::clearResults,
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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

            // ---- algorithms (compact by default) ----
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Algorithms (${vm.selected.size})",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (showAllAlgorithms && vm.mode != InputMode.Folder) {
                        TextButton(onClick = vm::selectAllAlgorithms, enabled = !vm.busy) {
                            Text("All")
                        }
                        TextButton(onClick = vm::resetAlgorithms, enabled = !vm.busy) {
                            Text("Reset")
                        }
                    }
                    TextButton(onClick = { showAllAlgorithms = !showAllAlgorithms }) {
                        Text(if (showAllAlgorithms) "Less" else "All (${vm.algorithmNames.size})")
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = if (showAllAlgorithms) {
                                Icons.Filled.KeyboardArrowUp
                            } else {
                                Icons.Filled.KeyboardArrowDown
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    visibleAlgorithms.forEach { name ->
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- expected hash ----
            if (vm.mode != InputMode.Folder) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    OutlinedTextField(
                        value = vm.expected,
                        onValueChange = vm::updateExpected,
                        label = { Text("Expected hash (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { pasteExpected() }) { Text("Paste") }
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
            }

            // ---- results anchor for auto-scroll ----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(resultsRequester),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                vm.error?.let {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Text(it, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                vm.message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // ---- verdict ----
                val verdict = vm.matchedAlgorithm
                AnimatedVisibility(visible = verdict != null) {
                    if (verdict != null) VerdictCard(ok = verdict.isNotEmpty(), algorithm = verdict)
                }

                // ---- results header (timing + case toggle) ----
                if (vm.results.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Results", style = MaterialTheme.typography.titleSmall)
                            formatSummary(vm.elapsedMs, vm.speedBytesPerSec)?.let { summary ->
                                Text(
                                    summary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        FilterChip(
                            selected = vm.uppercase,
                            onClick = vm::toggleUppercase,
                            label = { Text(if (vm.uppercase) "HEX: A-F" else "hex: a-f") },
                        )
                    }

                    vm.results.forEach { r ->
                        val displayed = vm.displayHex(r.hex)
                        ResultCard(
                            algorithm = r.algorithm,
                            hex = displayed,
                            weak = r.algorithm in vm.weakAlgorithms,
                            matched = r.algorithm in vm.matchedAlgorithms,
                            onCopy = { copy(r.algorithm, displayed) },
                            onShare = { share("${r.algorithm} hash", "${r.algorithm}: $displayed") },
                        )
                    }
                }

                // ---- folder results ----
                if (vm.folderItems.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val failNote = if (vm.folderFailedCount > 0) " · ${vm.folderFailedCount} failed" else ""
                            Text(
                                "${vm.folderAlgorithm ?: ""} · ${vm.folderItems.size} files$failNote",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            formatSummary(vm.elapsedMs, null)?.let { summary ->
                                Text(
                                    summary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        FilterChip(
                            selected = vm.uppercase,
                            onClick = vm::toggleUppercase,
                            label = { Text(if (vm.uppercase) "A-F" else "a-f") },
                        )
                    }

                    if (vm.folderItems.size > 10) {
                        OutlinedTextField(
                            value = vm.folderQuery,
                            onValueChange = vm::updateFolderQuery,
                            label = { Text("Filter files") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (vm.folderQuery.isNotEmpty()) {
                                    IconButton(onClick = { vm.updateFolderQuery("") }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "Clear filter")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        filteredFolderItems.take(MAX_FOLDER_ROWS).forEachIndexed { index, item ->
                            if (index > 0) HorizontalDivider()
                            FolderRow(item, vm::displayHex)
                        }
                    }
                    if (filteredFolderItems.isEmpty() && vm.folderQuery.isNotBlank()) {
                        Text(
                            "No files match \"${vm.folderQuery}\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (filteredFolderItems.size > MAX_FOLDER_ROWS) {
                        Text(
                            "… and ${filteredFolderItems.size - MAX_FOLDER_ROWS} more. All of them are in the copied/shared list.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!vm.busy) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { copy("Checksums", vm.folderChecksumFile()) }) {
                                Text("Copy checksum list")
                            }
                            OutlinedButton(onClick = { share("Checksums", vm.folderChecksumFile()) }) {
                                Icon(
                                    Icons.Filled.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Share")
                            }
                        }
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

/**
 * Sticky bottom bar keeping the Compute/Cancel button and live progress bar
 * visible on screen at all times, regardless of scroll position.
 */
@Composable
private fun ActionBar(
    vm: HashViewModel,
    onCompute: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            val p = vm.progress
            if (p != null) {
                if (p < 0f) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (p != null) {
                    val statusText = when (vm.mode) {
                        InputMode.File -> buildFileProgressText(
                            progress = p,
                            read = vm.bytesRead,
                            total = vm.fileSize,
                            speed = vm.speedBytesPerSec,
                        )
                        InputMode.Folder -> if (vm.folderTotal > 0) {
                            "${vm.folderDone} / ${vm.folderTotal} files · ${(p.coerceIn(0f, 1f) * 100).toInt()}%"
                        } else {
                            "Scanning folder…"
                        }
                        InputMode.Text -> "Computing…"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            statusText,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = onCancel) { Text("Cancel") }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onCompute,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (vm.mode == InputMode.Folder) "Hash folder" else "Compute")
                        }
                        if (vm.results.isNotEmpty() || vm.folderItems.isNotEmpty()) {
                            OutlinedButton(onClick = onClear) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }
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
private fun ResultCard(
    algorithm: String,
    hex: String,
    weak: Boolean,
    matched: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (matched) "$algorithm · match" else algorithm,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (matched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onShare, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = "Share $algorithm hash",
                        modifier = Modifier.size(18.dp),
                    )
                }
                TextButton(onClick = onCopy) { Text("Copy") }
            }
            SelectionContainer {
                Text(
                    hex,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (weak) {
                Text(
                    "Catches accidental corruption, not deliberate tampering.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FolderRow(item: FolderItem, formatHex: (String) -> String) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(item.path, style = MaterialTheme.typography.bodyMedium)
        if (item.hex != null) {
            Text(
                formatHex(item.hex),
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

private fun shareText(context: Context, title: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, title))
}

private fun buildFileProgressText(
    progress: Float,
    read: Long,
    total: Long?,
    speed: Double?,
): String {
    val parts = ArrayList<String>(4)
    if (progress >= 0f) {
        parts.add("${(progress * 100).toInt()}%")
    }
    if (total != null && total > 0L) {
        parts.add("${formatSize(read)} / ${formatSize(total)}")
    } else if (read > 0L) {
        parts.add(formatSize(read))
    }
    if (speed != null && speed > 0.0) {
        parts.add("${formatSize(speed.toLong())}/s")
        if (total != null && total > read) {
            val etaSec = ((total - read) / speed).toLong().coerceAtLeast(1L)
            parts.add(formatEta(etaSec))
        }
    }
    return if (parts.isEmpty()) "Starting…" else parts.joinToString(" · ")
}

private fun formatEta(seconds: Long): String = when {
    seconds < 60 -> "~${seconds}s left"
    seconds < 3600 -> "~${seconds / 60}m ${seconds % 60}s left"
    else -> "~${seconds / 3600}h ${(seconds % 3600) / 60}m left"
}

private fun formatSummary(elapsedMs: Long?, speedBytesPerSec: Double?): String? {
    if (elapsedMs == null) return null
    val time = if (elapsedMs < 1000L) "$elapsedMs ms" else String.format(java.util.Locale.US, "%.2f s", elapsedMs / 1000.0)
    return if (speedBytesPerSec != null && speedBytesPerSec > 0.0) {
        "$time · ${formatSize(speedBytesPerSec.toLong())}/s"
    } else {
        time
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

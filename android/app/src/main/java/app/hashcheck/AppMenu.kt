package app.hashcheck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val AUTHOR = "sms1sis"
private const val SOURCE_URL = "https://github.com/sms1sis/Hashcheck-rs"

private enum class MenuDialog { None, About, Update }

/** The ⋮ menu in the title row: update check and app information. */
@Composable
fun AppMenu() {
    val context = LocalContext.current
    val version = remember {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }
    var expanded by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf(MenuDialog.None) }

    Box {
        TextButton(
            onClick = { expanded = true },
            modifier = Modifier.semantics { contentDescription = "App menu" },
        ) {
            Text("⋮", style = MaterialTheme.typography.headlineSmall)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Check for updates") },
                onClick = {
                    expanded = false
                    dialog = MenuDialog.Update
                },
            )
            DropdownMenuItem(
                text = { Text("About") },
                onClick = {
                    expanded = false
                    dialog = MenuDialog.About
                },
            )
        }
    }

    when (dialog) {
        MenuDialog.None -> Unit
        MenuDialog.About -> AboutDialog(version) { dialog = MenuDialog.None }
        MenuDialog.Update -> UpdateDialog(version) { dialog = MenuDialog.None }
    }
}

@Composable
private fun AboutDialog(version: String, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hash Checker RS") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Version $version")
                Text("Rust core ${NativeBridge.version()}")
                Text("Author: $AUTHOR")
                Text("License: GPL-3.0-or-later")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = { runCatching { uriHandler.openUri(SOURCE_URL) } }) {
                Text("Source code")
            }
        },
    )
}

@Composable
private fun UpdateDialog(version: String, onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    var result by remember { mutableStateOf<UpdateResult?>(null) }
    LaunchedEffect(Unit) { result = checkForUpdate(version) }

    val current = result
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check for updates") },
        text = {
            Text(
                when (current) {
                    null -> "Checking GitHub…"
                    is UpdateResult.Available ->
                        "Version ${current.version} is available. You have $version."
                    UpdateResult.UpToDate -> "You are up to date ($version)."
                    is UpdateResult.Failed -> current.reason
                },
            )
        },
        confirmButton = {
            if (current is UpdateResult.Available) {
                TextButton(onClick = { runCatching { uriHandler.openUri(current.url) } }) {
                    Text("Download")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

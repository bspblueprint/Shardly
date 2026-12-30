package com.bspblueprint.swiftget.ui

import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.bspblueprint.swiftget.data.Brand

/** Shown after Shardly closed by itself, and again from About. */
@Composable
fun CrashDialog(report: String, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${Brand.NAME} closed by itself") },
        text = { Text("Running torrents are paused, so it doesn't close again right away. Share the report so the cause can be found. It says what kind of phone this is and where in the app it stopped.") },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                runCatching { context.startActivity(Intent.createChooser(send, "Share report")) }
                onClose()
            }) { Text("SHARE REPORT") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("CLOSE") } },
    )
}

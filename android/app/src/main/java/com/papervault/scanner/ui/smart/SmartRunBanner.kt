package com.papervault.scanner.ui.smart

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.papervault.scanner.PaperVaultApp
import com.papervault.scanner.smart.SmartAction
import com.papervault.scanner.smart.StepStatus
import com.papervault.scanner.ui.components.SoftCard
import com.papervault.scanner.ui.theme.Brand
import com.papervault.scanner.ui.theme.extra
import kotlinx.coroutines.launch

/** Floating card that shows smart actions as they run, with fixes for anything that needs attention. */
@Composable
fun SmartRunBanner(onOpenDocument: (Long) -> Unit, onSetup: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val hub = (context.applicationContext as PaperVaultApp).container.smart
    val run by hub.run.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    AnimatedVisibility(run != null, modifier, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        val r = run ?: return@AnimatedVisibility
        SoftCard(Modifier.statusBarsPadding().padding(12.dp).fillMaxWidth(), radius = 22.dp) {
            Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (r.finished) "Smart actions done" else "Running smart actions…",
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.extra.ink, modifier = Modifier.weight(1f),
                    )
                    if (r.anyProblem) IconButton(onClick = onSetup) { Icon(Icons.Default.Settings, "Smart action settings") }
                    IconButton(onClick = hub::dismiss) { Icon(Icons.Default.Close, "Dismiss") }
                }
                r.steps.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (s.status) {
                            StepStatus.RUNNING -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            StepStatus.DONE -> Icon(Icons.Default.CheckCircle, null, tint = Brand.Green, modifier = Modifier.size(20.dp))
                            StepStatus.WAITING -> Icon(Icons.Default.Schedule, null, tint = MaterialTheme.extra.inkSoft, modifier = Modifier.size(20.dp))
                            else -> Icon(Icons.Default.ErrorOutline, null, tint = if (s.status == StepStatus.FAILED) MaterialTheme.colorScheme.error else Brand.Orange, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(s.action.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.extra.ink)
                            if (s.message.isNotBlank()) Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.extra.inkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        when {
                            s.openDocId != null -> TextButton(onClick = { onOpenDocument(s.openDocId) }) { Text("Open") }
                            s.url != null -> TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) } }) { Text("Open") }
                            s.status == StepStatus.NEEDS_SETUP && s.action == SmartAction.EMAIL -> TextButton(onClick = {
                                scope.launch { hub.emailIntent(r.docId)?.let { context.startActivity(Intent.createChooser(it, "Send with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                            }) { Text("Send now") }
                            s.status == StepStatus.NEEDS_SETUP -> TextButton(onClick = onSetup) { Text("Set up") }
                            s.status == StepStatus.FAILED && r.finished -> TextButton(onClick = { hub.retry(s.action) }) { Text("Retry") }
                        }
                    }
                }
            }
        }
    }
}

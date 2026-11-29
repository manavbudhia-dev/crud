package com.papervault.scanner.ui.smart

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.papervault.scanner.PaperVaultApp
import com.papervault.scanner.pdf.PdfUtils
import com.papervault.scanner.smart.IconSlot
import com.papervault.scanner.smart.IconStripFinder
import com.papervault.scanner.smart.MarkDetector
import com.papervault.scanner.smart.SmartAction
import com.papervault.scanner.smart.SmartHub
import com.papervault.scanner.smart.SmartProfile
import com.papervault.scanner.ui.scan.DocDetectorAndroid
import com.papervault.scanner.ui.scan.Quad
import com.papervault.scanner.ui.scan.ScanProcessing
import com.papervault.scanner.ui.theme.Brand
import com.papervault.scanner.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private val defaultOrder = listOf(SmartAction.EMAIL, SmartAction.TODOIST, SmartAction.IMPORTANT, SmartAction.NOTE, SmartAction.NOTION, SmartAction.VAULT)

/**
 * Teach PaperVault any notebook: photograph one *blank* page, the app flattens it, finds the icon
 * row and measures each icon's printed ink (the baseline), then you assign an action per icon.
 */
@Composable
fun CalibrateScreen(onBack: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val store = (context.applicationContext as PaperVaultApp).container.smart.settings
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<Bitmap?>(null) }
    var slots by remember { mutableStateOf<List<IconSlot>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableIntStateOf(-1) }
    var name by remember { mutableStateOf("My notebook") }

    fun analyse(uri: Uri) = scope.launch {
        busy = true; error = null
        val result = withContext(Dispatchers.Default) {
            val raw = PdfUtils.decodeScaled(context, uri, 2000) ?: return@withContext null
            val quad = DocDetectorAndroid.detect(raw) ?: Quad.FULL
            val flat = ScanProcessing.warp(raw, quad).also { raw.recycle() }
            val (luma, w, h) = SmartHub.luma(flat)
            val rects = IconStripFinder.find(luma, w, h)
            val readings = MarkDetector.read(luma, w, h, rects.map { IconSlot(it, SmartAction.NONE) })
            flat to rects.mapIndexed { i, r -> IconSlot(r, defaultOrder.getOrElse(i) { SmartAction.NONE }, readings[i].ink) }
        }
        busy = false
        if (result == null) { error = "Couldn't read that image"; return@launch }
        page = result.first; slots = result.second
        if (slots.isEmpty()) error = "No icon row found. Photograph the whole blank page in good light, with the icons clearly visible."
    }

    val photoFile = remember { File(File(context.cacheDir, "share").apply { mkdirs() }, "calibrate.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) analyse(photoUri) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::analyse) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.extra.background).statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Use my notebook", style = MaterialTheme.typography.titleLarge)
        }
        Text(
            "Take a photo of a blank page (no icons marked). PaperVault finds the icon boxes; tap a box to choose what it does.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.extra.inkSoft, modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { takePhoto.launch(photoUri) }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("Take photo") }
            OutlinedButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f), shape = RoundedCornerShape(50)) { Text("From gallery") }
        }
        if (busy) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp)) }

        page?.let { bmp ->
            Box(Modifier.padding(16.dp).fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height)) {
                Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize().pointerInput(slots) {
                    detectTapGestures { o ->
                        val x = o.x / size.width; val y = o.y / size.height
                        editing = slots.indexOfFirst { it.rect.contains(x, y) }
                    }
                }) {
                    slots.forEach { s ->
                        val r = s.rect
                        drawRect(if (s.action == SmartAction.NONE) Brand.Badge else Brand.Blue, Offset(r.left * size.width, r.top * size.height),
                            Size(r.width * size.width, r.height * size.height), style = Stroke(3.dp.toPx()))
                    }
                }
            }
            if (slots.isNotEmpty()) {
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text("Found ${slots.size} icons (left to right)", style = MaterialTheme.typography.titleSmall)
                    slots.forEachIndexed { i, s ->
                        ActionPicker("Icon ${i + 1}", s.action) { a -> slots = slots.mapIndexed { j, x -> if (j == i) x.copy(action = a) else x } }
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("Layout name") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    Button(
                        onClick = { store.saveProfile(SmartProfile(UUID.randomUUID().toString(), name.ifBlank { "My notebook" }, slots)); onSaved() },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp), shape = RoundedCornerShape(50),
                    ) { Text("Save layout") }
                }
            }
        }
    }

    if (editing >= 0 && editing < slots.size) {
        AlertDialog(
            onDismissRequest = { editing = -1 },
            title = { Text("Icon ${editing + 1} does…") },
            text = {
                Column {
                    SmartAction.entries.forEach { a ->
                        TextButton(onClick = { slots = slots.mapIndexed { j, x -> if (j == editing) x.copy(action = a) else x }; editing = -1 }) {
                            Text(a.label, Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editing = -1 }) { Text("Close") } },
        )
    }
}

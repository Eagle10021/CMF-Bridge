package io.github.eagle10021.facesender

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startForegroundService(Intent(this, ReceiverService::class.java))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        if (Store.authkey.isBlank()) {
            intent?.getStringExtra("address")?.let { Store.address = it }
            intent?.getStringExtra("authkey")?.let { Store.authkey = it }
        }
        enableEdgeToEdge()
        permissions.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS))
        setContent { Theme { App() } }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Theme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

private sealed interface Page {
    data object Gallery : Page
    data class Detail(val path: String) : Page
    data object Settings : Page
}

@Composable
private fun App() {
    var page by remember { mutableStateOf<Page>(if (Store.authkey.isBlank()) Page.Settings else Page.Gallery) }
    val inbox by Store.inbox.collectAsState()
    val job by Store.job.collectAsState()
    BackHandler(page != Page.Gallery) { page = Page.Gallery }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AnimatedContent(page, label = "page", transitionSpec = {
            (fadeIn() + scaleIn(initialScale = 0.94f)) togetherWith fadeOut()
        }) { p ->
            when (p) {
                Page.Gallery -> GalleryPage(inbox, onOpen = { page = Page.Detail(it.file.path) }, onSettings = { page = Page.Settings })
                is Page.Detail -> inbox.firstOrNull { it.file.path == p.path }?.let { face ->
                    DetailPage(face, job, onBack = { page = Page.Gallery })
                } ?: LaunchedEffect(Unit) { page = Page.Gallery }
                Page.Settings -> SettingsPage(onBack = { page = Page.Gallery })
            }
        }
        JobBar(job, Modifier.align(Alignment.BottomCenter))
    }
}

/* ---------------- gallery ---------------- */

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GalleryPage(inbox: List<Face>, onOpen: (Face) -> Unit, onSettings: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Faces") },
                subtitle = { Text(if (inbox.isEmpty()) "Nothing here yet" else "${inbox.size} from Face Studio") },
                actions = { FilledTonalButton(onClick = onSettings, modifier = Modifier.padding(end = 8.dp)) { Text("Settings") } },
                scrollBehavior = scroll,
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { ReadyChip(onSettings) }
            item(span = { GridItemSpan(maxLineSpan) }) { OnWatchRow() }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("From Face Studio", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
            }
            if (inbox.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyState() }
            items(inbox, key = { it.file.path }) { FaceTile(it) { onOpen(it) } }
        }
    }
}

@Composable
private fun ReadyChip(onClick: () -> Unit) {
    Row(Modifier.padding(bottom = 4.dp)) {
        AssistChip(onClick = onClick, label = { Text("Listening on port ${Store.PORT}") },
            leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)) })
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(140.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh))
        Text("No faces yet", style = MaterialTheme.typography.titleLarge)
        Text("Make one in Face Studio, then press Send to watch and choose Phone.",
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FaceTile(face: Face, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchPreview(face.preview, 132.dp)
            Text(face.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Badge(face.installedId != 0)
            Text(DateUtils.getRelativeTimeSpanString(face.received).toString(),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Badge(installed: Boolean) {
    val (text, bg, fg) = if (installed) Triple("Installed", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
    else Triple("New", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    Text(text, color = fg, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.clip(CircleShape).background(bg).padding(horizontal = 12.dp, vertical = 4.dp))
}

@Composable
private fun WatchPreview(bitmap: android.graphics.Bitmap?, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize())
        else Text("No preview", style = MaterialTheme.typography.labelSmall)
    }
}

/* ---------------- on the watch ---------------- */

@Composable
private fun readLabel(state: ReadState): String = when (state) {
    ReadState.Idle -> "Not read yet"
    ReadState.Reading -> "Reading from the watch…"
    is ReadState.Read -> "Read " + DateUtils.getRelativeTimeSpanString(state.at)
    is ReadState.Failed -> "Couldn't read: ${state.message}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OnWatchRow() {
    val faces by WatchFaces.faces.collectAsState()
    val state by WatchFaces.state.collectAsState()
    var open by remember { mutableStateOf<WatchFace?>(null) }
    Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("On your watch", style = MaterialTheme.typography.titleMedium)
                    Text(readLabel(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onClick = { WatchFaces.refresh() }, enabled = state != ReadState.Reading) {
                    Text(if (state == ReadState.Reading) "Reading…" else "Refresh")
                }
            }
            if (faces.isEmpty()) Text("Tap Refresh to see the faces on your watch.", Modifier.padding(horizontal = 18.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowItems(faces, key = { it.id }) { f ->
                    Column(Modifier.width(92.dp).clip(RoundedCornerShape(20.dp)).clickable { open = f }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FacePlaceholder(f, 84.dp)
                        Text(f.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    open?.let { f ->
        ModalBottomSheet(onDismissRequest = { open = null }) {
            Column(Modifier.fillMaxWidth().padding(24.dp).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FacePlaceholder(f, 200.dp)
                Text(f.name, style = MaterialTheme.typography.headlineSmall)
                Text(listOf(f.group, "id ${f.id}").filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (f.ours) "You added this face. The watch keeps it out of its own list, so this phone remembers it."
                     else "A CMF face. Pick it as the face to replace when you install one of yours.",
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun FacePlaceholder(f: WatchFace, size: Dp) {
    if (f.preview != null) WatchPreview(f.preview, size)
    else Box(Modifier.size(size).clip(CircleShape).background(
        if (f.ours) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center) {
        Text(f.name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString(""),
            style = if (size > 120.dp) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge,
            color = if (f.ours) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotPicker(selected: Int, onSelect: (Int) -> Unit) {
    val faces by WatchFaces.faces.collectAsState()
    val state by WatchFaces.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val current = faces.firstOrNull { it.id == selected }
    Surface(onClick = { open = true }, shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (current != null) FacePlaceholder(current, 56.dp)
            else Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Text(if (selected == 0) "+" else "#", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f)) {
                Text("Replaces", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(current?.name ?: if (selected == 0) "A free slot" else "Face id $selected", style = MaterialTheme.typography.titleMedium)
            }
            Text("Change", color = MaterialTheme.colorScheme.primary)
        }
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }) {
        var manual by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Choose the face to replace", style = MaterialTheme.typography.titleLarge)
                    Text(readLabel(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { WatchFaces.refresh() }, enabled = state != ReadState.Reading) { Text("Refresh") }
            }
            LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.heightIn(max = 420.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    PickCell("Free slot", null, selected == 0, { onSelect(0); open = false }) {
                        Box(Modifier.size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Text("+", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                }
                items(faces, key = { it.id }) { f ->
                    PickCell(f.name, f.group.takeIf { it.isNotBlank() }, f.id == selected, { onSelect(f.id); open = false }) { FacePlaceholder(f, 72.dp) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(manual, { manual = it.filter(Char::isDigit) }, label = { Text("Or type a face id") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f), shape = RoundedCornerShape(20.dp))
                FilledTonalButton(onClick = { manual.toIntOrNull()?.let { onSelect(it); open = false } }, enabled = manual.isNotEmpty()) { Text("Use") }
            }
        }
    }
}

@Composable
private fun PickCell(name: String, sub: String?, chosen: Boolean, onClick: () -> Unit, art: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp),
        color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(10.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            art()
            Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/* ---------------- detail ---------------- */

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DetailPage(face: Face, job: Job, onBack: () -> Unit) {
    var aod by remember { mutableStateOf(false) }
    var slot by remember(face) { mutableStateOf((if (face.installedId != 0) face.installedId else face.oldId).toString()) }
    val faces by WatchFaces.faces.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val busy = job is Job.Running
    Scaffold(topBar = {
        TopAppBar(title = { Text(face.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 120.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Spacer(Modifier.height(4.dp))
            Box(Modifier.size(300.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(10.dp)) {
                AnimatedContent(aod, label = "screen") { showAod ->
                    WatchPreview(if (showAod) face.aodPreview else face.preview, 280.dp)
                }
            }
            if (face.aodPreview != null) {
                SingleChoiceSegmentedButtonRow {
                    SegmentedButton(!aod, { aod = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Main") }
                    SegmentedButton(aod, { aod = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Always-on") }
                }
            }
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Info("Status", when {
                        face.installedId != 0 -> "On your watch"
                        WatchFaces.faces.value.any { it.id in Protocol.dialIds(face.name) } -> "On your watch"
                        else -> "Not installed yet"
                    })
                    Info("Received", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(face.received)))
                    Info("Size", "${face.file.length() / 1024} KB")
                    Info("Always-on screen", if (face.aodPreview != null) "Included" else "None")
                }
            }
            SlotPicker(slot.toIntOrNull() ?: 0) { slot = it.toString() }
            Button(onClick = { confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(64.dp),
                shapes = ButtonDefaults.shapes()) {
                Text(if (face.installedId != 0) "Reinstall on watch" else "Install on watch", style = MaterialTheme.typography.titleMedium)
            }
            TextButton(onClick = { remove = true }, enabled = !busy) { Text("Remove from phone") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Install “${face.name}”?") },
        text = { Text((slot.toIntOrNull() ?: 0).let { id -> if (id > 0) "This replaces “${faces.firstOrNull { it.id == id }?.name ?: "face $id"}” on the watch. Keep the watch close." else "This uses a free slot on the watch." }) },
        confirmButton = { Button(onClick = { confirm = false; Store.install(face, slot.toIntOrNull() ?: 0) }) { Text("Install") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    if (remove) AlertDialog(onDismissRequest = { remove = false },
        title = { Text("Remove “${face.name}” from this phone?") },
        text = { Text("The watch keeps it if it's installed. Face Studio still has the project.") },
        confirmButton = { Button(onClick = { remove = false; Store.delete(face); onBack() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text("Cancel") } })
}

@Composable
private fun Info(label: String, value: String) {
    Row { Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, fontWeight = FontWeight.Medium) }
}

/* ---------------- progress bar ---------------- */

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun JobBar(job: Job, modifier: Modifier) {
    AnimatedVisibility(job !is Job.Idle, modifier = modifier.navigationBarsPadding().padding(16.dp),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val color = when (job) {
            is Job.Failed -> MaterialTheme.colorScheme.errorContainer
            is Job.Done -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.primaryContainer
        }
        Surface(shape = RoundedCornerShape(28.dp), color = color, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (job) {
                    is Job.Running -> {
                        Text("${job.step} “${job.face}”", style = MaterialTheme.typography.titleSmall)
                        if (job.progress > 0f) LinearWavyProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
                        else LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("${(job.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    }
                    is Job.Done -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("“${job.face}” is on the watch. Long-press the watch face to pick it.", Modifier.weight(1f))
                        TextButton(onClick = { Store.clearJob() }) { Text("OK") }
                    }
                    is Job.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Couldn't install “${job.face}”: ${job.message}", Modifier.weight(1f))
                        TextButton(onClick = { Store.clearJob() }) { Text("OK") }
                    }
                    Job.Idle -> {}
                }
            }
        }
    }
}

/* ---------------- settings ---------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var address by remember { mutableStateOf(Store.address) }
    var key by remember { mutableStateOf(Store.authkey) }
    var auto by remember { mutableStateOf(Store.autoInstall) }
    val log by Store.log.collectAsState()
    val save = { Store.address = address; Store.authkey = key; Store.autoInstall = auto; onBack() }
    BackHandler { save() }
    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = { TextButton(onClick = save) { Text("Done") } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Section("Watch") {
                OutlinedTextField(address, { address = it }, label = { Text("Bluetooth address") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp))
                OutlinedTextField(key, { key = it }, label = { Text("Watch key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp), supportingText = { Text("32 hex characters from pairing. Private.") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Install automatically")
                        Text("New faces go straight to the watch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(auto, { auto = it })
                }
            }
            Section("Face Studio connection") {
                Text("Address: http://lynx:${Store.PORT} (this phone's Tailscale name)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Store.token, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = {
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("token", Store.token))
                    }) { Text("Copy token") }
                }
            }
            if (log.isNotEmpty()) Section("Activity") {
                Text(log.takeLast(15).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

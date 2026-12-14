package com.mtgpackodds

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.mtgpackodds.glasses.GlassesCameraSource
import com.mtgpackodds.glasses.GlassesViewModel
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Break Watch: watch a box being opened — with the phone camera or the
 * Meta glasses — and the app calls the odds as hits land.
 *
 * Flow: capture a still of the pulled card -> ML Kit OCR reads the name
 * and set/number line -> Scryfall resolves the exact printing -> the
 * printing's treatment (showcase, borderless, extended art, fracture,
 * Japanese, Special Guests...) is matched against the tracker's
 * categories -> one tap confirms the hit -> the box state updates and
 * the new "next pack" odds are spoken through the glasses/phone.
 *
 * A photo cannot prove foil vs non-foil (and mana foil looks like its
 * borderless base), so the confirm step always shows the plausible
 * categories rather than guessing silently.
 */

private enum class WatchSource { PHONE, GLASSES }

private data class Candidate(
    val print: CardPrint?,
    val ocrName: String?,
    val suggestions: List<String>,
    val note: String?
)

/** Companion set codes whose cards appear in a tracked set's boosters. */
private fun familyCodes(set: OddsSet): Set<String> {
    val codes = mutableSetOf(set.setCode.lowercase(), "spg")
    when (set.setCode.uppercase()) {
        "FRA" -> codes.add("frc")
        "TRK" -> { codes.add("trc"); codes.add("sds") }
        "FDN" -> codes.add("j25")
    }
    return codes
}

private fun stripFinish(label: String): String {
    var s = label.lowercase()
    s = s.replace(Regex("\\([^)]*\\)"), " ")
    for (w in listOf("traditional foil", "surge foil", "non-foil", "nonfoil", "foil")) {
        s = s.replace(w, " ")
    }
    return s.replace(Regex("\\s+"), " ").trim()
}

/**
 * Ranks the tracker categories a resolved printing most likely belongs
 * to. Treatment signals come first (they define the chase categories);
 * rarity matches are the fallback.
 */
private fun classify(print: CardPrint, labels: List<String>): List<String> {
    val lower = labels.map { it to it.lowercase() }
    val picked = mutableListOf<String>()
    fun addMatching(pred: (String) -> Boolean) {
        for ((orig, low) in lower) {
            if (pred(low) && orig !in picked) picked.add(orig)
        }
    }
    val fx = print.frameEffects
    if (print.lang == "ja" || fx.contains("shatteredglass")) {
        addMatching { it.contains("fracture") }
        addMatching { it.contains("japan") }
    }
    if (print.setCode.equals("spg", ignoreCase = true)) {
        addMatching { it.contains("special guests") }
    }
    if (fx.contains("showcase")) addMatching { it.contains("showcase") }
    if (print.borderColor == "borderless") {
        addMatching { it.contains("borderless") }
        // Mana foil is a borderless printing with a foil overlay — a
        // photo cannot tell it from the regular borderless foil.
        addMatching { it.contains("mana foil") }
    }
    if (fx.contains("extendedart")) addMatching { it.contains("extended") }
    if (picked.isEmpty()) {
        val rarityWord = print.rarity.lowercase()
        addMatching { it.contains(rarityWord) }
    }
    // Add finish siblings of everything picked (same base category,
    // different finish) — the camera cannot see foil.
    val bases = picked.map { stripFinish(it) }.toSet()
    for ((orig, _) in lower) {
        if (orig !in picked && stripFinish(orig) in bases) picked.add(orig)
    }
    return picked.take(6)
}

private suspend fun resolvePrint(ocr: OcrResult, set: OddsSet): Pair<CardPrint?, String?> {
    val family = familyCodes(set)
    var note: String? = null
    if (ocr.setCode != null && ocr.collectorNumber != null) {
        val exact = ScryfallApi.bySetNumber(ocr.setCode, ocr.collectorNumber)
        if (exact != null) {
            val ocrName = ocr.name?.lowercase()
            val names = listOfNotNull(exact.name.lowercase(), exact.flavorName?.lowercase())
            if (ocrName != null && names.none { it.contains(ocrName.take(8)) || ocrName.contains(it.take(8)) }) {
                note = "Collector line read as ${ocr.setCode} ${ocr.collectorNumber}, " +
                    "but the name OCR saw was \"${ocr.name}\" — check the card before confirming."
            }
            return exact to note
        }
    }
    val name = ocr.name ?: return null to "No card name could be read from that photo."
    val fuzzy = ScryfallApi.byFuzzyName(name)
    if (fuzzy != null && fuzzy.setCode.lowercase() in family) return fuzzy to null
    val prints = ScryfallApi.printingsOf(name)
    val inFamily = prints.firstOrNull { it.setCode.lowercase() in family }
    if (inFamily != null) return inFamily to null
    if (fuzzy != null) {
        return fuzzy to "That printing is from ${fuzzy.setName}, not ${set.setName} — " +
            "confirm only if the break is really this set."
    }
    return null to "Could not resolve \"$name\" on Scryfall."
}

@Composable
fun BreakWatchScreen(
    sets: List<OddsSet>,
    glassesVm: GlassesViewModel,
    onEnsureGlassesReady: () -> Unit,
    onRegisterGlasses: () -> Unit,
    onUnregisterGlasses: () -> Unit,
    onRequestDatPermission: ((Boolean) -> Unit) -> Unit,
    initialSetCode: String?,
    initialPackType: String?,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glassesState by glassesVm.state.collectAsState()

    var setCode by remember { mutableStateOf(initialSetCode ?: "") }
    var packType by remember { mutableStateOf(initialPackType ?: "") }
    var opened by remember { mutableStateOf(0) }
    val hits = remember { mutableStateMapOf<String, Int>() }
    var restored by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(WatchSource.PHONE) }
    var processing by remember { mutableStateOf(false) }
    var candidate by remember { mutableStateOf<Candidate?>(null) }
    var showAllCategories by remember { mutableStateOf(false) }
    var manualName by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Point the camera at each hit as it is pulled.") }

    val set = sets.firstOrNull { it.setCode == setCode } ?: sets.firstOrNull()
    val pack = set?.packs?.firstOrNull { it.type == packType } ?: set?.packs?.firstOrNull()
    val packsPerBox = pack?.packsPerBox ?: 0
    val rows = remember(pack) { pack?.let { OddsMath.trackerRows(it) } ?: emptyList() }
    val labels = remember(rows) { rows.map { it.label } }

    fun persist() {
        val sc = set?.setCode ?: return
        val pt = pack?.type ?: return
        saveTracker(context, TrackerState(sc, pt, opened, hits.toMap()))
    }

    LaunchedEffect(sets) {
        if (!restored && sets.isNotEmpty()) {
            restored = true
            if (initialSetCode == null) {
                val saved = withContext(Dispatchers.IO) { loadTracker(context) }
                if (saved != null && sets.any { it.setCode == saved.setCode }) {
                    setCode = saved.setCode
                    packType = saved.packType
                    opened = saved.opened
                    hits.clear()
                    hits.putAll(saved.hits)
                }
            }
        }
    }

    LaunchedEffect(source) {
        if (source == WatchSource.GLASSES) onEnsureGlassesReady()
    }

    fun speakDue() {
        val p = pack ?: return
        val packsLeft = packsPerBox - opened
        if (packsLeft <= 0) {
            glassesVm.speak("That was the last pack of the box.")
            return
        }
        val due = rows.mapNotNull { row ->
            val cond = OddsMath.conditional(row, hits[row.key] ?: 0, opened, packsPerBox)
            val np = cond.nextPackProb
            if (np != null && np > 0.0 && cond.hitsRemaining > 0) row to np else null
        }.sortedByDescending { it.second }.take(3)
        if (due.isEmpty()) return
        val parts = due.joinToString(". ") { (row, np) ->
            "${row.label}: next pack ${OddsMath.pctOf(np)}"
        }
        glassesVm.speak("Updated odds. $parts.")
    }

    fun confirmHit(label: String) {
        hits[label] = (hits[label] ?: 0) + 1
        persist()
        candidate = null
        showAllCategories = false
        status = "Logged: $label"
        speakDue()
    }

    fun processBitmap(bitmap: Bitmap) {
        val s = set ?: return
        if (processing) return
        processing = true
        status = "Reading the card…"
        scope.launch {
            try {
                val ocr = CardOcr.readCard(bitmap)
                val (print, note) = resolvePrint(ocr, s)
                if (print == null) {
                    candidate = Candidate(null, ocr.name, emptyList(), note)
                    status = note ?: "Could not identify that card."
                } else {
                    val suggestions = classify(print, labels)
                    candidate = Candidate(print, ocr.name, suggestions, note)
                    status = "Saw ${print.name} — confirm its category."
                }
            } finally {
                processing = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Header2("Break Watch", set?.let { "${it.setName} · ${pack?.type ?: ""}" }, onBack)
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in sets) {
                        FilterChip(
                            selected = set?.setCode == s.setCode,
                            onClick = {
                                setCode = s.setCode
                                packType = ""
                                opened = 0
                                hits.clear()
                                candidate = null
                                persist()
                            },
                            label = { Text(s.setCode) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in set?.packs ?: emptyList()) {
                        FilterChip(
                            selected = pack?.type == p.type,
                            onClick = {
                                packType = p.type
                                opened = 0
                                hits.clear()
                                candidate = null
                                persist()
                            },
                            label = { Text(p.type) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Packs opened", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$opened of $packsPerBox · ${packsPerBox - opened} left",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (opened > 0) { opened--; persist() } }) {
                                Icon(Icons.Filled.Remove, contentDescription = "One fewer pack opened")
                            }
                            Text("$opened", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { if (opened < packsPerBox) { opened++; persist() } }) {
                                Icon(Icons.Filled.Add, contentDescription = "One more pack opened")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = source == WatchSource.PHONE,
                        onClick = { source = WatchSource.PHONE },
                        label = { Text("Phone camera") }
                    )
                    FilterChip(
                        selected = source == WatchSource.GLASSES,
                        onClick = { source = WatchSource.GLASSES },
                        label = { Text("Glasses") }
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (source == WatchSource.PHONE) {
                item {
                    PhoneCameraSection(
                        processing = processing,
                        onBitmap = { processBitmap(it) }
                    )
                }
            } else {
                item {
                    GlassesSection(
                        glassesVm = glassesVm,
                        registered = glassesState.isRegistered,
                        streamActive = glassesState.streamActive,
                        capturing = glassesState.capturing,
                        statusLabel = "Registration: ${glassesState.registrationLabel} · " +
                            "Session: ${glassesState.sessionLabel} · Stream: ${glassesState.streamLabel}",
                        message = glassesState.message,
                        processing = processing,
                        onRegister = onRegisterGlasses,
                        onUnregister = onUnregisterGlasses,
                        onStartCamera = {
                            glassesVm.startCameraFlow { cb -> onRequestDatPermission(cb) }
                        },
                        onStopCamera = { glassesVm.stopCamera() },
                        onCapture = {
                            scope.launch {
                                val bmp = GlassesCameraSource(glassesVm).capture()
                                if (bmp != null) processBitmap(bmp)
                            }
                        }
                    )
                }
            }

            item {
                Spacer(Modifier.height(10.dp))
                Text(status, style = MaterialTheme.typography.bodyMedium)
                glassesState.message?.let {
                    if (source == WatchSource.GLASSES) {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualName,
                        onValueChange = { manualName = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Or type the card name") },
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            val s = set
                            if (s != null && manualName.isNotBlank() && !processing) {
                                processing = true
                                scope.launch {
                                    try {
                                        val (print, note) = resolvePrint(
                                            OcrResult(manualName.trim(), null, null, emptyList()), s
                                        )
                                        candidate = if (print == null) {
                                            Candidate(null, manualName, emptyList(), note)
                                        } else {
                                            Candidate(print, manualName, classify(print, labels), note)
                                        }
                                        if (print != null) status = "Found ${print.name} — confirm its category."
                                    } finally {
                                        processing = false
                                    }
                                }
                            }
                        },
                        enabled = !processing
                    ) { Text("Look up") }
                }
            }

            candidate?.let { cand ->
                item {
                    Spacer(Modifier.height(10.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            val p = cand.print
                            if (p != null) {
                                Text(
                                    p.flavorName ?: p.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "${p.setName} · #${p.collectorNumber} · ${p.rarity}" +
                                        (if (p.lang != "en") " · ${p.lang.uppercase()}" else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (p.flavorName != null) {
                                    Text(
                                        "Universes Beyond name: ${p.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Text(
                                    cand.ocrName ?: "Unidentified card",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            cand.note?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            if (cand.suggestions.isNotEmpty()) {
                                Text("Log it as:", style = MaterialTheme.typography.titleSmall)
                                for (label in cand.suggestions) {
                                    Button(
                                        onClick = { confirmHit(label) },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                    ) { Text(label) }
                                }
                            }
                            if (!showAllCategories) {
                                OutlinedButton(
                                    onClick = { showAllCategories = true },
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                ) { Text("Choose another category…") }
                            } else {
                                for (label in labels) {
                                    if (label !in cand.suggestions) {
                                        OutlinedButton(
                                            onClick = { confirmHit(label) },
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                                        ) { Text(label) }
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { candidate = null; showAllCategories = false },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                            ) { Text("Not a hit — skip") }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(12.dp))
                Text("Due up next", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Collated-box model — assumes this box holds about its expected number of each hit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
            }
            items(rows.size) { i ->
                val row = rows[i]
                val seen = hits[row.key] ?: 0
                val cond = OddsMath.conditional(row, seen, opened, packsPerBox)
                val np = cond.nextPackProb
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        row.label + if (seen > 0) "  (×$seen pulled)" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        if (np != null) "${OddsMath.pctOf(np)} next · base ${OddsMath.pctOf(row.basePerPackProb)}" else "—",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            item {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { speakDue() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Speak the current odds") }
                Text(
                    "Glasses photos are snapshots (the DAT camera allows roughly 10 captures a minute), " +
                        "so tap Capture as each hit is shown. The phone camera can auto-capture every few seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun Header2(title: String, subtitle: String?, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun GlassesSection(
    glassesVm: GlassesViewModel,
    registered: Boolean,
    streamActive: Boolean,
    capturing: Boolean,
    statusLabel: String,
    message: String?,
    processing: Boolean,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onStartCamera: () -> Unit,
    onStopCamera: () -> Unit,
    onCapture: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(statusLabel, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!registered) {
                    Button(onClick = onRegister) { Text("Connect glasses") }
                } else {
                    OutlinedButton(onClick = onUnregister) { Text("Disconnect") }
                    if (!streamActive) {
                        Button(onClick = onStartCamera) { Text("Start camera") }
                    } else {
                        OutlinedButton(onClick = onStopCamera) { Text("Stop camera") }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onCapture,
                enabled = streamActive && !capturing && !processing,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (processing) "Identifying…" else if (capturing) "Capturing…" else "Capture the hit card")
            }
            Text(
                "Wear the glasses, look at the card as it is pulled, and tap Capture. " +
                    "The odds update here and are spoken through the glasses.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PhoneCameraSection(processing: Boolean, onBitmap: (Bitmap) -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    var autoWatch by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

    suspend fun captureOnce(): Bitmap? {
        val capture = imageCapture ?: return null
        val file = File(context.cacheDir, "break-${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        return suspendCancellableCoroutine { cont ->
            capture.takePicture(
                options,
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        val bmp = decodeUpright(file)
                        file.delete()
                        if (cont.isActive) cont.resume(bmp)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        file.delete()
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    LaunchedEffect(autoWatch, imageCapture) {
        if (autoWatch && imageCapture != null) {
            while (autoWatch) {
                captureOnce()?.let { onBitmap(it) }
                delay(6000)
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (!hasPermission) {
                Text("Camera permission not granted — the glasses mode still works.")
            } else {
                val lifecycleOwner = LocalLifecycleOwner.current
                val previewView = remember { PreviewView(context) }
                LaunchedEffect(previewView) {
                    val provider = withContext(Dispatchers.IO) {
                        ProcessCameraProvider.getInstance(context).get()
                    }
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .build()
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        capture
                    )
                    imageCapture = capture
                }
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxWidth().height(300.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Auto-watch (scan every ~6s)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = autoWatch, onCheckedChange = { autoWatch = it })
                }
                val captureScope = rememberCoroutineScope()
                Button(
                    onClick = {
                        captureScope.launch { captureOnce()?.let { onBitmap(it) } }
                    },
                    enabled = imageCapture != null && !processing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (processing) "Identifying…" else "Capture the hit card")
                }
            }
            Text(
                "Aim at the stream or the card as it is pulled, close enough that the name line is readable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Decodes a JPEG file and rotates it upright per its EXIF orientation. */
private fun decodeUpright(file: File): Bitmap? {
    val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

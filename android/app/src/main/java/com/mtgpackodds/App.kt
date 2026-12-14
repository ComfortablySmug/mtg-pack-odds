package com.mtgpackodds

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private sealed interface Screen {
    data object SetList : Screen
    data class SetDetail(val setCode: String) : Screen
    data class OutcomeDetail(
        val setCode: String,
        val packType: String,
        val slotName: String,
        val outcomeLabel: String
    ) : Screen
    data class Tracker(val setCode: String?, val packType: String?) : Screen
    data class BreakWatch(val setCode: String?, val packType: String?) : Screen
}

@Composable
fun PackOddsApp(
    glassesVm: com.mtgpackodds.glasses.GlassesViewModel,
    onEnsureGlassesReady: () -> Unit,
    onRegisterGlasses: () -> Unit,
    onUnregisterGlasses: () -> Unit,
    onRequestDatPermission: ((Boolean) -> Unit) -> Unit
) {
    val context = LocalContext.current
    var sets by remember { mutableStateOf<List<OddsSet>>(emptyList()) }
    var evBySet by remember { mutableStateOf<Map<String, EvSet>>(emptyMap()) }
    var screen by remember { mutableStateOf<Screen>(Screen.SetList) }

    LaunchedEffect(Unit) {
        sets = withContext(Dispatchers.IO) { OddsRepository.load(context) }
        evBySet = withContext(Dispatchers.IO) { EvRepository.load(context) }
    }

    fun setByCode(code: String?): OddsSet? = sets.firstOrNull { it.setCode == code }

    when (val s = screen) {
        is Screen.SetList -> SetListScreen(
            sets = sets,
            onOpenSet = { screen = Screen.SetDetail(it.setCode) },
            onOpenTracker = { screen = Screen.Tracker(null, null) },
            onOpenBreakWatch = { screen = Screen.BreakWatch(null, null) }
        )
        is Screen.SetDetail -> {
            val set = setByCode(s.setCode)
            if (set == null) {
                screen = Screen.SetList
            } else {
                SetDetailScreen(
                    set = set,
                    evSet = evBySet[set.setCode],
                    onBack = { screen = Screen.SetList },
                    onOpenOutcome = { pack, slot, outcome ->
                        screen = Screen.OutcomeDetail(set.setCode, pack.type, slot.name, outcome.label)
                    },
                    onOpenTracker = { pack ->
                        screen = Screen.Tracker(set.setCode, pack.type)
                    }
                )
            }
        }
        is Screen.OutcomeDetail -> {
            val set = setByCode(s.setCode)
            val pack = set?.packs?.firstOrNull { it.type == s.packType }
            val slot = pack?.slots?.firstOrNull { it.name == s.slotName }
            val outcome = slot?.outcomes?.firstOrNull { it.label == s.outcomeLabel }
            if (set == null || pack == null || slot == null || outcome == null) {
                screen = Screen.SetList
            } else {
                OutcomeDetailScreen(
                    set = set,
                    pack = pack,
                    slot = slot,
                    outcome = outcome,
                    onBack = { screen = Screen.SetDetail(set.setCode) },
                    onOpenTracker = { screen = Screen.Tracker(set.setCode, pack.type) }
                )
            }
        }
        is Screen.Tracker -> TrackerScreen(
            sets = sets,
            initialSetCode = s.setCode,
            initialPackType = s.packType,
            onBack = {
                screen = if (s.setCode != null) Screen.SetDetail(s.setCode) else Screen.SetList
            },
            onOpenBreakWatch = { sc, pt -> screen = Screen.BreakWatch(sc, pt) }
        )
        is Screen.BreakWatch -> BreakWatchScreen(
            sets = sets,
            glassesVm = glassesVm,
            onEnsureGlassesReady = onEnsureGlassesReady,
            onRegisterGlasses = onRegisterGlasses,
            onUnregisterGlasses = onUnregisterGlasses,
            onRequestDatPermission = onRequestDatPermission,
            initialSetCode = s.setCode,
            initialPackType = s.packType,
            onBack = {
                screen = if (s.setCode != null) Screen.Tracker(s.setCode, s.packType) else Screen.SetList
            }
        )
    }
}

@Composable
private fun Header(title: String, subtitle: String?, onBack: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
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
private fun SetListScreen(
    sets: List<OddsSet>,
    onOpenSet: (OddsSet) -> Unit,
    onOpenTracker: () -> Unit,
    onOpenBreakWatch: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(sets, query) {
        if (query.isBlank()) sets
        else sets.filter {
            it.setName.contains(query, ignoreCase = true) || it.setCode.contains(query, ignoreCase = true)
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Header("MTG Pack Odds", "Odds as published by Wizards of the Coast", null)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            placeholder = { Text("Search sets") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onOpenTracker,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        ) {
            Text("Live Box Tracker — odds that update as a box is opened")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onOpenBreakWatch,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        ) {
            Text("Break Watch — camera + glasses call the odds as hits land")
        }
        Spacer(Modifier.height(8.dp))
        if (sets.isEmpty()) {
            Text(
                "Loading set data…",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            items(filtered) { set ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                        .clickable { onOpenSet(set) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "${set.setName} (${set.setCode})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val bits = mutableListOf<String>()
                        set.releaseDate?.let { bits.add(it) }
                        bits.add(set.packs.joinToString(", ") { it.type })
                        Text(
                            bits.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            item {
                Text(
                    "Odds data comes from each set's official WotC \"Collecting\" article. " +
                        "WotC publishes percentages per category; per-card odds divide the category " +
                        "percentage by the number of cards in that category.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun SetDetailScreen(
    set: OddsSet,
    evSet: EvSet?,
    onBack: () -> Unit,
    onOpenOutcome: (PackOdds, SlotOdds, OutcomeOdds) -> Unit,
    onOpenTracker: (PackOdds) -> Unit
) {
    var packIdx by remember(set.setCode) { mutableStateOf(0) }
    val pack = set.packs.getOrNull(packIdx) ?: set.packs.firstOrNull()
    Column(modifier = Modifier.fillMaxSize()) {
        Header(set.setName, "Set code ${set.setCode} · Odds: WotC Collecting article", onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            set.packs.forEachIndexed { i, p ->
                FilterChip(
                    selected = pack?.type == p.type,
                    onClick = { packIdx = i },
                    label = { Text(p.type) }
                )
            }
        }
        if (pack == null) {
            Text("No booster data for this set.", modifier = Modifier.padding(16.dp))
            return
        }
        val info = mutableListOf<String>()
        info.add("${pack.cardsPerPack} cards per pack")
        pack.packsPerBox?.let { info.add("$it packs per box") }
        pack.msrp?.let { info.add("MSRP $${trimZeros(it)}") }
        Text(
            info.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        OutlinedButton(
            onClick = { onOpenTracker(pack) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        ) {
            Text("Track a live ${pack.type} box")
        }
        val evPack = evSet?.packs?.firstOrNull { it.type == pack.type }
        if (evPack != null) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "Expected value",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val boxText = evPack.evPerBox?.let { " · ${formatMoney(it)} per box" } ?: ""
                    Text(
                        "${formatMoney(evPack.evPerPack)} per pack$boxText",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val partial = if (evPack.coveragePct < 100) {
                        "Partial EV — covers ${evPack.coveragePct}% of categories " +
                            "(${evPack.pricedOutcomes} of ${evPack.totalOutcomes}); the rest can't be " +
                            "priced from the published odds. "
                    } else {
                        ""
                    }
                    Text(
                        partial + "Scryfall prices as of ${evSet?.generatedAt ?: ""}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            for (slot in pack.slots) {
                item(key = "slot-${slot.name}") {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "${slot.countText} × ${slot.name}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            slot.note?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            for (outcome in slot.outcomes) {
                                OutcomeRow(pack, slot, outcome) { onOpenOutcome(pack, slot, outcome) }
                            }
                        }
                    }
                }
            }
            item {
                Column(modifier = Modifier.padding(vertical = 10.dp)) {
                    for (note in set.notes) {
                        Text(
                            note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "Source: ${set.articleTitle ?: "Collecting article"} — ${set.articleUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OutcomeRow(pack: PackOdds, slot: SlotOdds, outcome: OutcomeOdds, onClick: () -> Unit) {
    val perBox = OddsMath.expectedPerBox(pack, slot, outcome)
    val perCard = OddsMath.probSpecificCardPerPack(slot, outcome)
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(outcome.label, style = MaterialTheme.typography.bodyMedium)
            val sub = mutableListOf<String>()
            outcome.pool?.let { sub.add("pool of $it") }
            perCard?.let { sub.add("specific card ${OddsMath.oneInX(it)} per pack") }
            perBox?.let { sub.add("~${formatNum(it)} per box") }
            if (sub.isNotEmpty()) {
                Text(
                    sub.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            outcome.pctDisplay(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OutcomeDetailScreen(
    set: OddsSet,
    pack: PackOdds,
    slot: SlotOdds,
    outcome: OutcomeOdds,
    onBack: () -> Unit,
    onOpenTracker: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Header(outcome.label, "${set.setName} · ${pack.type} · ${slot.name}", onBack)
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Category odds (WotC published)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        StatLine("Published rate per slot draw", outcome.pctDisplay())
                        OddsMath.expectedPerPack(slot, outcome)?.let {
                            StatLine("Expected per pack", formatNum(it))
                        }
                        OddsMath.probAtLeastOnePerPack(slot, outcome)?.let {
                            StatLine("Chance of at least one per pack", OddsMath.pctOf(it))
                        }
                        OddsMath.expectedPerBox(pack, slot, outcome)?.let {
                            StatLine("Expected per box (${pack.packsPerBox} packs)", formatNum(it))
                        }
                        OddsMath.probAtLeastOnePerBox(pack, slot, outcome)?.let {
                            StatLine("Chance of at least one per box", OddsMath.pctOf(it))
                        }
                    }
                }
            }
            val perCard = OddsMath.probSpecificCardPerPack(slot, outcome)
            if (perCard != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("One specific card from this category", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            StatLine("Chance per pack", OddsMath.pctOf(perCard))
                            StatLine("Odds per pack", OddsMath.oneInX(perCard))
                            OddsMath.packsForChance(perCard, 0.5)?.let {
                                StatLine("Packs for a 50% shot", "$it")
                            }
                            OddsMath.packsForChance(perCard, 0.9)?.let {
                                StatLine("Packs for a 90% shot", "$it")
                            }
                            outcome.poolLabel?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            item {
                outcome.note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                }
                Button(onClick = onOpenTracker, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text("Track this in a live box")
                }
                Text(
                    "Per-card odds assume every card in the category is equally likely, " +
                        "which is how WotC's published category percentages work.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// ------------------------- Live Box Tracker -------------------------
// State + persistence live in TrackerStore.kt, shared with Break Watch.

@Composable
private fun TrackerScreen(
    sets: List<OddsSet>,
    initialSetCode: String?,
    initialPackType: String?,
    onBack: () -> Unit,
    onOpenBreakWatch: (String?, String?) -> Unit
) {
    val context = LocalContext.current
    var setCode by remember { mutableStateOf(initialSetCode ?: sets.firstOrNull()?.setCode ?: "") }
    var packType by remember { mutableStateOf(initialPackType ?: "") }
    var opened by remember { mutableStateOf(0) }
    val hits = remember { mutableStateMapOf<String, Int>() }
    var restored by remember { mutableStateOf(false) }

    val set = sets.firstOrNull { it.setCode == setCode } ?: sets.firstOrNull()
    val pack = set?.packs?.firstOrNull { it.type == packType } ?: set?.packs?.firstOrNull()
    val packsPerBox = pack?.packsPerBox ?: 0

    LaunchedEffect(sets) {
        if (!restored && sets.isNotEmpty()) {
            restored = true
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

    fun persist() {
        val sc = set?.setCode ?: return
        val pt = pack?.type ?: return
        saveTracker(context, TrackerState(sc, pt, opened, hits.toMap()))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Header("Live Box Tracker", "Odds update as packs come off the box", onBack)
        if (set == null || pack == null || packsPerBox == 0) {
            Text(
                "Pick a set with box data to start tracking.",
                modifier = Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Text("Set", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in sets) {
                        FilterChip(
                            selected = set?.setCode == s.setCode,
                            onClick = {
                                setCode = s.setCode
                                packType = ""
                                opened = 0
                                hits.clear()
                                persist()
                            },
                            label = { Text(s.setCode) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Pack", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in set?.packs ?: emptyList()) {
                        FilterChip(
                            selected = pack?.type == p.type,
                            onClick = {
                                packType = p.type
                                opened = 0
                                hits.clear()
                                persist()
                            },
                            label = { Text(p.type) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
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
                            IconButton(onClick = {
                                if (opened > 0) { opened--; persist() }
                            }) { Icon(Icons.Filled.Remove, contentDescription = "One fewer pack opened") }
                            Text("$opened", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            IconButton(onClick = {
                                if (opened < packsPerBox) { opened++; persist() }
                            }) { Icon(Icons.Filled.Add, contentDescription = "One more pack opened") }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { onOpenBreakWatch(set?.setCode, pack?.type) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Watch this break — camera + glasses log the hits")
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Tap + on a category each time it is pulled. \"Next pack\" uses the collated-box model: " +
                        "it assumes this box holds about its expected number of hits, so dry packs raise the " +
                        "odds on what is left. It is an estimate — some boxes run hot or dry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
            }
            if (pack != null && packsPerBox > 0) {
                val rows = OddsMath.trackerRows(pack)
                items(rows) { row ->
                    val seen = hits[row.key] ?: 0
                    val cond = OddsMath.conditional(row, seen, opened, packsPerBox)
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    row.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = {
                                    if (seen > 0) { hits[row.key] = seen - 1; persist() }
                                }) { Icon(Icons.Filled.Remove, contentDescription = "One fewer hit") }
                                Text("$seen", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                IconButton(onClick = {
                                    hits[row.key] = seen + 1; persist()
                                }) { Icon(Icons.Filled.Add, contentDescription = "Log a hit") }
                            }
                            val nextTxt = cond.nextPackProb?.let { OddsMath.pctOf(it) } ?: "—"
                            Text(
                                "Base ${OddsMath.pctOf(row.basePerPackProb)} per pack · ~${formatNum(row.expectedPerBox)} per box",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "Next pack now: $nextTxt · expected left: ${formatNum(cond.expectedRemainingCollated)} (collated) / ${formatNum(cond.expectedRemainingIndependent)} (independent)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { opened = 0; hits.clear(); persist() },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    ) {
                        Text("Reset box")
                    }
                }
            }
        }
    }
}

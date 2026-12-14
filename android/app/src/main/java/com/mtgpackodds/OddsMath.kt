package com.mtgpackodds

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * All odds math for the app.
 *
 * WotC publishes a percentage per outcome per slot draw. A slot with count N
 * gives N draws at that percentage. Baseline box math treats packs as
 * independent; the live tracker additionally applies the collated-box model
 * (a box holds about its expected number of hits), which is labeled as an
 * assumption wherever it is shown.
 */
object OddsMath {

    /** Expected number of this outcome in one pack (null when WotC gives no %). */
    fun expectedPerPack(slot: SlotOdds, outcome: OutcomeOdds): Double? {
        val pct = outcome.pct ?: return null
        return slot.countValue * pct / 100.0
    }

    /** Chance of at least one of this outcome in one pack. */
    fun probAtLeastOnePerPack(slot: SlotOdds, outcome: OutcomeOdds): Double? {
        val pct = outcome.pct ?: return null
        val p = pct / 100.0
        return 1.0 - (1.0 - p).pow(slot.countValue)
    }

    fun expectedPerBox(pack: PackOdds, slot: SlotOdds, outcome: OutcomeOdds): Double? {
        val perPack = expectedPerPack(slot, outcome) ?: return null
        val ppb = pack.packsPerBox ?: return null
        return perPack * ppb
    }

    fun probAtLeastOnePerBox(pack: PackOdds, slot: SlotOdds, outcome: OutcomeOdds): Double? {
        val perPack = probAtLeastOnePerPack(slot, outcome) ?: return null
        val ppb = pack.packsPerBox ?: return null
        return 1.0 - (1.0 - perPack).pow(ppb.toDouble())
    }

    /** Chance that one pack contains a SPECIFIC card from this outcome's pool. */
    fun probSpecificCardPerPack(slot: SlotOdds, outcome: OutcomeOdds): Double? {
        val pct = outcome.pct ?: return null
        val pool = outcome.pool ?: return null
        if (pool <= 0) return null
        val pCard = (pct / 100.0) / pool
        return 1.0 - (1.0 - pCard).pow(slot.countValue)
    }

    /** "1 in X" for a probability, rounded to a whole number when >= 10. */
    fun oneInX(prob: Double): String {
        if (prob <= 0.0) return "—"
        val x = 1.0 / prob
        return if (x >= 10) "1 in ${x.roundToInt()}" else "1 in ${trimZeros(x)}"
    }

    /** Packs needed so the cumulative chance of hitting reaches [target]. */
    fun packsForChance(probPerPack: Double, target: Double): Int? {
        if (probPerPack <= 0.0 || probPerPack >= 1.0) return null
        val n = ln(1.0 - target) / ln(1.0 - probPerPack)
        return ceil(n).toInt()
    }

    fun pctOf(prob: Double): String = formatPct(prob * 100.0)

    // ---------------- Live box tracker (collated-box model) ----------------

    data class TrackerRow(
        val key: String,
        val label: String,
        /** Expected hits per pack, summed across every slot carrying this label. */
        val expectedPerPack: Double,
        /** Chance of at least one in a fresh pack, from the summed expectation. */
        val basePerPackProb: Double,
        /** Expected hits in a full box. */
        val expectedPerBox: Double,
        /** Assumed total hits in this box under the collated model. */
        val assumedBoxTotal: Int
    )

    /** Aggregate a pack's outcomes by label for tracking. */
    fun trackerRows(pack: PackOdds): List<TrackerRow> {
        val byLabel = linkedMapOf<String, Double>()
        for (slot in pack.slots) {
            for (outcome in slot.outcomes) {
                val e = expectedPerPack(slot, outcome) ?: continue
                byLabel[outcome.label] = (byLabel[outcome.label] ?: 0.0) + e
            }
        }
        val ppb = pack.packsPerBox ?: 0
        return byLabel.entries.map { (label, e) ->
            val boxTotal = e * ppb
            TrackerRow(
                key = label,
                label = label,
                expectedPerPack = e,
                basePerPackProb = 1.0 - Math.exp(-e),
                expectedPerBox = boxTotal,
                assumedBoxTotal = boxTotal.roundToInt()
            )
        }.sortedByDescending { it.expectedPerBox }
    }

    /**
     * Collated-model view of a category mid-box.
     * Assumes the box holds [TrackerRow.assumedBoxTotal] hits of the category.
     */
    data class Conditional(
        val hitsRemaining: Int,
        val nextPackProb: Double?,
        val expectedRemainingCollated: Double,
        val expectedRemainingIndependent: Double
    )

    fun conditional(row: TrackerRow, hitsSeen: Int, packsOpened: Int, packsPerBox: Int): Conditional {
        val packsLeft = (packsPerBox - packsOpened).coerceAtLeast(0)
        val remaining = (row.assumedBoxTotal - hitsSeen).coerceAtLeast(0)
        val next = if (packsLeft > 0 && remaining > 0) {
            (remaining.toDouble() / packsLeft).coerceAtMost(1.0)
        } else if (packsLeft > 0) {
            0.0
        } else {
            null
        }
        return Conditional(
            hitsRemaining = remaining,
            nextPackProb = next,
            expectedRemainingCollated = remaining.toDouble(),
            expectedRemainingIndependent = row.expectedPerPack * packsLeft
        )
    }
}

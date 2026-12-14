package com.mtgpackodds

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Reads a card face photo with ML Kit text recognition (bundled Latin
 * model, fully on-device) and extracts the two things that identify a
 * printing:
 *
 *  - the card **name**, from the title line at the top of the card;
 *  - the **collector info line** at the bottom — set code and collector
 *    number (e.g. "TRK • EN" and "0475"), which together pin the exact
 *    printing (art included) on Scryfall.
 *
 * The info line is small print, so when the full-frame pass finds a name
 * but no info line, a second pass runs over the bottom strip of the
 * photo, upscaled 3x. Everything here is heuristic — callers treat a
 * name-only result as "needs review" rather than a certain printing.
 */
data class OcrResult(
    val name: String?,
    val setCode: String?,
    val collectorNumber: String?,
    val allLines: List<String>,
)

object CardOcr {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun readCard(bitmap: Bitmap): OcrResult {
        val lines = recognize(bitmap)
        var result = extract(lines, bitmap.height)
        if (result.name != null && result.setCode == null) {
            // Second pass: bottom strip, upscaled — the info line lives
            // in roughly the bottom 12% of a card that fills the frame.
            val stripTop = (bitmap.height * 0.84f).toInt()
            if (stripTop in 1 until bitmap.height) {
                val strip = Bitmap.createBitmap(
                    bitmap, 0, stripTop, bitmap.width, bitmap.height - stripTop,
                )
                val scaled = Bitmap.createScaledBitmap(
                    strip, strip.width * 3, strip.height * 3, true,
                )
                val stripLines = recognize(scaled)
                val info = extractInfo((stripLines + lines).map { it.text })
                result = result.copy(
                    setCode = info.first ?: result.setCode,
                    collectorNumber = info.second ?: result.collectorNumber,
                    allLines = result.allLines + stripLines.map { it.text },
                )
                if (scaled !== strip) scaled.recycle()
                strip.recycle()
            }
        }
        return result
    }

    private suspend fun recognize(bitmap: Bitmap): List<Line> =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { text ->
                    if (cont.isActive) cont.resume(flatten(text))
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }

    private data class Line(val text: String, val top: Int, val left: Int)

    private fun flatten(text: Text): List<Line> {
        val out = mutableListOf<Line>()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox
                out.add(Line(line.text.trim(), box?.top ?: 0, box?.left ?: 0))
            }
        }
        return out
    }

    private fun extract(lines: List<Line>, imageHeight: Int): OcrResult {
        val sorted = lines.sortedWith(compareBy({ it.top }, { it.left }))
        // Name: a plausible title line in the top third of the frame.
        val name = sorted
            .filter { it.top < imageHeight * 0.34f }
            .map { cleanName(it.text) }
            .firstOrNull { it != null }
        val (set, number) = extractInfo(sorted.map { it.text })
        return OcrResult(name, set, number, sorted.map { it.text })
    }

    /**
     * Cleans an OCR title line into a candidate card name, or null when
     * the line can't be one. Mana symbols OCR as stray glyphs/digits at
     * the end of the line, so trailing non-name characters are trimmed;
     * internal punctuation (commas, apostrophes, hyphens) is kept.
     */
    private fun cleanName(raw: String): String? {
        var s = raw.trim()
        if (s.length < 3) return null
        if (s.count { it.isLetter() } < 3) return null
        // Drop a trailing run of characters that can't end a card name
        // (digits and symbol noise from the mana cost).
        while (s.isNotEmpty() && !s.last().isLetter() && s.last() !in "')") {
            s = s.dropLast(1).trim()
        }
        if (s.length < 3) return null
        val lower = s.lowercase()
        if (lower in setOf("token", "emblem", "card", "magic the gathering")) return null
        return s
    }

    private val setLineRegex =
        Regex("""\b([A-Z0-9]{3,5})\s*[•·∙・]\s*(EN|JA|JP|FR|DE|IT|PT|ES|RU|KO|ZHS|ZHT|PH)\b""")
    // Suffix letters (e.g. 123a) must match in either case: extractInfo
    // uppercases the line before applying rarityNumberRegex.
    private val rarityNumberRegex =
        Regex("""\b[CMURST]\s*0*(\d{1,4})([a-zA-Z]?)\b""")
    private val plainNumberRegex = Regex("""\b0*(\d{3,4})([a-zA-Z]?)\b""")

    /** Finds (setCode, collectorNumber) in OCR lines, or (null, null). */
    private fun extractInfo(lines: List<String>): Pair<String?, String?> {
        var set: String? = null
        var number: String? = null
        for (line in lines) {
            val upper = line.uppercase()
            if (set == null) {
                setLineRegex.find(upper)?.let { set = it.groupValues[1] }
            }
            if (number == null) {
                rarityNumberRegex.find(upper)?.let {
                    number = it.groupValues[1] + it.groupValues[2].lowercase()
                }
            }
        }
        if (number == null) {
            // Fallback: a bare 3–4 digit token in the lower part of the
            // frame is very likely the collector number.
            for (line in lines) {
                plainNumberRegex.find(line)?.let {
                    number = it.groupValues[1] + it.groupValues[2].lowercase()
                }
                if (number != null) break
            }
        }
        return set to number
    }
}

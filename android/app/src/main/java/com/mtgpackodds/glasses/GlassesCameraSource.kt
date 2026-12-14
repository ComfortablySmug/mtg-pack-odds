package com.mtgpackodds.glasses

import android.graphics.Bitmap

/**
 * The camera-source boundary between the glasses and the app's card
 * identification pipeline.
 *
 * The phone-camera path produces stills through CameraX; this source
 * produces still [Bitmap]s from the glasses camera instead. Either way
 * the caller runs the same pipeline over the bitmap: OCR of the card
 * name and collector info line (CardOcr), then a Scryfall lookup
 * (DeckViewModel.identify). No identification logic lives here.
 */
class GlassesCameraSource(private val glasses: GlassesViewModel) {

    /** True when the glasses stream is live and a capture can be taken. */
    val isReady: Boolean
        get() = glasses.state.value.streamActive

    /**
     * Captures a single photo from the glasses. Returns null when the
     * stream is not active, a capture is already in flight, or the
     * capture failed (the reason is surfaced in GlassesUiState.message).
     */
    suspend fun capture(): Bitmap? = glasses.capturePhotoBitmap()
}

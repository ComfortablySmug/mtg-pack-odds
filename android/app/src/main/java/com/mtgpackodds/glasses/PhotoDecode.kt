package com.mtgpackodds.glasses

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.meta.wearable.dat.camera.types.PhotoData
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Converts a DAT [PhotoData] capture into a ready-to-use [Bitmap].
 *
 * The Bitmap variant is already upright. The HEIC variant carries its
 * orientation in an EXIF tag that BitmapFactory does not apply, so it is
 * decoded from bytes and rotated explicitly — the same approach Meta's
 * CameraAccess sample uses. HEIC decoding itself requires Android 9+
 * (API 28) platform support; on older devices this returns null.
 */
fun PhotoData.toBitmap(): Bitmap? = when (this) {
    is PhotoData.Bitmap -> bitmap
    is PhotoData.HEIC -> decodeHeic(data)
}

private const val TAG = "PhotoDecode"

private fun decodeHeic(data: ByteBuffer): Bitmap? {
    val buffer = data.duplicate().apply { rewind() }
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)

    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    if (decoded == null || decoded.width == 0 || decoded.height == 0) {
        Log.e(TAG, "Failed to decode HEIC photo (${bytes.size} bytes)")
        return null
    }
    val matrix = exifOrientationMatrix(bytes)
    if (matrix.isIdentity) return decoded
    return try {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            .also { decoded.recycle() }
    } catch (e: OutOfMemoryError) {
        Log.e(TAG, "Failed to rotate captured photo", e)
        decoded
    }
}

private fun exifOrientationMatrix(bytes: ByteArray): Matrix {
    val orientation = try {
        ByteArrayInputStream(bytes).use { input ->
            ExifInterface(input)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    } catch (e: IOException) {
        Log.w(TAG, "Failed to read EXIF orientation", e)
        ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
    }
    return matrix
}

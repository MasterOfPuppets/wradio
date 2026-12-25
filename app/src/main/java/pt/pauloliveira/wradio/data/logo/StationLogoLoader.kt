package pt.pauloliveira.wradio.data.logo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlin.math.roundToInt

/** Turns any image into the small square WebP stored with a station. Returns null if it cannot be read. */
class StationLogoLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloader: LogoDownloader
) {

    /** [preserveAspect] pads the image instead of cropping it, for wide banners. */
    suspend fun fromUrl(url: String, preserveAspect: Boolean = false): ByteArray? = withContext(Dispatchers.IO) {
        val bytes = downloader.download(url) ?: return@withContext null
        toLogo(preserveAspect) { bytes.inputStream() }
    }

    suspend fun fromUri(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        try {
            toLogo(preserveAspect = false) { context.contentResolver.openInputStream(uri) }
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the chosen image", e)
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to read the chosen image", e)
            null
        }
    }

    private fun toLogo(preserveAspect: Boolean, openImage: () -> InputStream?): ByteArray? {
        val original = decodeSampled(openImage) ?: return null
        val logo = if (preserveAspect) fitToSquare(original) else cropToSquare(original)
        return compress(logo)
    }

    // Decoding a large image at full size could exhaust the memory.
    private fun decodeSampled(openImage: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImage()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(minOf(bounds.outWidth, bounds.outHeight))
        }
        return openImage()?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun sampleSizeFor(smallestSide: Int): Int {
        var sampleSize = 1
        while (smallestSide / sampleSize > LOGO_SIZE * 2) sampleSize *= 2
        return sampleSize
    }

    private fun cropToSquare(original: Bitmap): Bitmap {
        val cropSize = minOf(original.width, original.height)
        val xOffset = (original.width - cropSize) / 2
        val yOffset = (original.height - cropSize) / 2
        val cropped = Bitmap.createBitmap(original, xOffset, yOffset, cropSize, cropSize)
        return cropped.scale(LOGO_SIZE, LOGO_SIZE)
    }

    private fun fitToSquare(original: Bitmap): Bitmap {
        val scale = LOGO_SIZE.toFloat() / maxOf(original.width, original.height)
        val width = (original.width * scale).roundToInt().coerceAtLeast(1)
        val height = (original.height * scale).roundToInt().coerceAtLeast(1)
        val square = createBitmap(LOGO_SIZE, LOGO_SIZE)
        Canvas(square).drawBitmap(
            original.scale(width, height),
            (LOGO_SIZE - width) / 2f,
            (LOGO_SIZE - height) / 2f,
            null
        )
        return square
    }

    private fun compress(logo: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        logo.compress(webpFormat(), WEBP_QUALITY, output)
        return output.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

    private companion object {
        const val TAG = "StationLogoLoader"
        const val LOGO_SIZE = 128
        const val WEBP_QUALITY = 80
    }
}

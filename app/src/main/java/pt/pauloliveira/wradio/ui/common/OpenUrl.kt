package pt.pauloliveira.wradio.ui.common

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri

private const val TAG = "OpenUrl"

/** Station homepages come from the directory and may be invalid, so any failure is only logged. */
fun Context.openUrl(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: Exception) {
        Log.w(TAG, "Could not open $url", e)
    }
}

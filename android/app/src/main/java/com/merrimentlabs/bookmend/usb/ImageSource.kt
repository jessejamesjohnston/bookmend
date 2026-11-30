package com.merrimentlabs.bookmend.usb

import com.merrimentlabs.bookmend.R
import com.merrimentlabs.bookmend.data.ImageHost
import com.merrimentlabs.bookmend.data.OffHostRedirectException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection

/**
 * An opened image: the raw byte stream and what is known about it before reading.
 *
 * @param interruptible Ends a read of [stream] blocked on another thread: a download's disconnect,
 *   or for a picked file the hand-off from its reader thread ([PickedFileStream]).
 */
class OpenedSource(val stream: InputStream, val contentLength: Long, val isZip: Boolean, val interruptible: Interruptible? = null)

sealed interface SourceResult {
    class Ok(val source: OpenedSource) : SourceResult

    /** [message] is localized and user-facing. */
    class Failed(val message: String) : SourceResult
}

/** Opens the bytes behind an image URL. Tests substitute in-memory images. */
fun interface ImageSourceOpener {
    fun open(url: String, onStep: (String) -> Unit): SourceResult
}

/**
 * Official images over HTTPS, and local files picked through the system file picker.
 *
 * @param open Makes one unfollowed request; tests pass a local or fake server.
 * @param allowed The host rule ([ImageHost]); tests that use a local server widen it.
 * @param stops When given, each download or picked file is registered with it before its first
 *   request or open, so a stop also ends a connect, or a provider's open, that is still waiting.
 */
class HttpAndContentSourceOpener(
    private val context: Context,
    private val open: (String) -> HttpURLConnection = ImageHost::openUnfollowed,
    private val allowed: (String) -> Boolean = ImageHost::isAllowed,
    private val stops: StopSignal? = null,
) : ImageSourceOpener {

    private companion object {
        const val TAG = "ImageSource"
    }

    override fun open(url: String, onStep: (String) -> Unit): SourceResult {
        val inputStream: InputStream
        val contentLength: Long
        var interruptible: Interruptible? = null

        if (url.startsWith("content://")) {
            onStep(context.getString(R.string.step_opening_local))
            val uri = url.toUri()
            // A cloud provider can wait on the network in its open and in every read, so the file is
            // opened and read on its own thread, which a stop can leave behind (PickedFileStream).
            val picked = PickedFileStream(sizeOf = { context.pickedFileSize(uri) }, open = { context.contentResolver.openInputStream(uri) })
            stops?.register(picked)
            picked.start()
            contentLength = try {
                picked.awaitOpened()
            } catch (e: PickedFileUnopenedException) {
                Log.e(TAG, "The provider gave no stream for the picked file")
                return SourceResult.Failed(context.getString(R.string.error_open_local))
            } catch (e: PickedFileOpenException) {
                Log.e(TAG, "The picked file couldn't be opened", e)
                return SourceResult.Failed(context.getString(R.string.error_open_local))
            }
            if (contentLength <= 0) Log.w(TAG, "The picked file reports no size; progress uses an estimate.")
            inputStream = picked
            interruptible = picked
        } else {
            onStep(context.getString(R.string.step_connecting_server))
            // A dropped connection resumes from the same byte; the flash above
            // never sees the gap, only a status line while it reconnects.
            val stream = ResumableHttpStream(
                url,
                open = open,
                allowed = allowed,
                onReconnecting = { onStep(context.getString(R.string.step_reconnecting)) },
                onResumed = { onStep(context.getString(R.string.step_downloading_unpacking)) }
            )
            stops?.register(stream)
            try {
                stream.open()
            } catch (e: HttpStatusException) {
                Log.e(TAG, "Server returned HTTP ${e.code}")
                return SourceResult.Failed(context.getString(R.string.error_http_server))
            } catch (e: OffHostRedirectException) {
                Log.e(TAG, "Refused a redirect away from the download host")
                return SourceResult.Failed(context.getString(R.string.error_off_host))
            } catch (e: DownloadStoppedException) {
                throw e
            } catch (e: IOException) {
                // The first request got no answer at all (no network, no DNS, a timeout): a
                // connection problem, not the drive's.
                Log.e(TAG, "The first request to the download server failed", e)
                return SourceResult.Failed(context.getString(R.string.error_no_connection))
            }
            // A Long: several official images are over 2 GB even compressed.
            contentLength = stream.contentLength
            inputStream = stream
            interruptible = stream
        }
        // Zip or raw is read from the content, not the name, the same way the picker's check reads it.
        val buffered = BufferedInputStream(inputStream, SNIFF_BUFFER)
        buffered.mark(ZIP_MAGIC_BYTES)
        val isZip = with(RecoveryImageFormat) { RecoveryImageFormat.isZip(buffered.readUpTo(ZIP_MAGIC_BYTES)) }
        buffered.reset()
        return SourceResult.Ok(OpenedSource(buffered, contentLength, isZip, interruptible))
    }
}

/**
 * The length of a picked file, from the provider's reported size or its file
 * descriptor, or 0 when neither says.
 */
internal fun Context.pickedFileSize(uri: Uri): Long {
    contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (cursor.moveToFirst() && index != -1 && !cursor.isNull(index)) {
            cursor.getLong(index).takeIf { it > 0 }?.let { return it }
        }
    }
    return try {
        // A provider's descriptor can say "unknown length"; the file under it still has a size.
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            afd.length.takeIf { it > 0 } ?: afd.parcelFileDescriptor.statSize.takeIf { it > 0 }
        } ?: 0L
    } catch (e: Exception) {
        Log.w("ImageSource", "The picked file's descriptor has no length", e)
        0L
    }
}

private const val ZIP_MAGIC_BYTES = 4
private const val SNIFF_BUFFER = 64 * 1024

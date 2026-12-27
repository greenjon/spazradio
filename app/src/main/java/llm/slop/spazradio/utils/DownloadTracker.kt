package llm.slop.spazradio.utils

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import llm.slop.spazradio.data.ArchiveShow
import java.io.File
import java.net.URI

class DownloadTracker(private val application: Application) {

    private val downloadManager = application.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * File names (see [getFileName]) that DownloadManager is still writing, including downloads started before the
     * app was last closed. Such a file already exists in Music/SPAZRadio but cannot be read yet.
     */
    private val _downloadingFiles = MutableStateFlow<Set<String>>(emptySet())
    val downloadingFiles: StateFlow<Set<String>> = _downloadingFiles.asStateFlow()

    /** Finished downloads: file names in Music/SPAZRadio that are not in [downloadingFiles]. */
    private val _downloadedFiles = MutableStateFlow<Set<String>>(emptySet())
    val downloadedFiles: StateFlow<Set<String>> = _downloadedFiles.asStateFlow()

    private val _failures = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** One-shot events: the title of a show whose download could not start or failed later. */
    val failures: SharedFlow<String> = _failures.asSharedFlow()

    private val directory: File
        get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "SPAZRadio")

    init {
        scope.launch {
            resumeRunningDownloads()
            refreshDownloadedFiles()
        }
    }

    /** Picks up downloads DownloadManager is still running from an earlier app session, so they are not restarted. */
    private fun resumeRunningDownloads() {
        val query = DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED
        )
        try {
            downloadManager.query(query)?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DownloadManager.COLUMN_ID)
                val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                val titleIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
                if (idIndex == -1 || uriIndex == -1) return
                while (cursor.moveToNext()) {
                    val fileName = fileNameIn(directory, cursor.getString(uriIndex)) ?: continue
                    val title = if (titleIndex == -1) fileName else cursor.getString(titleIndex) ?: fileName
                    _downloadingFiles.update { it + fileName }
                    startPolling(fileName, title, cursor.getLong(idIndex))
                }
            }
        } catch (e: Exception) {
            Log.w("DownloadTracker", "Could not list running downloads", e)
        }
    }

    /** The finished download of [show], or null when it is not downloaded or still downloading. */
    fun finishedFile(show: ArchiveShow): File? {
        val fileName = getFileName(show)
        if (fileName in _downloadingFiles.value) return null
        return File(directory, fileName).takeIf { it.exists() }
    }

    fun startDownload(show: ArchiveShow) {
        val fileName = getFileName(show)
        if (fileName in _downloadingFiles.value || fileName in _downloadedFiles.value) return

        val url = secureUrl(show.url)
        if (url == null) {
            Log.w("DownloadTracker", "Refusing download from ${show.url}")
            _failures.tryEmit(show.title)
            return
        }

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(show.title)
            .setDescription("Downloading Spaz Radio Archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, "SPAZRadio/$fileName")

        try {
            val id = downloadManager.enqueue(request)
            _downloadingFiles.update { it + fileName }

            startPolling(fileName, show.title, id)
        } catch (e: Exception) {
            // On Android 7-9 this is a SecurityException when WRITE_EXTERNAL_STORAGE was not granted.
            Log.e("DownloadTracker", "Download failed for ${show.url}", e)
            _failures.tryEmit(show.title)
        }
    }

    private fun startPolling(fileName: String, title: String, downloadId: Long) {
        scope.launch {
            var isFinished = false
            while (!isFinished) {
                delay(2000)
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor: Cursor = downloadManager.query(query)
                if (cursor.moveToFirst()) {
                    val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    if (statusIndex != -1) {
                        val status = cursor.getInt(statusIndex)
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            isFinished = true
                            onDownloadComplete(fileName)
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            isFinished = true
                            onDownloadFailed(fileName, title)
                        }
                    }
                } else {
                    isFinished = true
                    onDownloadComplete(fileName) // Assume finished if gone
                }
                cursor.close()
            }
        }
    }

    private fun onDownloadComplete(fileName: String) {
        _downloadingFiles.update { it - fileName }
        refreshDownloadedFiles()
    }

    private fun onDownloadFailed(fileName: String, title: String) {
        _downloadingFiles.update { it - fileName }
        refreshDownloadedFiles()
        _failures.tryEmit(title)
    }

    fun refreshDownloadedFiles() {
        scope.launch {
            _downloadedFiles.value = (directory.list()?.toSet() ?: emptySet()) - _downloadingFiles.value
        }
    }

    fun getFileName(show: ArchiveShow): String {
        val safeTitle = show.title.replace(Regex("[^a-zA-Z0-9.-]"), "_")
        val safeDate = show.originalDate.replace(Regex("[^a-zA-Z0-9.-]"), "_")
        // A jukebox show that isn't in the archive feed has no date.
        return if (safeDate.isEmpty()) "${safeTitle}.ogg" else "${safeTitle}_${safeDate}.ogg"
    }

    companion object {
        /** The file name of a DownloadManager local URI (`file:///…/Music/SPAZRadio/x.ogg`) in [dir], else null. */
        fun fileNameIn(dir: File, localUri: String?): String? {
            val path = try { URI(localUri ?: return null).path } catch (_: Exception) { return null } ?: return null
            val file = File(path)
            return if (file.parentFile?.path == dir.path) file.name else null
        }

        /**
         * The URL to hand to DownloadManager (a system process that ignores the app's cleartext policy):
         * https on a spaz.org host only. An http URL on such a host is upgraded; anything else is null.
         */
        fun secureUrl(url: String): String? {
            val uri = try { URI(url) } catch (_: Exception) { return null }
            val host = uri.host?.lowercase() ?: return null
            if (host != "spaz.org" && !host.endsWith(".spaz.org")) return null
            return when (uri.scheme?.lowercase()) {
                "https" -> url
                "http" -> "https" + url.substring(4)
                else -> null
            }
        }
    }
}

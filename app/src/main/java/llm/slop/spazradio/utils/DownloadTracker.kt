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
import llm.slop.spazradio.fileNameOf
import java.io.File
import java.net.URI

class DownloadTracker(private val application: Application) {

    private val downloadManager = application.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * File names (see [fileNamesOf]) that DownloadManager is still writing, including downloads started before the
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

    /**
     * Old-style names ([legacyFileName]) that more than one show in the feed shares, such as two shows with one title
     * on one day. A file with such a name can't be told apart, so it counts for none of them. Set by [setFeed].
     */
    @Volatile
    private var sharedLegacyNames: Set<String> = emptySet()

    /** Every name a feed show's download may have ([fileNamesOf]); a file with one of these is never a [copyOf]. */
    @Volatile
    private var feedNames: Set<String> = emptySet()

    /** Tells the tracker which shows the archive feed lists, to find old-style names that two shows share. */
    fun setFeed(shows: List<ArchiveShow>) {
        sharedLegacyNames = shows.groupingBy { legacyFileName(it) }.eachCount().filterValues { it > 1 }.keys
        feedNames = shows.flatMapTo(HashSet()) { listOf(getFileName(it), legacyFileName(it)) }
    }

    /**
     * The names in [files] stand for: each name, and for a copy `x-1.ogg` also `x.ogg`. DownloadManager saves a copy
     * when the folder already has the name, which happens after a reinstall: the new install can't see the files
     * the old one saved, so the show shows Download again and the new download lands next to the old file.
     */
    fun namesIn(files: Set<String>): Set<String> = namesIn(files, feedNames)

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
        if (isDownloading(show, _downloadingFiles.value)) return null
        // Only files in the folder listing: a file an earlier install saved still exists() after a reinstall, but this
        // install may not read it (playing it would hang), and the listing leaves it out.
        val files = _downloadedFiles.value
        val names = fileNamesOf(show)
        val known = feedNames
        val name = names.firstOrNull { it in files }
            // A copy saved after a reinstall (see namesIn).
            ?: files.firstOrNull { it !in known && copyOf(it) in names }
            ?: return null
        return File(directory, name).takeIf { it.canRead() }
    }

    /** True when [show] is in [downloading] (a snapshot of [downloadingFiles]) under any of its names. */
    fun isDownloading(show: ArchiveShow, downloading: Set<String>): Boolean = isIn(show, namesIn(downloading))

    /** True when [show] is in [downloaded] (a snapshot of [downloadedFiles]) under any of its names. */
    fun isDownloaded(show: ArchiveShow, downloaded: Set<String>): Boolean = isIn(show, namesIn(downloaded))

    /** True when [show] has one of [names], from [namesIn]: computed once for a whole list of shows. */
    fun isIn(show: ArchiveShow, names: Set<String>): Boolean = fileNamesOf(show).any { it in names }

    fun startDownload(show: ArchiveShow) {
        if (isDownloading(show, _downloadingFiles.value) || isDownloaded(show, _downloadedFiles.value)) return
        val fileName = getFileName(show)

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
            // The name DownloadManager writes to, when it isn't fileName (a copy such as x-1.ogg, see namesIn): listed
            // as downloading too, so the unfinished copy is never taken for a finished download.
            var savedAs: String? = null
            while (!isFinished) {
                delay(2000)
                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor: Cursor = downloadManager.query(query)
                if (cursor.moveToFirst()) {
                    val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                    val actual = if (uriIndex == -1) null else fileNameIn(directory, cursor.getString(uriIndex))
                    if (actual != null && actual != fileName && actual != savedAs) {
                        savedAs?.let { old -> _downloadingFiles.update { it - old } }
                        savedAs = actual
                        _downloadingFiles.update { it + actual }
                    }
                    val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    if (statusIndex != -1) {
                        val status = cursor.getInt(statusIndex)
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            isFinished = true
                            onDownloadComplete(setOfNotNull(fileName, savedAs))
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            isFinished = true
                            onDownloadFailed(setOfNotNull(fileName, savedAs), title)
                        }
                    }
                } else {
                    isFinished = true
                    onDownloadComplete(setOfNotNull(fileName, savedAs)) // Assume finished if gone
                }
                cursor.close()
            }
        }
    }

    private fun onDownloadComplete(fileNames: Set<String>) {
        _downloadingFiles.update { it - fileNames }
        refreshDownloadedFiles()
    }

    private fun onDownloadFailed(fileNames: Set<String>, title: String) {
        _downloadingFiles.update { it - fileNames }
        refreshDownloadedFiles()
        _failures.tryEmit(title)
    }

    fun refreshDownloadedFiles() {
        scope.launch {
            _downloadedFiles.value = (directory.list()?.toSet() ?: emptySet()) - _downloadingFiles.value
        }
    }

    /**
     * The names [show]'s download may have in Music/SPAZRadio: [getFileName], then the name versions up to 2.0.5 gave
     * it, unless another show in the feed has that name too.
     */
    fun fileNamesOf(show: ArchiveShow): List<String> {
        val name = getFileName(show)
        val legacy = legacyFileName(show)
        return if (legacy == name || legacy in sharedLegacyNames) listOf(name) else listOf(name, legacy)
    }

    companion object {
        private val unsafe = Regex("[^a-zA-Z0-9.-]")
        private val copySuffix = Regex("^(.+)-[0-9]+(\\.[^.]*)?$")

        /** [namesIn] with [known] as the feed's names: a file with one of those is that show's, never a copy. */
        fun namesIn(files: Set<String>, known: Set<String>): Set<String> {
            val names = HashSet<String>(files)
            for (file in files) if (file !in known) copyOf(file)?.let { names += it }
            return names
        }

        /** For a name DownloadManager gives a copy (`x-1.ogg`, `x-2.ogg`): the name it copies (`x.ogg`), else null. */
        fun copyOf(file: String): String? =
            copySuffix.find(file)?.let { it.groupValues[1] + it.groupValues[2] }

        /**
         * The name a new download of [show] is saved as: the file name at the end of its URL, which is different for
         * every show in the feed (two shows can share a title and a day). [legacyFileName] when the URL has none.
         */
        fun getFileName(show: ArchiveShow): String {
            val fromUrl = fileNameOf(show.url).replace(unsafe, "_")
            return if (fromUrl.isEmpty() || fromUrl.all { it == '.' || it == '_' }) legacyFileName(show) else fromUrl
        }

        /** The name versions up to 2.0.5 saved [show] as: title and date, which two shows can share. */
        fun legacyFileName(show: ArchiveShow): String {
            val safeTitle = show.title.replace(unsafe, "_")
            val safeDate = show.originalDate.replace(unsafe, "_")
            // A jukebox show that isn't in the archive feed has no date.
            return if (safeDate.isEmpty()) "${safeTitle}.ogg" else "${safeTitle}_${safeDate}.ogg"
        }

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

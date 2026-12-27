package llm.slop.spazradio.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DownloadTrackerTest {
    private val dir = File("/storage/emulated/0/Music/SPAZRadio")

    @Test
    fun fileInOurFolderGivesItsName() {
        assertEquals(
            "Stones_boneS_2021-02-06.ogg",
            DownloadTracker.fileNameIn(dir, "file:///storage/emulated/0/Music/SPAZRadio/Stones_boneS_2021-02-06.ogg")
        )
    }

    @Test
    fun otherFoldersAndMissingUrisAreIgnored() {
        assertNull(DownloadTracker.fileNameIn(dir, "file:///storage/emulated/0/Download/show.ogg"))
        assertNull(DownloadTracker.fileNameIn(dir, "file:///storage/emulated/0/Music/SPAZRadio/sub/show.ogg"))
        assertNull(DownloadTracker.fileNameIn(dir, null))
        assertNull(DownloadTracker.fileNameIn(dir, "not a uri"))
    }
}

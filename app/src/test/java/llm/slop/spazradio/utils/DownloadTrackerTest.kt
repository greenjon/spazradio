package llm.slop.spazradio.utils

import llm.slop.spazradio.data.ArchiveShow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    private fun show(url: String, title: String = "Spukkin Faceship", date: String = "Thu, 17 Dec 2026 00:00:00 +0000") =
        ArchiveShow(title = title, url = url, date = "", originalDate = date)

    @Test
    fun twoShowsWithOneTitleAndDayGetTwoNames() {
        val long = show("https://spaz.org/archives/imports/2026-12-17-Spukkin_Faceship.ogg")
        val short = show("https://spaz.org/archives/imports/2026-12-17-Spukkin_Faceship_1.ogg")
        assertEquals(DownloadTracker.legacyFileName(long), DownloadTracker.legacyFileName(short))
        assertEquals("2026-12-17-Spukkin_Faceship.ogg", DownloadTracker.getFileName(long))
        assertEquals("2026-12-17-Spukkin_Faceship_1.ogg", DownloadTracker.getFileName(short))
        assertNotEquals(DownloadTracker.getFileName(long), DownloadTracker.getFileName(short))
    }

    @Test
    fun urlNamesAreDecodedAndMadeSafe() {
        assertEquals("a_b_c.ogg", DownloadTracker.getFileName(show("https://spaz.org/x/a%20b%27c.ogg?x=1")))
    }

    @Test
    fun aUrlWithoutAFileNameFallsBackToTitleAndDate() {
        val s = show("https://spaz.org/archives/")
        assertEquals("Spukkin_Faceship_Thu__17_Dec_2026_00_00_00__0000.ogg", DownloadTracker.getFileName(s))
        assertEquals(DownloadTracker.legacyFileName(s), DownloadTracker.getFileName(s))
    }

    @Test
    fun copiesDownloadManagerMakesCountForTheOriginalName() {
        assertEquals("Stylus_FLyte_1.ogg", DownloadTracker.copyOf("Stylus_FLyte_1-1.ogg"))
        assertEquals("Stylus_FLyte_1.ogg", DownloadTracker.copyOf("Stylus_FLyte_1-12.ogg"))
        assertEquals("x", DownloadTracker.copyOf("x-2"))
        assertNull(DownloadTracker.copyOf("Stylus_FLyte_1.ogg"))
        assertNull(DownloadTracker.copyOf("-1.ogg"))
        val names = DownloadTracker.namesIn(setOf("a-1.ogg", "b.ogg"), known = emptySet())
        assertEquals(setOf("a-1.ogg", "a.ogg", "b.ogg"), names)
    }

    @Test
    fun aFeedShowsOwnNameIsNeverTakenForACopy() {
        // "2014-07-10-all.ogg" is a show of its own, not a copy of "2014-07-10.ogg".
        val names = DownloadTracker.namesIn(setOf("2014-07-10-all-1.ogg", "2014-07-10-all.ogg"), known = setOf("2014-07-10-all.ogg"))
        assertEquals(setOf("2014-07-10-all-1.ogg", "2014-07-10-all.ogg"), names)
    }
}

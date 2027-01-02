package app.painter.update

import org.junit.Assert.*
import org.junit.Test

class StartupUpdateTest {
    @Test fun onlyPublishedChannelsCheckForUpdates() {
        assertTrue(supportsUpdates("app.painter.krita"))
        assertTrue(supportsUpdates("app.painter.krita.preview"))
        assertFalse(supportsUpdates("app.painter.krita.debug"))
        assertFalse(supportsUpdates("app.painter"))
    }

    @Test fun firstLaunchDayBoundaryAndClockCorrection() {
        assertTrue(startupCheckDue(0, 100))
        assertFalse(startupCheckDue(100, 100))
        assertFalse(startupCheckDue(100, 86_400_099))
        assertTrue(startupCheckDue(100, 86_400_100))
        assertTrue(startupCheckDue(101, 100))
    }

    @Test fun releaseNotesPreserveLinesAndHaveAFallback() {
        fun message(notes: String) = UpdateInfo(Version(1, 0, 1), "", notes, "", 1).displayNotes("empty")
        assertEquals("empty", message("  \n"))
        assertEquals("one\ntwo", message(" one\ntwo\n"))
        assertEquals(12000, message("a".repeat(12001)).length)
        assertTrue(message("a".repeat(12001)).endsWith("…"))
    }
}

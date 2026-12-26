package app.carlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogicTest {
    private fun app(label: String, pkg: String) = AppEntry(label, "$pkg/$pkg.Main")

    @Test fun speedHidesOldOrMissingReadings() {
        assertNull(speedKmh(20f, true, 6_000))
        assertNull(speedKmh(0f, false, 0))
        assertEquals(0, speedKmh(0.5f, true, 0))
        assertEquals(72, speedKmh(20f, true, 100))
    }

    @Test fun slotPrefersUserThenPackageThenName() {
        val spotify = app("Spotify", "com.spotify.music")
        val other = app("Spotify", "com.fake")
        val slot = SPOTIFY
        assertEquals(spotify, resolve(slot, null, listOf(other, spotify)))
        assertEquals(other, resolve(slot, other.component, listOf(other, spotify)))
        assertEquals(spotify, resolve(slot, "removed/app", listOf(spotify)))
    }

    @Test fun headUnitNamesMatch() {
        val avm = CAMERA_360
        assertEquals("AVM", resolve(avm, null, listOf(app("AVM", "x.avm")))?.label)
        assertNull(resolve(YOUTUBE, null, listOf(app("YouTubeish", "a"))))
        // "FM" must win over an unrelated app that merely contains the letters
        assertEquals("FM", resolve(RADIO, null, listOf(app("FMovies", "a"), app("FM", "b")))?.label)
    }

    @Test fun phoneButtonNeverOpensPhoneLink() {
        assertNull(resolve(PHONE, null, listOf(app("BT", "a"), app("Phone Link", "b"), app("Bluetooth Music", "c"))))
        assertEquals("Bluetooth", resolve(PHONE, null, listOf(app("Phone Link", "b"), app("Bluetooth", "a")))?.label)
    }

    @Test fun soundWithoutTitleCanStillBePaused() {
        assertEquals(1, choosePlayer(listOf(false to "paused song", true to null)))
        assertEquals(1, choosePlayer(listOf(false to null, false to "paused song")))
        assertEquals(-1, choosePlayer(listOf(false to null)))
        assertEquals(-1, choosePlayer(emptyList()))
        // just paused, still untitled: play must resume it, not the other app
        assertEquals(1, choosePlayer(listOf(false to "other", false to null), current = 1))
    }

    @Test fun blankTitlesAreSkipped() {
        assertEquals("song", firstTitle("  ", "song"))
        assertNull(firstTitle("", null))
    }

    @Test fun weatherCodes() {
        assertEquals(R.string.wx_clear, weatherText(0, true))
        assertEquals(R.string.wx_clear_night, weatherText(1, false))
        assertEquals(R.string.wx_rain, weatherText(61, true))
        assertEquals(R.string.wx_storm, weatherText(95, true))
    }
}

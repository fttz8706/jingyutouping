// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtitleStyleStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val profile = WatchProfile(UUID.randomUUID(), "小明")
    private val custom = SubtitleStyle(
        size = 2, background = false, opacity = 40,
        color = SubtitleColor.CYAN, outline = false, position = SubtitlePosition.HIGH
    )

    @Test fun originalKeysCarryOverOnlyToTheRenamedDefaultProfile() {
        app.getSharedPreferences("library", 0).edit()
            .putInt("subtitleSize", 0).putBoolean("subtitleBackground", false).apply()
        val renamed = WatchProfile.DEFAULT.copy(name = profile.name)
        assertEquals(SubtitleStyle(size = 0, background = false), LibraryStore(app, renamed).subtitleStyle)
        assertEquals(SubtitleStyle(), LibraryStore(app, profile).subtitleStyle)
    }

    @Test fun reopeningAndQuickTogglesKeepHiddenOpacityAndOtherStyleChoices() {
        LibraryStore(app, profile).subtitleStyle = custom
        val reopened = LibraryStore(app, profile.copy(name = "改名后"))
        assertEquals(custom, reopened.subtitleStyle)
        assertEquals(2, reopened.subtitleSize)
        assertFalse(reopened.subtitleBackground)
        reopened.subtitleBackground = true
        reopened.subtitleSize = 0
        assertEquals(custom.copy(size = 0, background = true), LibraryStore(app, profile).subtitleStyle)
    }

    @Test fun resetLeavesLanguageAndOtherProfilesUntouched() {
        val original = LibraryStore(app)
        original.subtitleStyle = custom
        val store = LibraryStore(app, profile)
        store.preferredText = "en"
        val yellow = custom.copy(color = SubtitleColor.YELLOW, opacity = 100, position = SubtitlePosition.MIDDLE)
        store.subtitleStyle = yellow
        assertEquals(yellow, LibraryStore(app, profile).subtitleStyle)
        store.subtitleStyle = SubtitleStyle()
        val reopened = LibraryStore(app, profile)
        assertEquals(SubtitleStyle(), reopened.subtitleStyle)
        assertEquals("en", reopened.preferredText)
        assertEquals(custom, original.subtitleStyle)
    }

    @Test fun deletingProfileClearsLiveAndReopenedStyleOnlyForItsId() = runBlocking {
        val other = LibraryStore(app, WatchProfile(UUID.randomUUID(), profile.name))
        other.subtitleStyle = custom.copy(color = SubtitleColor.WHITE)
        val store = LibraryStore(app, profile)
        store.subtitleStyle = custom
        assertTrue(store.deleteProfileData())
        assertEquals(SubtitleStyle(), store.subtitleStyle)
        assertEquals(SubtitleStyle(), LibraryStore(app, profile).subtitleStyle)
        assertEquals(custom.copy(color = SubtitleColor.WHITE), other.subtitleStyle)
    }

    @Test fun malformedValuesFallBackIndividuallyWithoutRewritingTheFile() {
        val saved = app.getSharedPreferences(profile.storageName("library"), 0)
        saved.edit().putInt("subtitleSize", 99).putString("subtitleBackground", "invalid")
            .putInt("subtitleOpacity", 51).putString("subtitleColor", "unknown")
            .putBoolean("subtitleOutline", false).putLong("subtitlePosition", 7).apply()
        val store = LibraryStore(app, profile)
        assertEquals(SubtitleStyle(outline = false), store.subtitleStyle)
        assertEquals(1, store.subtitleSize)
        assertTrue(store.subtitleBackground)
        assertEquals(51, saved.getInt("subtitleOpacity", 0))
    }

    @Test fun malformedNumericAndBooleanTypesDoNotDiscardValidColorAndPosition() {
        val store = LibraryStore(app, profile)
        store.subtitleStyle = custom
        app.getSharedPreferences(profile.storageName("library"), 0).edit()
            .putString("subtitleSize", "2").putBoolean("subtitleOpacity", false)
            .putInt("subtitleOutline", 0).apply()
        assertEquals(custom.copy(size = 1, opacity = 70, outline = true), store.subtitleStyle)
    }
}

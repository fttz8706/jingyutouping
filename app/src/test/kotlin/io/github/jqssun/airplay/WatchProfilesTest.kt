// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchProfilesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val registry = WatchProfiles(app)
    private val original = WatchProfile.DEFAULT

    private suspend fun rejected(operation: suspend () -> Unit) {
        try {
            operation()
            fail("Operation should have been rejected")
        } catch (_: ProfileFailure) { }
    }

    @Test fun legacyAndNewOwnersSurviveRenamesAndReopening() = runBlocking {
        val old = LibraryStore(app)
        old.autoplay = true
        assertEquals(listOf(original), registry.snapshot().profiles)
        val family = registry.rename(original, "全家").active
        assertNull(family.id)
        assertTrue(LibraryStore(app, family).autoplay)
        val child = registry.create(" 小明 ").active
        assertEquals("小明", child.name)
        assertFalse(LibraryStore(app, child).autoplay)
        LibraryStore(app, child).record("film", 10_000, 100_000)
        val renamed = registry.rename(child, "阿明").active
        assertEquals(child.id, renamed.id)
        assertEquals(renamed, WatchProfiles(app).snapshot().active)
        assertEquals(10_000L, LibraryStore(app, renamed).point("film"))
        assertEquals(family, registry.switch(family).active)
        assertEquals(0L, old.point("film"))
        assertTrue(old.autoplay)
    }

    @Test fun namesAreBoundedUniqueAndIndependentOfStoragePaths() = runBlocking {
        for (name in listOf("", "   ", "新\n档案", "a".repeat(WatchProfiles.MAX_NAME + 1), original.name)) {
            rejected { registry.create(name) }
        }
        val first = registry.create("TV").active
        rejected { registry.create(" tv ") }
        rejected { registry.rename(original, "TV") }
        val path = registry.rename(first, "../电影").active
        assertEquals(first.storageName("library"), path.storageName("library"))
        assertFalse('/' in path.storageName("library"))
        repeat(WatchProfiles.MAX_PROFILES - 2) { registry.create("家人$it") }
        val full = registry.snapshot()
        assertEquals(WatchProfiles.MAX_PROFILES, full.profiles.size)
        rejected { registry.create("另一个") }
        assertEquals(full, registry.snapshot())
    }

    @Test fun defaultCurrentAndStaleTargetsAreProtected() = runBlocking {
        val first = registry.create("家人").active
        rejected { registry.delete(original) }
        rejected { registry.delete(first) }
        val renamed = registry.rename(first, "小朋友").active
        registry.switch(original)
        rejected { registry.switch(first) }
        rejected { registry.delete(first) }
        registry.delete(renamed)
        val replacement = registry.create(renamed.name).active
        assertNotEquals(renamed.id, replacement.id)
        rejected { registry.switch(renamed) }
        rejected { registry.rename(renamed, "旧数据") }
        assertEquals(replacement, registry.snapshot().active)
    }

    @Test fun competingCreatorsCannotPublishTheSameNameTwice() = runBlocking {
        val results = listOf(registry, WatchProfiles(app)).map { instance ->
            async { try { instance.create("父母").active } catch (_: ProfileFailure) { null } }
        }.awaitAll()
        val state = registry.snapshot()
        assertEquals(results.filterNotNull().single(), state.active)
        assertEquals(2, state.profiles.size)
    }

    @Test fun invalidActiveIdCannotFallBackToTheOriginalLogin() {
        val prefs = app.getSharedPreferences("watch_profiles_v1", 0)
        prefs.edit().putString("active", "missing").putString("original", "默认档案").apply()
        assertThrows(ProfileFailure::class.java) { registry.snapshot() }
        prefs.edit().putString("active", "original").putString("../other", "破损记录").apply()
        assertThrows(ProfileFailure::class.java) { registry.snapshot() }
    }
}

package com.freedata.reader

import androidx.core.content.FileProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupTest {

    @Test fun applicationLaunches() {
        val app = RuntimeEnvironment.getApplication()
        // The real app starts a foreground sync service; keep the unit test off the network.
        app.getSharedPreferences("sync", 0).edit().putBoolean("enabled", false).commit()
        assertEquals("The Drifters", app.getString(R.string.app_name))
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNotNull(controller.get())
        controller.pause().stop().destroy()
    }

    @Test fun providerConfigurationMeetsAndroidXSecurityRequirements() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.resolveContentProvider("com.freedata.reader.files", 0) ?: error("Provider missing")
        assertFalse(info.exported)
        assertTrue(info.grantUriPermissions)
        val provider = FileProvider()
        provider.attachInfo(app, info)
    }

    /** The engine has to be able to run without any UI at all. */
    @Test fun aSyncPassNeedsNoActivity() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        Store(app).use { store -> store.addSource("https://www.facebook.com/alpha") }
        val store = Store(app)
        val outcome = SyncEngine.runOnce(
            app, store,
            discover = { emptyList() },
            meta = { error("not reached") })
        assertEquals(0, outcome.newChapters)
        assertTrue(outcome.report != null)
        store.close()
    }

    /** A shared Facebook link must be accepted as a source rather than dropped silently. */
    @Test fun sharedLinkIsRecognisedAsASource() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase("reader.db")
        Store(app).use { store ->
            assertTrue(store.addSource("https://www.facebook.com/share/abc123"))
            assertFalse(store.addSource("https://example.com/share/abc123"))
        }
    }

    @Test fun everyScreenStringResolves() {
        val app = RuntimeEnvironment.getApplication()
        listOf(
            R.string.empty_library_working, R.string.sync_working, R.string.chapter_count,
            R.string.continue_reading, R.string.reader_empty, R.string.sync_title,
            R.string.sync_explanation, R.string.remove_series_info, R.string.rights_note,
        ).forEach { id ->
            assertTrue("string $id is empty", app.getString(id).isNotBlank())
        }
    }
}

private inline fun <T : android.database.sqlite.SQLiteOpenHelper, R> T.use(block: (T) -> R): R =
    try { block(this) } finally { close() }

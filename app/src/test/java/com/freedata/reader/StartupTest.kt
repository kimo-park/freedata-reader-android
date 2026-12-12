package com.freedata.reader

import androidx.core.content.FileProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupTest {
    @Test fun applicationLaunches() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("source_sync", 0).edit().putBoolean("enabled", false).commit()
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
}

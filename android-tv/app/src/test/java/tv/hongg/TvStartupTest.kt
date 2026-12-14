package tv.hongg

import android.content.Intent
import android.os.Looper
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "land-television-hdpi")
class TvStartupTest {
    @Test fun launcherStartsWithVerifiedAssets() {
        val app = RuntimeEnvironment.getApplication() as TvApplication
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setPackage(app.packageName)
        val launchers = app.packageManager.queryIntentActivities(intent, 0)
        assertEquals(MainActivity::class.java.name, launchers.single().activityInfo.name)
        assertTrue(app.services.store.rules.value.version > 0)
        val activity = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        try {
            shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS)
            assertTrue(activity.get().window.decorView.isAttachedToWindow)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    @Test fun librarySurvivesReopeningTheDatabase() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        fun open() = androidx.room.Room.databaseBuilder(app, TvDatabase::class.java, "reopen.db").build()
        val watch = Watch("samples/demo/mp4", 24000, 120000)
        val first = open()
        try {
            first.library().save(watch)
            first.library().put(Entry("history", "verified"))
        } finally {
            first.close()
        }
        val reopened = open()
        try {
            assertEquals(24000L, reopened.library().resume(watch.episode))
            assertEquals("verified", reopened.library().read("history"))
        } finally {
            reopened.close()
        }
    }
}

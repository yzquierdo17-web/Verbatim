package com.verbatim.recorder

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.verbatim.recorder.data.Bookmark
import com.verbatim.recorder.data.TranscriptSegment
import com.verbatim.recorder.audio.PcmMath
import com.verbatim.recorder.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

/**
 * Walks through the main screens on whatever device the emulator is (phone, tablet,
 * foldable), checks nothing crashes, and saves screenshots for review and the Play listing.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val permissions: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val outDir by lazy { File(ctx.getExternalFilesDir(null), "screenshots").apply { mkdirs() } }
    private val device by lazy {
        val dm = ctx.resources.displayMetrics
        val w = (dm.widthPixels / dm.density).toInt()
        when { w >= 840 -> "tablet"; w >= 600 -> "foldable"; else -> "phone" }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(700)
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(outDir, "${device}_$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(text: String) {
        compose.onAllNodesWithText(text).onFirst().performClick()
        compose.waitForIdle()
    }

    /** A few realistic recordings so the screens aren't empty. */
    private fun seed() {
        val lib = Graph.library
        lib.awaitLoaded()
        if (lib.items.value.any { it.title == "Budget review · Mike" }) return
        val samples = listOf(
            Triple("Budget review · Mike", "Meeting", 34),
            Triple("Lecture 7: Neural networks", "Lecture", 52),
            Triple("Idea for the app launch", "Memo", 8),
            Triple("Interview with Sarah", "Interview", 21),
        )
        samples.forEachIndexed { n, (title, preset, seconds) ->
            val rate = 16000
            val pcm = File(ctx.cacheDir, "seed$n.pcm")
            FileOutputStream(pcm).use { out ->
                val buf = ByteArray(rate * 2)
                for (s in 0 until seconds) {
                    for (i in 0 until rate) {
                        val t = s + i / rate.toDouble()
                        // Speech-like bursts: syllables every ~0.25 s, pauses every few seconds
                        val env = if ((t % 4.0) > 3.2) 0.02 else 0.4 + 0.6 * sin(t * 2 * PI * 4).coerceAtLeast(0.0)
                        val v = (env * 9000 * (sin(2 * PI * 180 * t) + 0.5 * sin(2 * PI * 360 * t))).toInt().coerceIn(-32768, 32767)
                        buf[2 * i] = (v and 0xff).toByte(); buf[2 * i + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    out.write(buf)
                }
            }
            val id = "seed_$n"
            val dest = File(lib.dir, "$id.wav")
            FileOutputStream(dest).use { out -> out.write(PcmMath.wavHeader(pcm.length(), rate, 1)); pcm.inputStream().use { it.copyTo(out) } }
            pcm.delete()
            lib.importFile(dest, id, title, preset)
            lib.update(id) {
                it.copy(
                    createdAt = System.currentTimeMillis() - n * 26L * 3600 * 1000,
                    preset = preset,
                    starred = n == 0,
                    tags = if (n == 0) listOf("finance", "q3") else emptyList(),
                    color = n % 3,
                    bookmarks = listOf(Bookmark(6000, "Important"), Bookmark(19000, "Follow up")),
                )
            }
        }
        val segs = listOf(
            TranscriptSegment(0, 4000, "Thanks everyone for joining the budget review.", 0),
            TranscriptSegment(4000, 9000, "Travel is about ten percent over plan this quarter.", 1),
            TranscriptSegment(9000, 15000, "We decided to cut travel spending and move two trips online.", 0),
            TranscriptSegment(15000, 21000, "Mike will send the revised budget to finance by Friday.", 1),
            TranscriptSegment(21000, 28000, "Marketing spend stays the same until the launch in March.", 0),
            TranscriptSegment(28000, 33000, "Great, let's review again next month.", 1),
        )
        lib.update("seed_0") {
            it.copy(
                segments = segs,
                transcript = segs.joinToString(" ") { s -> s.text },
                speakerNames = mapOf(0 to "Ana", 1 to "Mike"),
                summary = listOf("Travel is 10% over plan; two trips move online.", "Marketing spend unchanged until the March launch.", "Revised budget goes to finance on Friday."),
                actionItems = listOf("Mike: send revised budget to finance by Friday.", "Review the budget again next month."),
                keywords = listOf("budget", "travel", "marketing"),
                titleEdited = true,
            )
        }
    }

    @Test
    fun walkThroughScreens() {
        Graph.settings.setOnboarded(false)
        Graph.settings.setThemeMode("dark")
        Graph.settings.setAppLock(false)
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            shot("01_welcome")
            tap("Skip")
            shot("02_record")
            tap("Library")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Budget review · Mike").fetchSemanticsNodes().isNotEmpty() }
            shot("03_library")
            tap("Budget review · Mike")
            shot("04_player")
            it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
            tap("Settings")
            shot("05_settings")
            Graph.settings.setThemeMode("light")
            tap("Library")
            shot("06_library_light")
            Graph.settings.setThemeMode("dark")
        }
    }

    /** The same screens in Arabic (right-to-left) and Spanish (longer words), to catch layout breakage. */
    @Test
    fun walkThroughTranslated() {
        if (Build.VERSION.SDK_INT < 33) return
        val lm = ctx.getSystemService(android.app.LocaleManager::class.java)
        Graph.settings.setOnboarded(true)
        Graph.settings.setThemeMode("dark")
        Graph.settings.setAppLock(false)
        seed()
        try {
            for (tag in listOf("ar", "es")) {
                lm.applicationLocales = android.os.LocaleList.forLanguageTags(tag)
                Thread.sleep(1500)
                val conf = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
                val res = ctx.createConfigurationContext(conf).resources
                ActivityScenario.launch(MainActivity::class.java).use {
                    shot("${tag}_1_record")
                    tap(res.getString(R.string.nav_library))
                    compose.waitUntil(10_000) { compose.onAllNodesWithText("Budget review · Mike").fetchSemanticsNodes().isNotEmpty() }
                    shot("${tag}_2_library")
                    tap("Budget review · Mike")
                    shot("${tag}_3_player")
                    it.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
                    tap(res.getString(R.string.nav_settings))
                    shot("${tag}_4_settings")
                }
            }
        } finally {
            lm.applicationLocales = android.os.LocaleList.getEmptyLocaleList()
        }
    }
}

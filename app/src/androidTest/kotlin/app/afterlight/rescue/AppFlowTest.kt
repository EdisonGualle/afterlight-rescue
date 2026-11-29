package app.afterlight.rescue

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * End-to-end UI on real Android (emulator or phone). Radio permissions are granted so the relay's
 * foreground service and Nearby start for real; SMS and calls are not granted.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    private val permissions = GrantPermissionRule.grant(
        *buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray(),
    )

    /** Every test starts from a clean phone: no role, no SOS, no keys. Runs before the activity launches. */
    private val cleanState = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<AfterlightApp>()
            runBlocking {
                app.meshRuntime.stop().join()
                app.meshRuntime.eraseAll().join()
            }
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(permissions).around(cleanState).around(compose)

    private fun openRealModeAsPerson() {
        compose.onNodeWithText("Real").performClick()
        compose.onNodeWithText("I may need help (person)").performScrollTo().performClick()
    }

    @Test
    fun pressingSosCountsDownThenSavesTheRequest() {
        openRealModeAsPerson()
        compose.onNodeWithText("SOS").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Sending SOS in", substring = true), 3_000)
        compose.waitUntilAtLeastOneExists(hasText("Saved on this phone: At", substring = true), 15_000)
    }

    @Test
    fun cancellingTheCountdownCreatesNoSos() {
        openRealModeAsPerson()
        compose.onNodeWithText("SOS").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Cancel"), 3_000)
        compose.onNodeWithText("Cancel").performClick()
        Thread.sleep(7_000)
        compose.waitForIdle()
        check(compose.onAllNodesWithTextCount("Saved on this phone", substring = true) == 0) { "an SOS was created after cancelling" }
    }

    @Test
    fun relayStartsAsForegroundServiceWithoutCrashing() {
        openRealModeAsPerson()
        compose.onNodeWithText("Turn on relay").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Relay on", substring = true), 10_000)
        compose.waitUntilAtLeastOneExists(hasText("node started as AL-", substring = true), 10_000)
        compose.onNodeWithText("Turn off relay").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Relay off"), 10_000)
    }

    @Test
    fun simulationShowsTheMetroScenarioToTheRescuer() {
        compose.onNodeWithText("A asks for help").performScrollTo().performClick()
        compose.onNodeWithText("A and B meet").performScrollTo().performClick()
        compose.onNodeWithText("B and C meet").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("SOS from Ana"), 5_000)
        compose.onNodeWithText("Received near \"Platform 2, Central station (simulated)\"", substring = true).performScrollTo()
        compose.onNodeWithText("No current position", substring = true).performScrollTo()
        compose.onNodeWithText("The app does not diagnose", substring = true).performScrollTo()
        compose.onNodeWithText("Follow up first").performScrollTo()
    }

    @Test
    fun watchPathAsksFirstAndNeedHelpCreatesTheSos() {
        val health = app.afterlight.rescue.health.HealthReader(ApplicationProvider.getApplicationContext())
        org.junit.Assume.assumeTrue(health.status() == app.afterlight.rescue.health.HealthStatus.AVAILABLE)
        org.junit.Assume.assumeTrue("the test reading exists only in debug builds", health.canWriteTestData())
        HealthAndQrTest.grantHealthPermissions()
        openRealModeAsPerson()
        compose.onNodeWithText("Watch monitoring").performScrollTo()
        // The watch switch is the first toggle on the screen (the consent checkbox comes later, in Setup).
        compose.onAllNodes(androidx.compose.ui.test.isToggleable()).onFirst().performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Debug build: write a 42 bpm test reading", substring = true), 10_000)
        compose.onNodeWithText("Debug build: write a 42 bpm test reading", substring = true).performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Automatic SOS in", substring = true), 10_000)
        compose.onAllNodes(hasText("I need help")).onFirst().performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Saved on this phone: At", substring = true), 10_000)
    }

    @Test
    fun peopleSectionShowsMyCodeAsQr() {
        openRealModeAsPerson()
        compose.onNodeWithText("My people").performScrollTo()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Pairing QR code")).performScrollTo()
        compose.onNodeWithText("Fingerprint:", substring = true).performScrollTo()
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String, substring: Boolean) =
        onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes().size
}

package app.afterlight.rescue

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.afterlight.rescue.data.RescuerPairing
import app.afterlight.rescue.health.HealthReader
import app.afterlight.rescue.health.HealthStatus
import app.afterlight.rescue.health.SIMULATED_SOURCE
import app.afterlight.rescue.identity.DeviceIdentity
import app.afterlight.rescue.ui.QrCodes
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class HealthAndQrTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun pairingQrDecodesToTheExactCode() {
        val identity = DeviceIdentity(context)
        val code = RescuerPairing(identity.signer.publicKey, identity.recipientKeys.publicKey).code()
        val bitmap = QrCodes.bitmap(code)
        val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        val decoded = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))).text
        assertEquals(code, decoded)
        assertEquals(RescuerPairing.parseOrNull(code)!!.fingerprint(), RescuerPairing.parseOrNull(decoded)!!.fingerprint())
    }

    @Test
    fun aReadingWrittenToHealthConnectIsReadBackWithItsMeasurementTime() = runBlocking {
        val health = HealthReader(context)
        assumeTrue("Health Connect not available on this device", health.status() == HealthStatus.AVAILABLE)
        // Writing test data exists only in debug builds; release builds never write health data.
        assumeTrue("not a debug build", health.canWriteTestData())
        grantHealthPermissions()
        assertTrue(health.hasReadPermissions())

        val at = Instant.now().minusSeconds(5)
        assertTrue(health.writeTestHeartRate(42, at))
        val samples = health.heartRateSince(at.minusSeconds(60))
        val sample = samples.firstOrNull { it.bpm == 42 && it.measuredAtMillis == at.toEpochMilli() }
        assertTrue("written sample not read back: $samples", sample != null)
        // The test reading was written by this app, so it is shown and sent as simulated data.
        assertEquals(SIMULATED_SOURCE, sample!!.source)
        assertTrue("arrival time is never before measurement", sample.ingestedAtMillis >= sample.measuredAtMillis)
    }

    companion object {
        fun grantHealthPermissions() {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val pkg = ApplicationProvider.getApplicationContext<Context>().packageName
            listOf(
                "android.permission.health.READ_HEART_RATE",
                "android.permission.health.READ_STEPS",
                "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND",
                HealthReader.WRITE_HEART_RATE,
            ).forEach { runCatching { automation.grantRuntimePermission(pkg, it) } }
        }
    }
}

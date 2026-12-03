package app.afterlight.rescue.health

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.StepsSample
import java.time.Instant
import java.time.ZoneOffset

enum class HealthStatus { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }

/**
 * Reads watch and phone data from Health Connect (lifesignal spec R4). Any watch that syncs to
 * Health Connect works: Wear OS, Samsung Health, Fitbit and others, each with its own sync delay.
 * Every sample keeps its measurement time and its arrival time (lastModifiedTime), so a late sync
 * is never shown as recent activity. Without Health Connect or permission the app works without data.
 */
class HealthReader(private val context: Context) {

    val readPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(StepsRecord::class),
    )

    /** Lets the relay keep reading while the screen is off, where Health Connect supports it. */
    val backgroundPermission: String = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

    fun status(): HealthStatus = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthStatus.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthStatus.NEEDS_UPDATE
        else -> HealthStatus.UNAVAILABLE
    }

    private fun client(): HealthConnectClient? = if (status() == HealthStatus.AVAILABLE) HealthConnectClient.getOrCreate(context) else null

    suspend fun hasReadPermissions(): Boolean = runCatching {
        client()?.permissionController?.getGrantedPermissions()?.containsAll(readPermissions) == true
    }.getOrDefault(false)

    /** Heart-rate samples measured after [since]. Empty when unavailable, not permitted or failing. */
    suspend fun heartRateSince(since: Instant): List<HeartRateSample> = runCatching {
        val client = client() ?: return emptyList()
        client.readRecords(ReadRecordsRequest(HeartRateRecord::class, TimeRangeFilter.after(since))).records.flatMap { record ->
            val arrived = record.metadata.lastModifiedTime.toEpochMilli()
            val source = sourceLabel(record.metadata.dataOrigin.packageName, context.packageName)
            record.samples.map { HeartRateSample(it.beatsPerMinute.toInt(), it.time.toEpochMilli(), arrived, source) }
        }
    }.getOrDefault(emptyList())

    /**
     * Step records from [since] on, newest first: one read returns at most one page (1,000 records),
     * so the latest activity is never cut off after a long incident. Empty when unavailable, not
     * permitted or failing.
     */
    suspend fun stepsSince(since: Instant): List<StepsSample> = runCatching {
        val client = client() ?: return emptyList()
        client.readRecords(ReadRecordsRequest(StepsRecord::class, TimeRangeFilter.after(since), ascendingOrder = false)).records.map {
            StepsSample(it.count.toInt(), it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.metadata.lastModifiedTime.toEpochMilli(), sourceLabel(it.metadata.dataOrigin.packageName, context.packageName))
        }
    }.getOrDefault(emptyList())

    /** True only in debug builds, which declare the write permission (src/debug/AndroidManifest.xml). */
    fun canWriteTestData(): Boolean = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Debug builds only: writes one heart-rate sample measured now, labelled as manual entry, so the
     * full watch path can be demonstrated and tested without a watch. Returns false if not allowed.
     */
    suspend fun writeTestHeartRate(bpm: Long, at: Instant = Instant.now()): Boolean = runCatching {
        if (!canWriteTestData()) return false
        val client = client() ?: return false
        val offset = ZoneOffset.systemDefault().rules.getOffset(at)
        client.insertRecords(
            listOf(
                HeartRateRecord(
                    startTime = at.minusSeconds(1),
                    startZoneOffset = offset,
                    endTime = at,
                    endZoneOffset = offset,
                    samples = listOf(HeartRateRecord.Sample(at, bpm)),
                    metadata = Metadata.manualEntry(),
                ),
            ),
        )
        true
    }.getOrDefault(false)

    companion object {
        const val WRITE_HEART_RATE = "android.permission.health.WRITE_HEART_RATE"
    }
}

/** Shown, and sent as SOS evidence, instead of this app's package name (clinical-safety: demo data is labelled). */
const val SIMULATED_SOURCE = "SIMULATED test reading"

/**
 * The source of a Health Connect sample: the app that wrote it. Only debug builds of this app write
 * samples ([HealthReader.writeTestHeartRate]), so a sample from this app is always a test reading.
 */
fun sourceLabel(originPackage: String, ownPackage: String): String =
    if (originPackage == ownPackage) SIMULATED_SOURCE else originPackage

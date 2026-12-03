package app.afterlight.rescue.notify

import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SosTrigger
import java.util.Locale

/** Texts of the family SMS. The Android caller loads them from string resources. */
data class FamilySmsTexts(
    /** For an SOS the person sent. %1$s name, %2$s SOS time, %3$s position sentence, %4$s emergency number. */
    val message: String,
    /** For an automatic SOS ("automatic: no response"). Same placeholders as [message]. */
    val automaticMessage: String,
    /** %1$s latitude, %2$s longitude, %3$d accuracy in metres, %4$s source, %5$s measurement time. */
    val position: String,
    val noPosition: String,
    val someone: String,
    val sourceGnss: String,
    val sourceNetwork: String,
    val sourceFixedNode: String,
)

/**
 * The one builder for the SMS to family contacts, used by the automatic escalation and by the
 * manual button (sos-management R8). Pure Kotlin, tested on the JVM.
 *
 * The position is the last known fix with its accuracy, source and measurement time, so the reader
 * can judge how old it is (clinical-safety steering). Numbers use [Locale.ROOT], so coordinates
 * read the same, with a dot as decimal separator, whatever the phone's language.
 *
 * An automatic SOS says so: the person did not send it, and nobody answered "Are you OK?".
 */
object FamilySms {
    fun compose(
        texts: FamilySmsTexts,
        trigger: SosTrigger,
        displayName: String,
        sosTimeText: String,
        emergencyNumber: String,
        fix: LocationFix?,
        formatTime: (Long) -> String,
    ): String {
        val position = fix?.let {
            String.format(
                Locale.ROOT,
                texts.position,
                coordinate(it.latitude),
                coordinate(it.longitude),
                it.accuracyMeters,
                sourceName(texts, it.source),
                formatTime(it.measuredAtMillis),
            )
        } ?: texts.noPosition
        val template = when (trigger) {
            SosTrigger.MANUAL -> texts.message
            SosTrigger.AUTOMATIC_NO_RESPONSE -> texts.automaticMessage
        }
        return String.format(Locale.ROOT, template, displayName.ifBlank { texts.someone }, sosTimeText, position, emergencyNumber)
    }

    /** Five decimals is about one metre, finer than any phone fix. */
    fun coordinate(degrees: Double): String = String.format(Locale.ROOT, "%.5f", degrees)

    private fun sourceName(texts: FamilySmsTexts, source: LocationSource): String = when (source) {
        LocationSource.GNSS -> texts.sourceGnss
        LocationSource.NETWORK -> texts.sourceNetwork
        LocationSource.FIXED_NODE -> texts.sourceFixedNode
    }
}

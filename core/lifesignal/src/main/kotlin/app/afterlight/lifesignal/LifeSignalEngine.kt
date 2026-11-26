package app.afterlight.lifesignal

import app.afterlight.protocol.SosTrigger

enum class Answer { OK, NEED_HELP, LATER }

data class UserAnswer(val answer: Answer, val atMillis: Long)

/** [ingestedAtMillis] is when the phone received the sample. Decisions use [measuredAtMillis] only. */
data class HeartRateSample(val bpm: Int, val measuredAtMillis: Long, val ingestedAtMillis: Long, val source: String)

data class StepsSample(val count: Int, val startMillis: Long, val endMillis: Long, val ingestedAtMillis: Long, val source: String)

data class ShakingEvent(val atMillis: Long, val peakMilliG: Int)

data class WellbeingSettings(
    val lowBpm: Int = 45,
    val highBpm: Int = 150,
    /** A heart-rate sample older than this is "no recent data", never an alarm. */
    val freshnessMillis: Long = 10 * MINUTE,
    val countdownMillis: Long = DEFAULT_COUNTDOWN_MILLIS,
    val postponeMillis: Long = 15 * MINUTE,
    /** A sample that arrived this long after it was measured is labelled "late sync". */
    val lateSyncMillis: Long = 30 * MINUTE,
    /** Shaking older than this is no longer shown. */
    val shakingWindowMillis: Long = 60 * MINUTE,
) {
    init {
        require(lowBpm in 20 until highBpm) { "lowBpm must be at least 20 and below highBpm" }
        require(highBpm <= 250) { "highBpm must be at most 250" }
        require(countdownMillis in MIN_COUNTDOWN_MILLIS..MAX_COUNTDOWN_MILLIS) { "countdown must be 30 s to 10 min" }
        require(freshnessMillis > 0 && postponeMillis > 0 && lateSyncMillis > 0 && shakingWindowMillis > 0)
    }

    companion object {
        const val MINUTE = 60_000L
        const val DEFAULT_COUNTDOWN_MILLIS = 120_000L
        const val MIN_COUNTDOWN_MILLIS = 30_000L
        const val MAX_COUNTDOWN_MILLIS = 10 * MINUTE
    }
}

/**
 * Everything the engine looks at. The caller owns the state: it sets [questionAskedAtMillis] when it
 * shows "Are you OK?", records [lastAnswer], and sets [sosAlreadySent] once an SOS exists.
 */
data class WellbeingInput(
    /** Time of the SOS or check-in used as the reference for "after the incident". */
    val incidentAtMillis: Long? = null,
    val questionAskedAtMillis: Long? = null,
    val lastAnswer: UserAnswer? = null,
    val heartRate: List<HeartRateSample> = emptyList(),
    val steps: List<StepsSample> = emptyList(),
    val shaking: List<ShakingEvent> = emptyList(),
    val sosAlreadySent: Boolean = false,
)

enum class WellbeingStatus { CONFIRMED_BY_USER, HELP_REQUESTED, POSTPONED, UNCONFIRMED }

sealed interface Action {
    data object None : Action
    data object AskAreYouOk : Action
    data class Countdown(val remainingMillis: Long) : Action
    data class SendSos(val trigger: SosTrigger) : Action
}

/** Orders a rescuer's inbox. It ranks cases for human follow-up; it says nothing about health. */
enum class RiskLevel { LOW, MEDIUM, HIGH }

enum class FindingKind {
    USER_ANSWER,
    HEART_RATE_OUT_OF_RANGE,
    HEART_RATE_IN_RANGE,
    NO_RECENT_HEART_RATE,
    NO_HEART_RATE_DATA,
    ACTIVITY_AFTER_INCIDENT,
    NO_ANSWER_YET,
    LATE_SYNC,
    STRONG_SHAKING,
}

/** One piece of evidence. [ageMillis] is always now minus the measurement time. */
data class Finding(val kind: FindingKind, val measuredAtMillis: Long?, val ageMillis: Long?, val detail: String)

data class Assessment(
    val status: WellbeingStatus,
    val action: Action,
    val risk: RiskLevel,
    val findings: List<Finding>,
)

/**
 * Deterministic wellbeing rules (lifesignal-engine spec R1–R7, clinical-safety steering).
 *
 * - Only the person's own answer confirms anything.
 * - An automatic SOS needs a fresh out-of-range heart-rate reading AND an unanswered question
 *   whose countdown has ended.
 * - Missing or old data never starts a countdown. Inactivity and shaking never trigger an SOS.
 */
object LifeSignalEngine {

    fun evaluate(input: WellbeingInput, settings: WellbeingSettings, nowMillis: Long): Assessment {
        val findings = mutableListOf<Finding>()

        val latestHr = input.heartRate.filter { it.measuredAtMillis <= nowMillis }.maxByOrNull { it.measuredAtMillis }
        val freshHr = latestHr?.takeIf { nowMillis - it.measuredAtMillis <= settings.freshnessMillis }
        val outOfRange = freshHr != null && (freshHr.bpm < settings.lowBpm || freshHr.bpm > settings.highBpm)

        when {
            latestHr == null -> findings += Finding(FindingKind.NO_HEART_RATE_DATA, null, null, "No heart-rate data")
            freshHr == null -> findings += finding(FindingKind.NO_RECENT_HEART_RATE, latestHr.measuredAtMillis, nowMillis, "No heart-rate data since this time (${latestHr.source})")
            outOfRange -> findings += finding(FindingKind.HEART_RATE_OUT_OF_RANGE, freshHr.measuredAtMillis, nowMillis, "Heart rate ${freshHr.bpm} bpm, outside ${settings.lowBpm}-${settings.highBpm} (${freshHr.source})")
            else -> findings += finding(FindingKind.HEART_RATE_IN_RANGE, freshHr.measuredAtMillis, nowMillis, "Heart rate ${freshHr.bpm} bpm (${freshHr.source})")
        }
        latestHr?.takeIf { it.ingestedAtMillis - it.measuredAtMillis > settings.lateSyncMillis }?.let {
            findings += finding(FindingKind.LATE_SYNC, it.measuredAtMillis, nowMillis, "Heart-rate sample arrived late (late sync)")
        }

        input.incidentAtMillis?.let { incident ->
            input.steps
                .filter { it.startMillis >= incident && it.count > 0 && it.endMillis <= nowMillis }
                .maxByOrNull { it.endMillis }
                ?.let { sample ->
                    findings += finding(FindingKind.ACTIVITY_AFTER_INCIDENT, sample.endMillis, nowMillis, "Activity detected: ${sample.count} steps (${sample.source}); wellbeing still unconfirmed")
                    if (sample.ingestedAtMillis - sample.endMillis > settings.lateSyncMillis) {
                        findings += finding(FindingKind.LATE_SYNC, sample.endMillis, nowMillis, "Step sample arrived late (late sync)")
                    }
                }
        }

        input.shaking
            .filter { it.atMillis <= nowMillis && nowMillis - it.atMillis <= settings.shakingWindowMillis }
            .maxByOrNull { it.atMillis }
            ?.let { findings += finding(FindingKind.STRONG_SHAKING, it.atMillis, nowMillis, "Strong shaking measured by the phone") }

        // An answer counts only for the current question or incident, never for an earlier one.
        val reference = listOfNotNull(input.questionAskedAtMillis, input.incidentAtMillis).maxOrNull()
        val answer = input.lastAnswer?.takeIf { reference == null || it.atMillis >= reference }
        // A new out-of-range reading measured after an answer reopens the question.
        // "I'm OK" holds for postponeMillis; an out-of-range reading measured after that asks again.
        // "Later" is handled by its own retry time, and "I need help" always stands.
        val readingAfterAnswer = outOfRange && answer?.answer == Answer.OK &&
            freshHr!!.measuredAtMillis > answer.atMillis + settings.postponeMillis
        val effectiveAnswer = if (readingAfterAnswer) null else answer

        effectiveAnswer?.let {
            findings += finding(FindingKind.USER_ANSWER, it.atMillis, nowMillis, "Answer from the person: ${it.answer.label()}")
        }

        val (status, action) = when (effectiveAnswer?.answer) {
            Answer.NEED_HELP -> WellbeingStatus.HELP_REQUESTED to
                if (input.sosAlreadySent) Action.None else Action.SendSos(SosTrigger.MANUAL)
            Answer.OK -> WellbeingStatus.CONFIRMED_BY_USER to Action.None
            Answer.LATER -> {
                val retryAt = effectiveAnswer.atMillis + settings.postponeMillis
                val action = if (outOfRange && nowMillis >= retryAt && !input.sosAlreadySent) Action.AskAreYouOk else Action.None
                WellbeingStatus.POSTPONED to action
            }
            null -> WellbeingStatus.UNCONFIRMED to escalation(input, settings, nowMillis, outOfRange, readingAfterAnswer, findings)
        }

        val risk = when {
            status == WellbeingStatus.HELP_REQUESTED -> RiskLevel.HIGH
            status == WellbeingStatus.CONFIRMED_BY_USER -> RiskLevel.LOW
            outOfRange -> RiskLevel.HIGH
            input.incidentAtMillis != null -> RiskLevel.MEDIUM
            else -> RiskLevel.LOW
        }

        return Assessment(status, action, risk, findings.sortedByDescending { it.measuredAtMillis ?: Long.MIN_VALUE })
    }

    private fun escalation(
        input: WellbeingInput,
        settings: WellbeingSettings,
        nowMillis: Long,
        outOfRange: Boolean,
        reopened: Boolean,
        findings: MutableList<Finding>,
    ): Action {
        if (input.questionAskedAtMillis != null || input.incidentAtMillis != null) {
            val since = input.questionAskedAtMillis ?: input.incidentAtMillis!!
            findings += finding(FindingKind.NO_ANSWER_YET, since, nowMillis, "No answer from the person since this time")
        }
        if (!outOfRange || input.sosAlreadySent) return Action.None
        val asked = input.questionAskedAtMillis
        // A question asked before the answer that this new reading reopened does not count.
        if (asked == null || (reopened && asked <= input.lastAnswer!!.atMillis)) return Action.AskAreYouOk
        val elapsed = nowMillis - asked
        return if (elapsed < settings.countdownMillis) {
            Action.Countdown(settings.countdownMillis - elapsed)
        } else {
            Action.SendSos(SosTrigger.AUTOMATIC_NO_RESPONSE)
        }
    }

    private fun finding(kind: FindingKind, measuredAt: Long, now: Long, detail: String) =
        Finding(kind, measuredAt, now - measuredAt, detail)

    private fun Answer.label() = when (this) {
        Answer.OK -> "\"I'm OK\""
        Answer.NEED_HELP -> "\"I need help\""
        Answer.LATER -> "\"Later\""
    }
}

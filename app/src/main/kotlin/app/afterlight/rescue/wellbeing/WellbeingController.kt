package app.afterlight.rescue.wellbeing

import app.afterlight.lifesignal.Action
import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.Assessment
import app.afterlight.lifesignal.FindingKind
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.LifeSignalEngine
import app.afterlight.lifesignal.RiskLevel
import app.afterlight.lifesignal.StepsSample
import app.afterlight.lifesignal.UserAnswer
import app.afterlight.lifesignal.WellbeingInput
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.lifesignal.WellbeingStatus
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.data.truncateUtf8

/** Persisted between ticks and app restarts. */
data class WellbeingMemory(
    val questionAskedAtMillis: Long? = null,
    val answer: UserAnswer? = null,
    /**
     * End of the last episode. Readings measured at or before this time were already handled (an
     * SOS was created or was active, or a question's countdown ended without one), so they never
     * start a new question.
     */
    val handledUntilMillis: Long? = null,
)

/** The person's own SOS while it is stored, unexpired and not yet confirmed by a rescuer. */
data class ActiveSos(val createdAtMillis: Long, val trigger: SosTrigger)

/** What the app must do after one evaluation. */
sealed interface WellbeingEffect {
    data object None : WellbeingEffect
    data object ShowQuestion : WellbeingEffect
    data class UpdateCountdown(val secondsLeft: Long) : WellbeingEffect
    data class CreateSos(val trigger: SosTrigger, val evidence: List<Evidence>) : WellbeingEffect

    /** A reading needs the question, but the phone cannot show it. Nothing is sent. */
    data object CannotAsk : WellbeingEffect
}

data class WellbeingStep(val memory: WellbeingMemory, val effect: WellbeingEffect, val assessment: Assessment)

/**
 * The real-mode wellbeing loop around [LifeSignalEngine] (lifesignal spec R2, R6). Pure: the app
 * feeds watch and step samples, its own active SOS and the clock, and applies the returned effect.
 *
 * - An out-of-range fresh reading shows "Are you OK?" once and starts the countdown.
 * - "I'm OK" stops it; "I need help" creates a manual SOS at once.
 * - Only when the countdown ends without an answer does it create an automatic SOS, with the
 *   reading as evidence. Old or missing data never starts anything.
 * - Steps are evidence only: activity after the incident ([incidentAt]) becomes a finding, and
 *   never asks, counts down, sends or confirms anything.
 * - [canAsk] is false when the phone cannot show the question (notifications off). Silence then
 *   proves nothing, so no automatic SOS is created and any open question is forgotten, so a later
 *   tick never counts down from a question the person did not see (clinical-safety steering).
 * - One question and one answer lead to at most one SOS. An SOS (created here, by the button or by
 *   a check-in) ends the episode, and so does a countdown that ends with the reading back in range.
 *   Afterwards only readings measured later can start a new question, so an old question, an old
 *   "I need help" or an old reading never sends another SOS once the first one is acknowledged or
 *   expires.
 */
class WellbeingController(private val settings: WellbeingSettings = WellbeingSettings()) {

    /**
     * Reference time for "activity after the incident" (lifesignal R2.1): the creation time of the
     * person's own active SOS, otherwise the time "Are you OK?" was asked, otherwise none.
     */
    fun incidentAt(memory: WellbeingMemory, activeSos: ActiveSos?): Long? =
        activeSos?.createdAtMillis ?: settled(memory).questionAskedAtMillis

    fun evaluate(
        memory: WellbeingMemory,
        heartRate: List<HeartRateSample>,
        steps: List<StepsSample>,
        activeSos: ActiveSos?,
        canAsk: Boolean,
        nowMillis: Long,
    ): WellbeingStep {
        val current = settled(memory)
        val unhandled = unhandled(current, heartRate)
        val assessment = LifeSignalEngine.evaluate(
            WellbeingInput(
                incidentAtMillis = incidentAt(current, activeSos),
                questionAskedAtMillis = current.questionAskedAtMillis,
                lastAnswer = current.answer,
                heartRate = unhandled,
                steps = steps,
                sosAlreadySent = activeSos != null,
            ),
            settings,
            nowMillis,
        )
        if (activeSos != null) return WellbeingStep(WellbeingMemory(handledUntilMillis = nowMillis), WellbeingEffect.None, duringSos(assessment, activeSos.trigger))
        if (!canAsk) {
            val effect = if (assessment.action == Action.None) WellbeingEffect.None else WellbeingEffect.CannotAsk
            return WellbeingStep(current.copy(questionAskedAtMillis = null), effect, assessment)
        }
        return when (val action = assessment.action) {
            Action.AskAreYouOk -> WellbeingStep(current.copy(questionAskedAtMillis = nowMillis), WellbeingEffect.ShowQuestion, assessment)
            is Action.Countdown -> WellbeingStep(current, WellbeingEffect.UpdateCountdown((action.remainingMillis + 999) / 1000), assessment)
            is Action.SendSos -> WellbeingStep(WellbeingMemory(handledUntilMillis = nowMillis), WellbeingEffect.CreateSos(action.trigger, evidenceFrom(unhandled, nowMillis)), assessment)
            Action.None -> WellbeingStep(if (countdownEndedUnanswered(current, nowMillis)) WellbeingMemory(handledUntilMillis = nowMillis) else current, WellbeingEffect.None, assessment)
        }
    }

    /** Records the person's answer. "I need help" must create the SOS right away, not on the next tick. */
    fun answer(memory: WellbeingMemory, answer: Answer, samples: List<HeartRateSample>, nowMillis: Long): Pair<WellbeingMemory, WellbeingEffect> {
        if (answer == Answer.NEED_HELP) {
            // The SOS is this answer's only effect: nothing stored can send it a second time.
            return WellbeingMemory(handledUntilMillis = nowMillis) to WellbeingEffect.CreateSos(SosTrigger.MANUAL, evidenceFrom(unhandled(memory, samples), nowMillis))
        }
        return memory.copy(answer = UserAnswer(answer, nowMillis)) to WellbeingEffect.None
    }

    /** The question is open while asked, unanswered, and no SOS exists yet. */
    fun questionOpen(memory: WellbeingMemory, sosActive: Boolean): Boolean {
        val asked = memory.questionAskedAtMillis ?: return false
        val answeredAfter = memory.answer?.let { it.atMillis >= asked } == true
        return !answeredAfter && !sosActive
    }

    /**
     * Earlier builds also stored "I need help". Its SOS was created when it was given, so here it
     * only ends that episode, as [answer] does now.
     */
    private fun settled(memory: WellbeingMemory): WellbeingMemory {
        val help = memory.answer?.takeIf { it.answer == Answer.NEED_HELP } ?: return memory
        return WellbeingMemory(handledUntilMillis = maxOf(help.atMillis, memory.handledUntilMillis ?: help.atMillis))
    }

    /**
     * While the person's own SOS is active. A manual SOS (the SOS button or "I need help") is their
     * own request, so the status says so and their silence since is not reported as "no answer".
     * An automatic SOS stays unconfirmed.
     */
    private fun duringSos(assessment: Assessment, trigger: SosTrigger): Assessment = when (trigger) {
        SosTrigger.MANUAL -> assessment.copy(
            status = WellbeingStatus.HELP_REQUESTED,
            risk = RiskLevel.HIGH,
            findings = assessment.findings.filter { it.kind != FindingKind.NO_ANSWER_YET },
        )
        SosTrigger.AUTOMATIC_NO_RESPONSE -> assessment
    }

    private fun unhandled(memory: WellbeingMemory, samples: List<HeartRateSample>): List<HeartRateSample> =
        memory.handledUntilMillis?.let { until -> samples.filter { it.measuredAtMillis > until } } ?: samples

    /** The question went unanswered and its countdown ended without an SOS: the reading was back in range or gone. */
    private fun countdownEndedUnanswered(memory: WellbeingMemory, nowMillis: Long): Boolean {
        val asked = memory.questionAskedAtMillis ?: return false
        val answered = memory.answer?.let { it.atMillis >= asked } == true
        return !answered && nowMillis - asked >= settings.countdownMillis
    }

    private fun evidenceFrom(samples: List<HeartRateSample>, now: Long): List<Evidence> =
        samples.filter { it.measuredAtMillis <= now }.maxByOrNull { it.measuredAtMillis }
            ?.let { listOf(Evidence.HeartRate(it.bpm.coerceIn(0, Evidence.MAX_BPM), it.measuredAtMillis, truncateUtf8(it.source, Evidence.MAX_SOURCE_BYTES))) }
            .orEmpty()
}

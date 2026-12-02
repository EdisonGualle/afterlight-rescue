package app.afterlight.rescue.wellbeing

import app.afterlight.lifesignal.Action
import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.Assessment
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.LifeSignalEngine
import app.afterlight.lifesignal.UserAnswer
import app.afterlight.lifesignal.WellbeingInput
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.data.truncateUtf8

/** Persisted between ticks and app restarts. */
data class WellbeingMemory(
    val questionAskedAtMillis: Long? = null,
    val answer: UserAnswer? = null,
)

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
 * The real-mode wellbeing loop around [LifeSignalEngine] (lifesignal spec R6). Pure: the app
 * feeds watch samples and the clock, and applies the returned effect.
 *
 * - An out-of-range fresh reading shows "Are you OK?" once and starts the countdown.
 * - "I'm OK" stops it; "I need help" creates a manual SOS at once.
 * - Only when the countdown ends without an answer does it create an automatic SOS, with the
 *   reading as evidence. Old or missing data never starts anything.
 * - [canAsk] is false when the phone cannot show the question (notifications off). Silence then
 *   proves nothing, so no automatic SOS is created and any open question is forgotten, so a later
 *   tick never counts down from a question the person did not see (clinical-safety steering).
 */
class WellbeingController(private val settings: WellbeingSettings = WellbeingSettings()) {

    fun evaluate(memory: WellbeingMemory, samples: List<HeartRateSample>, sosActive: Boolean, canAsk: Boolean, nowMillis: Long): WellbeingStep {
        val assessment = LifeSignalEngine.evaluate(
            WellbeingInput(questionAskedAtMillis = memory.questionAskedAtMillis, lastAnswer = memory.answer, heartRate = samples, sosAlreadySent = sosActive),
            settings,
            nowMillis,
        )
        if (!canAsk) {
            val effect = if (assessment.action == Action.None) WellbeingEffect.None else WellbeingEffect.CannotAsk
            return WellbeingStep(memory.copy(questionAskedAtMillis = null), effect, assessment)
        }
        return when (val action = assessment.action) {
            Action.AskAreYouOk -> WellbeingStep(memory.copy(questionAskedAtMillis = nowMillis), WellbeingEffect.ShowQuestion, assessment)
            is Action.Countdown -> WellbeingStep(memory, WellbeingEffect.UpdateCountdown((action.remainingMillis + 999) / 1000), assessment)
            is Action.SendSos -> WellbeingStep(memory, WellbeingEffect.CreateSos(action.trigger, evidenceFrom(samples, nowMillis)), assessment)
            Action.None -> WellbeingStep(memory, WellbeingEffect.None, assessment)
        }
    }

    /** Records the person's answer. "I need help" must create the SOS right away, not on the next tick. */
    fun answer(memory: WellbeingMemory, answer: Answer, samples: List<HeartRateSample>, nowMillis: Long): Pair<WellbeingMemory, WellbeingEffect> {
        val updated = memory.copy(answer = UserAnswer(answer, nowMillis))
        val effect = if (answer == Answer.NEED_HELP) WellbeingEffect.CreateSos(SosTrigger.MANUAL, evidenceFrom(samples, nowMillis)) else WellbeingEffect.None
        return updated to effect
    }

    /** The question is open while asked, unanswered, and no SOS exists yet. */
    fun questionOpen(memory: WellbeingMemory, sosActive: Boolean): Boolean {
        val asked = memory.questionAskedAtMillis ?: return false
        val answeredAfter = memory.answer?.let { it.atMillis >= asked } == true
        return !answeredAfter && !sosActive
    }

    private fun evidenceFrom(samples: List<HeartRateSample>, now: Long): List<Evidence> =
        samples.filter { it.measuredAtMillis <= now }.maxByOrNull { it.measuredAtMillis }
            ?.let { listOf(Evidence.HeartRate(it.bpm.coerceIn(0, Evidence.MAX_BPM), it.measuredAtMillis, truncateUtf8(it.source, Evidence.MAX_SOURCE_BYTES))) }
            .orEmpty()
}

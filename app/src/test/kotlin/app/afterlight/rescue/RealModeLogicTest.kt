package app.afterlight.rescue

import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.notify.EmergencyNumbers
import app.afterlight.rescue.notify.EscalationContext
import app.afterlight.rescue.notify.EscalationPlanner
import app.afterlight.rescue.notify.EscalationState
import app.afterlight.rescue.notify.EscalationStep
import app.afterlight.rescue.wellbeing.WellbeingController
import app.afterlight.rescue.wellbeing.WellbeingEffect
import app.afterlight.rescue.wellbeing.WellbeingMemory
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

private const val NOW = 1_795_471_200_000L
private const val MIN = 60_000L

class RealModeLogicTest : FunSpec({
    val controller = WellbeingController()
    fun low(at: Long) = listOf(HeartRateSample(42, at, at, "watch"))

    /** The phone can show the question unless a test says otherwise. */
    fun eval(memory: WellbeingMemory, samples: List<HeartRateSample>, sosActive: Boolean, nowMillis: Long, canAsk: Boolean = true) =
        controller.evaluate(memory, samples, sosActive, canAsk, nowMillis)

    test("wellbeing: with notifications off a low reading neither asks nor sends") {
        val step = eval(WellbeingMemory(), low(NOW), sosActive = false, nowMillis = NOW, canAsk = false)
        step.effect shouldBe WellbeingEffect.CannotAsk
        step.memory.questionAskedAtMillis shouldBe null
    }

    test("wellbeing: a question the phone stopped showing never becomes an automatic SOS later") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val blocked = eval(asked, low(NOW + 2 * MIN), false, NOW + 2 * MIN, canAsk = false)
        blocked.effect shouldBe WellbeingEffect.CannotAsk
        blocked.memory.questionAskedAtMillis shouldBe null
        // Notifications come back: a new question and a new countdown, not an SOS.
        eval(blocked.memory, low(NOW + 3 * MIN), false, NOW + 3 * MIN).effect shouldBe WellbeingEffect.ShowQuestion
    }

    test("property: with notifications off nothing ever creates an SOS or shows a question") {
        val sample = Arb.bind(Arb.int(0..250), Arb.long(-3 * 60 * MIN..10 * MIN)) { bpm, offset ->
            HeartRateSample(bpm, NOW + offset, NOW + offset, "watch")
        }
        checkAll(Arb.list(sample, 0..5), Arb.long(-10 * MIN..10 * MIN).orNull(), Arb.boolean(), Arb.long(0L..10 * MIN)) { samples, askedOffset, sosActive, later ->
            val memory = WellbeingMemory(questionAskedAtMillis = askedOffset?.let { NOW + it })
            val step = eval(memory, samples, sosActive, NOW + later, canAsk = false)
            (step.effect is WellbeingEffect.CreateSos) shouldBe false
            step.effect shouldNotBe WellbeingEffect.ShowQuestion
            step.memory.questionAskedAtMillis shouldBe null
        }
    }

    test("wellbeing: low reading asks once, counts down, then sends an automatic SOS with the reading") {
        val first = eval(WellbeingMemory(), low(NOW), sosActive = false, nowMillis = NOW)
        first.effect shouldBe WellbeingEffect.ShowQuestion
        controller.questionOpen(first.memory, sosActive = false) shouldBe true

        val during = eval(first.memory, low(NOW + 30_000), false, NOW + 30_000)
        during.effect shouldBe WellbeingEffect.UpdateCountdown(90)

        val end = eval(first.memory, low(NOW + 2 * MIN), false, NOW + 2 * MIN)
        val sos = end.effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>()
        sos.trigger shouldBe SosTrigger.AUTOMATIC_NO_RESPONSE
        (sos.evidence.single() as Evidence.HeartRate).bpm shouldBe 42
    }

    test("wellbeing: \"I'm OK\" closes the question and nothing is sent") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (answered, effect) = controller.answer(asked, Answer.OK, low(NOW), NOW + 10_000)
        effect shouldBe WellbeingEffect.None
        controller.questionOpen(answered, false) shouldBe false
        eval(answered, low(NOW + 2 * MIN), false, NOW + 2 * MIN).effect shouldBe WellbeingEffect.None
    }

    test("wellbeing: \"I need help\" creates a manual SOS at once") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (_, effect) = controller.answer(asked, Answer.NEED_HELP, low(NOW), NOW + 5_000)
        effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>().trigger shouldBe SosTrigger.MANUAL
    }

    test("wellbeing: no data or old data never asks, and an existing SOS stops the escalation") {
        eval(WellbeingMemory(), emptyList(), false, NOW).effect shouldBe WellbeingEffect.None
        eval(WellbeingMemory(), low(NOW - 60 * MIN), false, NOW).effect shouldBe WellbeingEffect.None
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        eval(asked, low(NOW + 2 * MIN), sosActive = true, nowMillis = NOW + 2 * MIN).effect shouldBe WellbeingEffect.None
    }

    fun ctx(trigger: SosTrigger = SosTrigger.MANUAL, sms: Boolean = true, call: Boolean = true, family: Int = 1, active: Boolean = true, now: Long = NOW) =
        EscalationContext(active, trigger, family, sms, call, now)

    test("escalation: SMS first, retried after a minute until the network confirms it") {
        val fresh = EscalationState("s")
        EscalationPlanner.next(fresh, ctx()) shouldBe EscalationStep.SEND_SMS
        val tried = fresh.copy(lastSmsAttemptMillis = NOW)
        EscalationPlanner.next(tried, ctx(now = NOW + 30_000)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(tried, ctx(now = NOW + EscalationPlanner.SMS_RETRY_MILLIS)) shouldBe EscalationStep.SEND_SMS
    }

    test("escalation: only an automatic SOS calls, once, and only after the SMS") {
        val sent = EscalationState("s", smsSent = true)
        EscalationPlanner.next(sent, ctx(trigger = SosTrigger.MANUAL)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(sent, ctx(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE)) shouldBe EscalationStep.PLACE_CALL
        EscalationPlanner.next(sent.copy(callPlaced = true), ctx(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(EscalationState("s"), ctx(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE)) shouldBe EscalationStep.SEND_SMS
    }

    test("escalation: nothing without contacts, permission, or an active SOS") {
        EscalationPlanner.next(EscalationState("s"), ctx(family = 0)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(EscalationState("s"), ctx(sms = false)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(EscalationState("s"), ctx(active = false)) shouldBe EscalationStep.NONE
        EscalationPlanner.next(EscalationState("s", smsSent = true), ctx(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE, call = false)) shouldBe EscalationStep.NONE
    }

    test("emergency numbers: known countries, case-insensitive, 112 otherwise") {
        EmergencyNumbers.forCountry("ec") shouldBe "911"
        EmergencyNumbers.forCountry("EC") shouldBe "911"
        EmergencyNumbers.forCountry("co") shouldBe "123"
        EmergencyNumbers.forCountry("gb") shouldBe "999"
        EmergencyNumbers.forCountry("es") shouldBe "112"
        EmergencyNumbers.forCountry("pe") shouldBe EmergencyNumbers.FALLBACK
        EmergencyNumbers.forCountry(null) shouldBe EmergencyNumbers.FALLBACK
        EmergencyNumbers.forCountry("") shouldBe EmergencyNumbers.FALLBACK
        EmergencyNumbers.isValidOverride("105") shouldBe true
        EmergencyNumbers.isValidOverride("1") shouldBe false
        EmergencyNumbers.isValidOverride("12a") shouldBe false
    }
})

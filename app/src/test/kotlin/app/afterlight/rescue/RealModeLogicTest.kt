package app.afterlight.rescue

import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.FindingKind
import app.afterlight.lifesignal.HeartRateSample
import app.afterlight.lifesignal.StepsSample
import app.afterlight.lifesignal.UserAnswer
import app.afterlight.lifesignal.WellbeingSettings
import app.afterlight.lifesignal.WellbeingStatus
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import app.afterlight.rescue.health.SIMULATED_SOURCE
import app.afterlight.rescue.health.sourceLabel
import app.afterlight.rescue.notify.EmergencyNumbers
import app.afterlight.rescue.notify.EscalationContext
import app.afterlight.rescue.notify.EscalationPlanner
import app.afterlight.rescue.notify.EscalationState
import app.afterlight.rescue.notify.EscalationStep
import app.afterlight.rescue.wellbeing.ActiveSos
import app.afterlight.rescue.wellbeing.PendingSos
import app.afterlight.rescue.wellbeing.WellbeingController
import app.afterlight.rescue.wellbeing.WellbeingEffect
import app.afterlight.rescue.wellbeing.WellbeingMemory
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll

private const val NOW = 1_795_471_200_000L
private const val MIN = 60_000L

/**
 * One step of a random history: time passes, then a reading arrives (0), the person answers (1) or the app ticks (2, 3).
 * [created] is whether the app manages to create an SOS asked for at this step.
 */
private data class HistoryStep(val advanceMillis: Long, val kind: Int, val bpm: Int, val ageMillis: Long, val canAsk: Boolean, val sosActive: Boolean, val created: Boolean = true)

class RealModeLogicTest : FunSpec({
    val controller = WellbeingController()
    fun low(at: Long) = listOf(HeartRateSample(42, at, at, "watch"))

    /** The phone can show the question unless a test says otherwise. An active SOS here is a manual one created at [nowMillis]. */
    fun eval(memory: WellbeingMemory, samples: List<HeartRateSample>, sosActive: Boolean, nowMillis: Long, canAsk: Boolean = true) =
        controller.evaluate(memory, samples, emptyList(), if (sosActive) ActiveSos(nowMillis, SosTrigger.MANUAL) else null, canAsk, nowMillis)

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

    test("wellbeing: after an automatic SOS, its old question and reading never send another SOS") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val sent = eval(asked, low(NOW + 2 * MIN), false, NOW + 2 * MIN)
        sent.effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>()
        val during = eval(sent.memory, low(NOW + 2 * MIN), sosActive = true, nowMillis = NOW + 3 * MIN)
        during.effect shouldBe WellbeingEffect.None
        // A rescuer acknowledges the SOS, or it expires: the same reading starts nothing.
        eval(during.memory, low(NOW + 2 * MIN), sosActive = false, nowMillis = NOW + 4 * MIN).effect shouldBe WellbeingEffect.None
        // A new out-of-range reading asks first and starts a new countdown.
        eval(during.memory, low(NOW + 5 * MIN), sosActive = false, nowMillis = NOW + 5 * MIN).effect shouldBe WellbeingEffect.ShowQuestion
    }

    test("wellbeing: one \"I need help\" creates one SOS, never a second one after the first ends") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (afterHelp, effect) = controller.answer(asked, Answer.NEED_HELP, low(NOW), NOW + 5_000)
        effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>().trigger shouldBe SosTrigger.MANUAL
        eval(afterHelp, low(NOW), sosActive = false, nowMillis = NOW + 10 * MIN).effect shouldBe WellbeingEffect.None
        eval(afterHelp, emptyList(), sosActive = false, nowMillis = NOW + 10 * MIN).effect shouldBe WellbeingEffect.None
    }

    test("wellbeing: a countdown that ends with the reading back in range closes the question") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val backInRange = low(NOW) + HeartRateSample(70, NOW + MIN, NOW + MIN, "watch")
        val ended = eval(asked, backInRange, false, NOW + 2 * MIN)
        ended.effect shouldBe WellbeingEffect.None
        controller.questionOpen(ended.memory, sosActive = false) shouldBe false
        // An hour later a new low reading asks again instead of sending at once.
        eval(ended.memory, low(NOW + 60 * MIN), false, NOW + 60 * MIN).effect shouldBe WellbeingEffect.ShowQuestion
    }

    test("wellbeing: a question open when an SOS starts closes with it") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val during = eval(asked, low(NOW + MIN), sosActive = true, nowMillis = NOW + MIN)
        controller.questionOpen(during.memory, sosActive = false) shouldBe false
        eval(during.memory, low(NOW + 30 * MIN), sosActive = false, nowMillis = NOW + 30 * MIN).effect shouldBe WellbeingEffect.ShowQuestion
    }

    test("property: every automatic SOS follows its own unanswered question by a full countdown, and nothing else creates one") {
        val countdown = WellbeingSettings().countdownMillis
        val steps = Arb.bind(Arb.long(0L..5 * MIN), Arb.int(0..3), Arb.int(20..200), Arb.long(0L..15 * MIN), Arb.int(0..9), Arb.int(0..9)) { advance, kind, bpm, age, ask, sos ->
            HistoryStep(advance, kind, bpm, age, canAsk = ask != 0, sosActive = sos == 0)
        }
        checkAll(Arb.list(steps, 1..40)) { history ->
            var memory = WellbeingMemory()
            var samples = emptyList<HeartRateSample>()
            var now = NOW
            var shownAt: Long? = null
            for (step in history) {
                now += step.advanceMillis
                when (step.kind) {
                    0 -> samples = samples + HeartRateSample(step.bpm, now - step.ageMillis, now, "watch")
                    1 -> {
                        memory = controller.answer(memory, Answer.entries[step.bpm % Answer.entries.size], samples, now).first
                        shownAt = null
                    }
                    else -> {
                        val result = eval(memory, samples, step.sosActive, now, step.canAsk)
                        memory = result.memory
                        when (val effect = result.effect) {
                            WellbeingEffect.ShowQuestion -> shownAt = now
                            is WellbeingEffect.CreateSos -> {
                                effect.trigger shouldBe SosTrigger.AUTOMATIC_NO_RESPONSE
                                (now - shownAt.shouldNotBeNull() >= countdown) shouldBe true
                                shownAt = null
                            }
                            else -> Unit
                        }
                        // An active SOS or hidden notifications end the question.
                        if (step.sosActive || !step.canAsk) shownAt = null
                    }
                }
            }
        }
    }

    test("a reading written by this app is labelled as simulated; a watch app's reading keeps its name") {
        sourceLabel("app.afterlight.rescue", "app.afterlight.rescue") shouldBe SIMULATED_SOURCE
        sourceLabel("com.google.android.apps.fitness", "app.afterlight.rescue") shouldBe "com.google.android.apps.fitness"
        (SIMULATED_SOURCE.toByteArray().size <= Evidence.MAX_SOURCE_BYTES) shouldBe true
    }

    test("episode: an \"I need help\" that an earlier build stored never sends another SOS") {
        // Earlier builds also stored this answer. Its SOS was created when it was given.
        val legacy = WellbeingMemory(questionAskedAtMillis = NOW, answer = UserAnswer(Answer.NEED_HELP, NOW + 5_000))
        val step = eval(legacy, low(NOW), false, NOW + 5 * MIN)
        step.effect shouldBe WellbeingEffect.None
        step.memory shouldBe WellbeingMemory(handledUntilMillis = NOW + 5_000)
        // Only a reading measured later can start a new question, as after any other episode.
        eval(step.memory, low(NOW + 6 * MIN), false, NOW + 6 * MIN).effect shouldBe WellbeingEffect.ShowQuestion
    }

    // --- Steps and the incident time (lifesignal R2.1, R2.3, R4.1) ---

    // Times within the last 3 hours, so freshness, the countdown and the incident are all exercised.
    val arbTime = Arb.long(NOW - 180 * MIN..NOW)
    val arbHr = Arb.bind(Arb.int(0..250), arbTime, Arb.long(0L..120 * MIN)) { bpm, at, late -> HeartRateSample(bpm, at, at + late, "watch") }
    val arbSteps = Arb.bind(Arb.int(0..5000), arbTime, Arb.long(0L..30 * MIN), Arb.long(0L..120 * MIN)) { count, start, length, late ->
        StepsSample(count, start, start + length, start + length + late, "phone")
    }
    val arbMemory = Arb.bind(arbTime.orNull(), Arb.bind(Arb.enum<Answer>(), arbTime) { a, t -> UserAnswer(a, t) }.orNull(), arbTime.orNull()) { asked, answer, handled ->
        WellbeingMemory(asked, answer, handled)
    }
    val arbSos = Arb.bind(arbTime, Arb.enum<SosTrigger>()) { at, trigger -> ActiveSos(at, trigger) }

    test("steps: a sample starting at or after the incident is activity evidence with its source and measurement time; status stays unconfirmed") {
        // Without an SOS, the incident is the time "Are you OK?" was asked.
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        controller.incidentAt(asked, null) shouldBe NOW
        val walk = StepsSample(120, NOW, NOW + MIN, NOW + MIN, "Galaxy Watch")
        val step = controller.evaluate(asked, low(NOW), listOf(walk), null, true, NOW + 90_000)
        val activity = step.assessment.findings.single { it.kind == FindingKind.ACTIVITY_AFTER_INCIDENT }
        activity.detail shouldBe "Activity detected: 120 steps (Galaxy Watch); wellbeing still unconfirmed"
        activity.measuredAtMillis shouldBe NOW + MIN
        activity.ageMillis shouldBe 30_000
        step.assessment.status shouldBe WellbeingStatus.UNCONFIRMED
        // Evidence only: the countdown goes on as it would without steps.
        step.effect shouldBe WellbeingEffect.UpdateCountdown(30)

        // While the person's own SOS is active, its creation time is the incident.
        val sosAt = NOW + 2 * MIN
        val after = StepsSample(80, sosAt + MIN, sosAt + 2 * MIN, sosAt + 2 * MIN, "phone")
        val during = controller.evaluate(WellbeingMemory(handledUntilMillis = sosAt), emptyList(), listOf(after), ActiveSos(sosAt, SosTrigger.AUTOMATIC_NO_RESPONSE), true, sosAt + 3 * MIN)
        during.assessment.findings.single { it.kind == FindingKind.ACTIVITY_AFTER_INCIDENT }.measuredAtMillis shouldBe sosAt + 2 * MIN
        during.assessment.status shouldBe WellbeingStatus.UNCONFIRMED
    }

    test("steps: a sample starting before the incident, or any sample without an incident, is not activity after the incident") {
        val before = listOf(StepsSample(300, NOW - 1, NOW + MIN, NOW + MIN, "phone"))
        val asked = WellbeingMemory(questionAskedAtMillis = NOW)
        controller.evaluate(asked, emptyList(), before, null, true, NOW + 90_000).assessment.findings.none { it.kind == FindingKind.ACTIVITY_AFTER_INCIDENT } shouldBe true
        controller.incidentAt(WellbeingMemory(), null) shouldBe null
        controller.evaluate(WellbeingMemory(), emptyList(), before, null, true, NOW + 90_000).assessment.findings.none { it.kind == FindingKind.ACTIVITY_AFTER_INCIDENT } shouldBe true
    }

    test("property: arrival times change nothing but the late-sync label") {
        checkAll(arbMemory, Arb.list(arbHr, 0..4), Arb.list(arbSteps, 0..4), arbSos.orNull(), Arb.boolean(), Arb.long(0L..300 * MIN)) { memory, hr, steps, sos, canAsk, shift ->
            val original = controller.evaluate(memory, hr, steps, sos, canAsk, NOW)
            val shifted = controller.evaluate(
                memory,
                hr.map { it.copy(ingestedAtMillis = it.ingestedAtMillis + shift) },
                steps.map { it.copy(ingestedAtMillis = it.ingestedAtMillis + shift) },
                sos,
                canAsk,
                NOW,
            )
            shifted.effect shouldBe original.effect
            shifted.memory shouldBe original.memory
            shifted.assessment.status shouldBe original.assessment.status
            shifted.assessment.findings.filter { it.kind != FindingKind.LATE_SYNC } shouldBe original.assessment.findings.filter { it.kind != FindingKind.LATE_SYNC }
        }
    }

    test("property: steps alone never ask, count down or send an SOS, and steps never change what happens") {
        checkAll(arbMemory, Arb.list(arbHr, 0..4), Arb.list(arbSteps, 1..5), arbSos.orNull(), Arb.boolean()) { memory, hr, steps, sos, canAsk ->
            controller.evaluate(memory, emptyList(), steps, sos, canAsk, NOW).effect shouldBe WellbeingEffect.None
            val withSteps = controller.evaluate(memory, hr, steps, sos, canAsk, NOW)
            val withoutSteps = controller.evaluate(memory, hr, emptyList(), sos, canAsk, NOW)
            withSteps.effect shouldBe withoutSteps.effect
            withSteps.memory shouldBe withoutSteps.memory
            withSteps.assessment.status shouldBe withoutSteps.assessment.status
        }
    }

    test("active SOS: a manual SOS reads as a request for help, never as silence; an automatic one stays unconfirmed") {
        val sosAt = NOW - 5 * MIN
        val memory = WellbeingMemory(handledUntilMillis = sosAt)
        val manual = controller.evaluate(memory, low(NOW - MIN), emptyList(), ActiveSos(sosAt, SosTrigger.MANUAL), true, NOW)
        manual.effect shouldBe WellbeingEffect.None
        manual.assessment.status shouldBe WellbeingStatus.HELP_REQUESTED
        manual.assessment.findings.none { it.kind == FindingKind.NO_ANSWER_YET } shouldBe true
        // Pressing SOS answers no question, so no answer is reported either.
        manual.assessment.findings.none { it.kind == FindingKind.USER_ANSWER } shouldBe true

        val automatic = controller.evaluate(memory, low(NOW - MIN), emptyList(), ActiveSos(sosAt, SosTrigger.AUTOMATIC_NO_RESPONSE), true, NOW)
        automatic.effect shouldBe WellbeingEffect.None
        automatic.assessment.status shouldBe WellbeingStatus.UNCONFIRMED
        automatic.assessment.findings.single { it.kind == FindingKind.NO_ANSWER_YET }.measuredAtMillis shouldBe sosAt
    }

    // --- An SOS that could not be created ---

    test("retry: a failed \"I need help\" is retried as a manual SOS on every later tick until an SOS exists") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (afterHelp, effect) = controller.answer(asked, Answer.NEED_HELP, low(NOW), NOW + 5_000)
        val sos = effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>()
        val failed = controller.sosFailed(afterHelp, sos, NOW + 5_000)
        failed.pendingSos shouldBe PendingSos(SosTrigger.MANUAL, sos.evidence, NOW + 5_000)
        // The update that runs right after the answer, at the same instant, does not try again at once.
        eval(failed, low(NOW), false, NOW + 5_000).effect shouldBe WellbeingEffect.None

        val retry = WellbeingEffect.CreateSos(SosTrigger.MANUAL, sos.evidence, retry = true)
        val next = eval(failed, low(NOW), false, NOW + 20_000)
        next.effect shouldBe retry
        next.assessment.status shouldBe WellbeingStatus.HELP_REQUESTED
        // A failed retry keeps the first pending SOS, so the tick after it retries again: no data
        // and notifications off change nothing, the person already asked for help.
        val again = controller.sosFailed(next.memory, retry, NOW + 20_000)
        again.pendingSos shouldBe failed.pendingSos
        eval(again, emptyList(), false, NOW + 35_000, canAsk = false).effect shouldBe retry

        // Created at last: nothing is pending, so nothing is sent again, even if that SOS is
        // acknowledged before the next tick.
        val created = controller.sosCreated(again)
        created.pendingSos shouldBe null
        eval(created, low(NOW), false, NOW + 50_000).effect shouldBe WellbeingEffect.None
    }

    test("retry: a failed automatic SOS is retried with its reading on the next tick, without a new question or countdown") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val end = eval(asked, low(NOW), false, NOW + 2 * MIN)
        val sos = end.effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>()
        sos.trigger shouldBe SosTrigger.AUTOMATIC_NO_RESPONSE
        val failed = controller.sosFailed(end.memory, sos, NOW + 2 * MIN)
        val retry = WellbeingEffect.CreateSos(SosTrigger.AUTOMATIC_NO_RESPONSE, sos.evidence, retry = true)
        // The newest reading is back in range: the decision was already made, so it is retried as it was.
        val backInRange = low(NOW) + HeartRateSample(70, NOW + 2 * MIN + 5_000, NOW + 2 * MIN + 5_000, "watch")
        val next = eval(failed, backInRange, false, NOW + 2 * MIN + 15_000)
        next.effect shouldBe retry
        (next.effect as WellbeingEffect.CreateSos).evidence.single().shouldBeInstanceOf<Evidence.HeartRate>().bpm shouldBe 42
        next.assessment.status shouldBe WellbeingStatus.UNCONFIRMED
        // A new low reading asks nothing either, and neither do notifications that are now off.
        eval(next.memory, low(NOW + 3 * MIN), false, NOW + 3 * MIN).effect shouldBe retry
        eval(next.memory, low(NOW + 3 * MIN), false, NOW + 3 * MIN, canAsk = false).effect shouldBe retry
        controller.questionOpen(next.memory, sosActive = false) shouldBe false
    }

    test("retry: once an SOS exists, the same answer or reading never sends a second one") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (afterHelp, effect) = controller.answer(asked, Answer.NEED_HELP, low(NOW), NOW + 5_000)
        val failed = controller.sosFailed(afterHelp, effect as WellbeingEffect.CreateSos, NOW + 5_000)
        // Another SOS is already active (the SOS button, a check-in): the pending one is satisfied.
        val during = eval(failed, low(NOW), sosActive = true, nowMillis = NOW + MIN)
        during.effect shouldBe WellbeingEffect.None
        during.memory.pendingSos shouldBe null
        // That SOS is acknowledged or expires: the old answer and the old reading send nothing.
        eval(during.memory, low(NOW), sosActive = false, nowMillis = NOW + 10 * MIN).effect shouldBe WellbeingEffect.None
        eval(during.memory, emptyList(), sosActive = false, nowMillis = NOW + 10 * MIN).effect shouldBe WellbeingEffect.None
    }

    test("a second \"I need help\" after a handled episode creates an SOS when none is active") {
        val asked = eval(WellbeingMemory(), low(NOW), false, NOW).memory
        val (afterHelp, first) = controller.answer(asked, Answer.NEED_HELP, low(NOW), NOW + 5_000)
        first.shouldBeInstanceOf<WellbeingEffect.CreateSos>().trigger shouldBe SosTrigger.MANUAL
        // The first SOS is active, then acknowledged: the episode is handled.
        val handled = eval(afterHelp, low(NOW), sosActive = true, nowMillis = NOW + MIN).memory
        eval(handled, low(NOW), sosActive = false, nowMillis = NOW + 10 * MIN).effect shouldBe WellbeingEffect.None
        // A new low reading asks again, and a new "I need help" creates a new SOS.
        val askedAgain = eval(handled, low(NOW + 20 * MIN), false, NOW + 20 * MIN)
        askedAgain.effect shouldBe WellbeingEffect.ShowQuestion
        val (_, second) = controller.answer(askedAgain.memory, Answer.NEED_HELP, low(NOW + 20 * MIN), NOW + 21 * MIN)
        second.shouldBeInstanceOf<WellbeingEffect.CreateSos>().trigger shouldBe SosTrigger.MANUAL
        // Also without a new question: the request is explicit.
        controller.answer(handled, Answer.NEED_HELP, emptyList(), NOW + 30 * MIN).second.shouldBeInstanceOf<WellbeingEffect.CreateSos>().trigger shouldBe SosTrigger.MANUAL
    }

    test("pending SOS: its evidence is stored as text and read back unchanged; unreadable text reads as no evidence") {
        val evidence = listOf(
            Evidence.HeartRate(42, NOW, SIMULATED_SOURCE),
            Evidence.Steps(120, NOW - MIN, NOW, "Galaxy Watch"),
            Evidence.Shaking(NOW - 2 * MIN, 2_500),
        )
        PendingSos.decodeEvidence(PendingSos.encodeEvidence(evidence)) shouldBe evidence
        PendingSos.decodeEvidence(PendingSos.encodeEvidence(emptyList())) shouldBe emptyList()
        PendingSos.decodeEvidence(null) shouldBe emptyList()
        PendingSos.decodeEvidence("not base64!") shouldBe emptyList()
        PendingSos.decodeEvidence("AAECAw==") shouldBe emptyList()
    }

    test("property: a pending SOS is retried by every later evaluation, whatever the readings, steps or notifications, until an SOS is active") {
        val arbPending = Arb.bind(Arb.enum<SosTrigger>(), Arb.list(arbHr, 0..1), arbTime) { trigger, hr, since ->
            PendingSos(trigger, hr.map { Evidence.HeartRate(it.bpm, it.measuredAtMillis, it.source) }, since)
        }
        checkAll(arbMemory, arbPending, Arb.list(arbHr, 0..4), Arb.list(arbSteps, 0..4), Arb.boolean(), Arb.long(1L..300 * MIN)) { memory, pending, hr, steps, canAsk, later ->
            val now = pending.sinceMillis + later
            val waiting = memory.copy(pendingSos = pending)
            val step = controller.evaluate(waiting, hr, steps, null, canAsk, now)
            step.effect shouldBe WellbeingEffect.CreateSos(pending.trigger, pending.evidence, retry = true)
            step.memory.pendingSos shouldBe pending
            controller.evaluate(waiting, hr, steps, ActiveSos(now, SosTrigger.MANUAL), canAsk, now).memory.pendingSos shouldBe null
        }
    }

    test("property: with failed creations, every decided SOS is retried until one exists and is never sent twice") {
        val countdown = WellbeingSettings().countdownMillis
        val base = Arb.bind(Arb.long(0L..5 * MIN), Arb.int(0..3), Arb.int(20..200), Arb.long(0L..15 * MIN), Arb.int(0..9), Arb.int(0..9)) { advance, kind, bpm, age, ask, sos ->
            HistoryStep(advance, kind, bpm, age, canAsk = ask != 0, sosActive = sos == 0)
        }
        val steps = Arb.bind(base, Arb.boolean()) { step, created -> step.copy(created = created) }
        checkAll(Arb.list(steps, 1..40)) { history ->
            var memory = WellbeingMemory()
            var samples = emptyList<HeartRateSample>()
            var now = NOW
            var shownAt: Long? = null
            // The decided SOS that could not be created yet, and when its creation failed.
            var owed: WellbeingEffect.CreateSos? = null
            var owedSince = 0L
            fun attempt(effect: WellbeingEffect.CreateSos, created: Boolean) {
                if (effect.retry) effect shouldBe owed.shouldNotBeNull().copy(retry = true)
                if (created) {
                    memory = controller.sosCreated(memory)
                    owed = null
                } else {
                    memory = controller.sosFailed(memory, effect, now)
                    if (!effect.retry) {
                        owed = effect
                        owedSince = now
                    }
                }
            }
            for (step in history) {
                now += step.advanceMillis
                when (step.kind) {
                    0 -> samples = samples + HeartRateSample(step.bpm, now - step.ageMillis, now, "watch")
                    1 -> {
                        val (next, effect) = controller.answer(memory, Answer.entries[step.bpm % Answer.entries.size], samples, now)
                        memory = next
                        shownAt = null
                        if (effect is WellbeingEffect.CreateSos) {
                            // A new explicit request replaces what was owed.
                            owed = null
                            attempt(effect, step.created)
                        }
                    }
                    else -> {
                        val result = eval(memory, samples, step.sosActive, now, step.canAsk)
                        memory = result.memory
                        val effect = result.effect
                        val pending = owed
                        when {
                            step.sosActive -> {
                                effect shouldBe WellbeingEffect.None
                                memory.pendingSos shouldBe null
                                owed = null
                            }
                            pending != null && now != owedSince -> effect shouldBe pending.copy(retry = true)
                            pending != null -> effect shouldBe WellbeingEffect.None
                            // Nothing owed: an SOS here is a new automatic decision after a full countdown.
                            effect is WellbeingEffect.CreateSos -> {
                                effect.retry shouldBe false
                                effect.trigger shouldBe SosTrigger.AUTOMATIC_NO_RESPONSE
                                (now - shownAt.shouldNotBeNull() >= countdown) shouldBe true
                            }
                        }
                        if (effect == WellbeingEffect.ShowQuestion) shownAt = now
                        if (effect is WellbeingEffect.CreateSos) {
                            shownAt = null
                            attempt(effect, step.created)
                        }
                        if (step.sosActive || !step.canAsk) shownAt = null
                    }
                }
            }
        }
    }

    fun ctx(trigger: SosTrigger = SosTrigger.MANUAL, sms: Boolean = true, call: Boolean = true, family: Int = 1, active: Boolean = true, now: Long = NOW, testReadingOnly: Boolean = false) =
        EscalationContext(active, trigger, family, sms, call, now, testReadingOnly)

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

    // --- The app's own simulated test reading ---

    val simulatedReading = Evidence.HeartRate(42, NOW, SIMULATED_SOURCE)
    val watchReading = Evidence.HeartRate(40, NOW - MIN, "com.google.android.apps.fitness")

    test("escalation: an automatic SOS from the simulated test reading only neither texts nor calls") {
        val testOnly = ctx(trigger = SosTrigger.AUTOMATIC_NO_RESPONSE, testReadingOnly = true)
        EscalationPlanner.next(EscalationState("s"), testOnly) shouldBe EscalationStep.NONE
        EscalationPlanner.next(EscalationState("s", lastSmsAttemptMillis = NOW - 2 * EscalationPlanner.SMS_RETRY_MILLIS), testOnly) shouldBe EscalationStep.NONE
        // No call either, even with an SMS already marked as sent.
        EscalationPlanner.next(EscalationState("s", smsSent = true), testOnly) shouldBe EscalationStep.NONE
    }

    test("test reading only: true when every heart-rate reading is simulated; false when mixed, without heart rate, or manual") {
        val shaking = Evidence.Shaking(NOW, 2_500)
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, listOf(simulatedReading)) shouldBe true
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, listOf(simulatedReading, shaking)) shouldBe true
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, listOf(simulatedReading, watchReading)) shouldBe false
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, listOf(watchReading)) shouldBe false
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, emptyList()) shouldBe false
        EscalationPlanner.testReadingOnly(SosTrigger.AUTOMATIC_NO_RESPONSE, listOf(shaking)) shouldBe false
        EscalationPlanner.testReadingOnly(SosTrigger.MANUAL, listOf(simulatedReading)) shouldBe false

        // The evidence the wellbeing loop really sends when nobody answers after the test reading.
        val reading = HeartRateSample(42, NOW, NOW, sourceLabel("app.afterlight.rescue", "app.afterlight.rescue"))
        val asked = controller.evaluate(WellbeingMemory(), listOf(reading), emptyList(), null, true, NOW).memory
        val sos = controller.evaluate(asked, listOf(reading), emptyList(), null, true, NOW + 2 * MIN).effect.shouldBeInstanceOf<WellbeingEffect.CreateSos>()
        EscalationPlanner.testReadingOnly(sos.trigger, sos.evidence) shouldBe true
    }

    test("escalation: a real or mixed reading still texts and calls, and a manual SOS still texts") {
        fun from(trigger: SosTrigger, evidence: List<Evidence>) = ctx(trigger = trigger, testReadingOnly = EscalationPlanner.testReadingOnly(trigger, evidence))
        for (evidence in listOf(listOf(watchReading), listOf(simulatedReading, watchReading))) {
            EscalationPlanner.next(EscalationState("s"), from(SosTrigger.AUTOMATIC_NO_RESPONSE, evidence)) shouldBe EscalationStep.SEND_SMS
            EscalationPlanner.next(EscalationState("s", smsSent = true), from(SosTrigger.AUTOMATIC_NO_RESPONSE, evidence)) shouldBe EscalationStep.PLACE_CALL
        }
        EscalationPlanner.next(EscalationState("s"), from(SosTrigger.MANUAL, listOf(simulatedReading))) shouldBe EscalationStep.SEND_SMS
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

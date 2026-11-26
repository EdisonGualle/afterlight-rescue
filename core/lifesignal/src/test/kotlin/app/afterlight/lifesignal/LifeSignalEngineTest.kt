package app.afterlight.lifesignal

import app.afterlight.protocol.SosTrigger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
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
private val settings = WellbeingSettings()

private fun hr(bpm: Int, minutesAgo: Long, lateByMinutes: Long = 0) =
    HeartRateSample(bpm, NOW - minutesAgo * MIN, NOW - minutesAgo * MIN + lateByMinutes * MIN, "Galaxy Watch")

private fun eval(input: WellbeingInput, now: Long = NOW) = LifeSignalEngine.evaluate(input, settings, now)

// Times within the last 3 hours, so freshness, countdown and windows are all exercised.
private val arbTime = Arb.long(NOW - 180 * MIN..NOW)
private val arbHr = Arb.bind(Arb.int(0..250), arbTime, Arb.long(0L..120 * MIN)) { bpm, at, late ->
    HeartRateSample(bpm, at, at + late, "watch")
}
private val arbSteps = Arb.bind(Arb.int(0..5000), arbTime, Arb.long(0L..30 * MIN), Arb.long(0L..120 * MIN)) { count, start, len, late ->
    StepsSample(count, start, minOf(start + len, NOW), minOf(start + len, NOW) + late, "phone")
}
private val arbInput = Arb.bind(
    arbTime.orNull(),
    arbTime.orNull(),
    Arb.bind(Arb.enum<Answer>(), arbTime) { a, t -> UserAnswer(a, t) }.orNull(),
    Arb.list(arbHr, 0..5),
    Arb.list(arbSteps, 0..5),
    Arb.list(Arb.bind(arbTime, Arb.int(0..10_000)) { t, g -> ShakingEvent(t, g) }, 0..2),
    Arb.boolean(),
) { incident, asked, answer, hrs, steps, shaking, sent -> WellbeingInput(incident, asked, answer, hrs, steps, shaking, sent) }

private val FORBIDDEN = listOf("safe", "injur", "unconscious", "alive", "dead", "death", "diagnos", "earthquake")

class LifeSignalEngineTest : FunSpec({

    // --- Examples from the spec ---

    test("low heart rate with no question yet asks \"Are you OK?\"") {
        eval(WellbeingInput(heartRate = listOf(hr(40, 1)))).action shouldBe Action.AskAreYouOk
    }

    test("during the countdown the engine reports the remaining time") {
        val action = eval(WellbeingInput(heartRate = listOf(hr(40, 1)), questionAskedAtMillis = NOW - 30_000)).action
        action shouldBe Action.Countdown(90_000)
    }

    test("no answer when the countdown ends sends an automatic SOS") {
        val result = eval(WellbeingInput(heartRate = listOf(hr(40, 3)), questionAskedAtMillis = NOW - 2 * MIN))
        result.action shouldBe Action.SendSos(SosTrigger.AUTOMATIC_NO_RESPONSE)
        result.risk shouldBe RiskLevel.HIGH
        result.findings.map { it.kind } shouldContain FindingKind.HEART_RATE_OUT_OF_RANGE
    }

    test("\"I'm OK\" stops the escalation") {
        val result = eval(
            WellbeingInput(heartRate = listOf(hr(40, 3)), questionAskedAtMillis = NOW - MIN, lastAnswer = UserAnswer(Answer.OK, NOW - 30_000)),
        )
        result.status shouldBe WellbeingStatus.CONFIRMED_BY_USER
        result.action shouldBe Action.None
    }

    test("\"I need help\" sends a manual SOS once") {
        val input = WellbeingInput(questionAskedAtMillis = NOW - MIN, lastAnswer = UserAnswer(Answer.NEED_HELP, NOW - 30_000))
        eval(input).action shouldBe Action.SendSos(SosTrigger.MANUAL)
        eval(input.copy(sosAlreadySent = true)).action shouldBe Action.None
    }

    test("\"Later\" postpones, then asks again if the reading is still out of range") {
        val input = WellbeingInput(heartRate = listOf(hr(40, 1)), questionAskedAtMillis = NOW - 5 * MIN, lastAnswer = UserAnswer(Answer.LATER, NOW - 4 * MIN))
        eval(input).status shouldBe WellbeingStatus.POSTPONED
        eval(input).action shouldBe Action.None
        val later = NOW + 12 * MIN
        eval(input.copy(heartRate = listOf(HeartRateSample(40, later - MIN, later - MIN, "watch"))), now = later).action shouldBe Action.AskAreYouOk
    }

    test("a new out-of-range reading after \"I'm OK\" asks again") {
        val input = WellbeingInput(heartRate = listOf(hr(40, 1)), questionAskedAtMillis = NOW - 30 * MIN, lastAnswer = UserAnswer(Answer.OK, NOW - 29 * MIN))
        eval(input).action shouldBe Action.AskAreYouOk
    }

    test("readings shortly after \"I'm OK\" do not ask again every minute") {
        val input = WellbeingInput(heartRate = listOf(hr(40, 1)), questionAskedAtMillis = NOW - 6 * MIN, lastAnswer = UserAnswer(Answer.OK, NOW - 5 * MIN))
        eval(input).status shouldBe WellbeingStatus.CONFIRMED_BY_USER
        eval(input).action shouldBe Action.None
    }

    test("old data is \"no data since\", not an alarm, and never starts a countdown") {
        val result = eval(WellbeingInput(heartRate = listOf(hr(40, 60)), questionAskedAtMillis = NOW - 10 * MIN))
        result.action shouldBe Action.None
        result.findings.map { it.kind } shouldContain FindingKind.NO_RECENT_HEART_RATE
    }

    test("activity after the incident is evidence only; status stays unconfirmed") {
        val result = eval(WellbeingInput(incidentAtMillis = NOW - 30 * MIN, steps = listOf(StepsSample(200, NOW - 20 * MIN, NOW - 15 * MIN, NOW - 15 * MIN, "phone"))))
        result.status shouldBe WellbeingStatus.UNCONFIRMED
        result.findings.first { it.kind == FindingKind.ACTIVITY_AFTER_INCIDENT }.detail shouldBe
            "Activity detected: 200 steps (phone); wellbeing still unconfirmed"
    }

    test("a sample that arrived long after it was measured is labelled late sync") {
        eval(WellbeingInput(heartRate = listOf(hr(70, 5, lateByMinutes = 45)))).findings.map { it.kind } shouldContain FindingKind.LATE_SYNC
    }

    test("shaking is context only") {
        val result = eval(WellbeingInput(shaking = listOf(ShakingEvent(NOW - 3 * MIN, 2500))))
        result.action shouldBe Action.None
        result.findings.map { it.kind } shouldContain FindingKind.STRONG_SHAKING
    }

    test("settings reject a countdown outside safe bounds") {
        runCatching { WellbeingSettings(countdownMillis = 60 * MIN) }.isFailure shouldBe true
        runCatching { WellbeingSettings(countdownMillis = 5_000) }.isFailure shouldBe true
    }

    // --- Safety invariants (spec R5, clinical-safety steering) ---

    test("property: status is CONFIRMED_BY_USER only after an \"I'm OK\" answer") {
        checkAll(arbInput) { input ->
            if (eval(input).status == WellbeingStatus.CONFIRMED_BY_USER) input.lastAnswer?.answer shouldBe Answer.OK
        }
    }

    test("property: an automatic SOS needs a fresh out-of-range reading, an asked question and an ended countdown") {
        checkAll(arbInput) { input ->
            if (eval(input).action == Action.SendSos(SosTrigger.AUTOMATIC_NO_RESPONSE)) {
                val asked = input.questionAskedAtMillis
                asked shouldNotBe null
                (NOW - asked!! >= settings.countdownMillis) shouldBe true
                val fresh = input.heartRate.filter { it.measuredAtMillis <= NOW }.maxByOrNull { it.measuredAtMillis }!!
                (NOW - fresh.measuredAtMillis <= settings.freshnessMillis) shouldBe true
                (fresh.bpm < settings.lowBpm || fresh.bpm > settings.highBpm) shouldBe true
                input.sosAlreadySent shouldBe false
            }
        }
    }

    test("property: without heart-rate data no countdown or automatic SOS ever happens") {
        checkAll(arbInput) { input ->
            val action = eval(input.copy(heartRate = emptyList())).action
            action.shouldNotBeAutomatic()
        }
    }

    test("property: ingestion time never changes the status, the action or the risk") {
        checkAll(arbInput, Arb.long(0L..300 * MIN)) { input, shift ->
            val shifted = input.copy(
                heartRate = input.heartRate.map { it.copy(ingestedAtMillis = it.ingestedAtMillis + shift) },
                steps = input.steps.map { it.copy(ingestedAtMillis = it.ingestedAtMillis + shift) },
            )
            val a = eval(input)
            val b = eval(shifted)
            b.status shouldBe a.status
            b.action shouldBe a.action
            b.risk shouldBe a.risk
        }
    }

    test("property: every age is now minus the measurement time") {
        checkAll(arbInput) { input ->
            eval(input).findings.filter { it.measuredAtMillis != null }.forEach { it.ageMillis shouldBe NOW - it.measuredAtMillis!! }
        }
    }

    test("property: no finding text makes a health, life or death claim") {
        checkAll(arbInput) { input ->
            eval(input).findings.forEach { finding ->
                FORBIDDEN.forEach { word -> finding.detail.lowercase().contains(word) shouldBe false }
            }
        }
    }

    test("property: \"I need help\" for the current question always yields HIGH risk and a manual SOS unless one exists") {
        checkAll(arbInput) { input ->
            val asked = input.questionAskedAtMillis ?: return@checkAll
            val withHelp = input.copy(lastAnswer = UserAnswer(Answer.NEED_HELP, maxOf(asked, input.incidentAtMillis ?: asked)))
            val result = eval(withHelp)
            result.risk shouldBe RiskLevel.HIGH
            if (!input.sosAlreadySent) result.action shouldBe Action.SendSos(SosTrigger.MANUAL)
        }
    }
})

private fun Action.shouldNotBeAutomatic() {
    (this is Action.Countdown) shouldBe false
    (this == Action.SendSos(SosTrigger.AUTOMATIC_NO_RESPONSE)) shouldBe false
}

@Suppress("unused")
private fun Assessment.shouldAsk() = action.shouldBeInstanceOf<Action.AskAreYouOk>()

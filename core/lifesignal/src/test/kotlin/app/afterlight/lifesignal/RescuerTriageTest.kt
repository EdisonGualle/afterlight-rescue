package app.afterlight.lifesignal

import app.afterlight.protocol.Evidence
import app.afterlight.protocol.LocationFix
import app.afterlight.protocol.LocationSource
import app.afterlight.protocol.SightingPayload
import app.afterlight.protocol.SosPayload
import app.afterlight.protocol.SosTrigger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private const val NOW = 1_795_471_200_000L
private const val MIN = 60_000L
private val FORBIDDEN = listOf("safe", "injur", "unconscious", "alive", "dead", "death", "diagnosed", "earthquake", "fine", "critical condition")

private val arbFix = Arb.bind(Arb.int(-900_000_000..900_000_000), Arb.int(-1_800_000_000..1_800_000_000), Arb.int(0..5000), Arb.enum<LocationSource>(), Arb.long(NOW - 300 * MIN..NOW)) { a, b, c, d, e ->
    LocationFix(a, b, c, d, e)
}
private val arbEvidence = Arb.bind(Arb.int(0..3), Arb.int(0..250), Arb.long(NOW - 300 * MIN..NOW)) { kind, value, at ->
    when (kind) {
        0 -> Evidence.HeartRate(value, at, "watch")
        1 -> Evidence.Steps(value, at - MIN, at, "phone")
        else -> Evidence.Shaking(at, value * 10)
    }
}
private val arbInput = Arb.bind(
    Arb.boolean(),
    Arb.enum<SosTrigger>().orNull(0.2),
    arbFix.orNull(),
    arbFix.orNull(),
    Arb.list(arbEvidence, 0..4),
    Arb.list(Arb.bind(Arb.long(NOW - 300 * MIN..NOW), Arb.string(0..12), arbFix.orNull(), Arb.boolean()) { a, b, c, d -> SightingPayload(a, b, c, d) }, 0..3),
    Arb.long(NOW - 300 * MIN..NOW),
) { acked, trigger, current, last, evidence, sightings, created ->
    TriageInput("id", created, acked, trigger?.let { SosPayload(it, "Ana", current, last, evidence) }, sightings)
}

class RescuerTriageTest : FunSpec({

    test("metro case: manual SOS without GPS, last fix and a platform sighting, newest clue first") {
        val input = TriageInput(
            id = "a",
            createdAtMillis = NOW - 2 * MIN,
            acknowledged = false,
            payload = SosPayload(SosTrigger.MANUAL, "Ana", currentFix = null, lastKnownFix = LocationFix.of(-0.22, -78.51, 8, LocationSource.GNSS, NOW - 14 * MIN)),
            sightings = listOf(SightingPayload(NOW - MIN, "Platform 2", null, fixedNode = true)),
        )
        val result = RescuerTriage.assess(input, NOW)
        result.level shouldBe RiskLevel.HIGH
        result.reasons shouldContain "The person asked for help"
        result.summary.first() shouldBe "Received near \"Platform 2\" 1 min ago"
        result.summary.last() shouldBe RescuerTriage.DISCLAIMER
    }

    test("unconfirmed cases come first, and among them the one waiting longest") {
        fun case(id: String, created: Long, acked: Boolean) = TriageInput(id, created, acked, SosPayload(SosTrigger.MANUAL, "x", null, null), emptyList())
        val ranked = RescuerTriage.rank(listOf(case("new", NOW - MIN, false), case("done", NOW - 50 * MIN, true), case("old", NOW - 30 * MIN, false)), NOW)
        ranked.map { it.id } shouldBe listOf("old", "new", "done")
    }

    test("property: no summary or reason ever makes a health, life or death claim") {
        checkAll(arbInput) { input ->
            val result = RescuerTriage.assess(input, NOW)
            (result.summary + result.reasons).forEach { line -> FORBIDDEN.forEach { word -> line.lowercase().contains(word) shouldBe false } }
        }
    }

    test("property: every summary ends with the disclaimer and a confirmed case is always LOW") {
        checkAll(arbInput) { input ->
            val result = RescuerTriage.assess(input, NOW)
            result.summary.last() shouldBe RescuerTriage.DISCLAIMER
            if (input.acknowledged) result.level shouldBe RiskLevel.LOW
        }
    }
})

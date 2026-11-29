package app.afterlight.protocol

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlin.math.abs

private val arbFix: Arb<LocationFix> = Arb.bind(
    Arb.int(-LocationFix.MAX_LAT_E7..LocationFix.MAX_LAT_E7),
    Arb.int(-LocationFix.MAX_LON_E7..LocationFix.MAX_LON_E7),
    Arb.int(0..LocationFix.MAX_ACCURACY_METERS),
    Arb.enum<LocationSource>(),
    Arb.long(),
) { lat, lon, accuracy, source, at -> LocationFix(lat, lon, accuracy, source, at) }

private val arbSource = Arb.string(0..16)

private val arbEvidence: Arb<Evidence> = Arb.choice(
    Arb.bind(Arb.int(0..Evidence.MAX_BPM), Arb.long(), arbSource) { bpm, at, source -> Evidence.HeartRate(bpm, at, source) },
    Arb.bind(Arb.int(0..100_000), Arb.long(0L..1_000_000L), Arb.long(0L..1_000_000L), arbSource) { count, a, b, source ->
        Evidence.Steps(count, minOf(a, b), maxOf(a, b), source)
    },
    Arb.bind(Arb.long(), Arb.int(0..Evidence.MAX_MILLI_G)) { at, peak -> Evidence.Shaking(at, peak) },
)

private val arbSos: Arb<SosPayload> = Arb.bind(
    Arb.enum<SosTrigger>(),
    Arb.string(0..20),
    arbFix.orNull(),
    arbFix.orNull(),
    Arb.list(arbEvidence, 0..SosPayload.MAX_EVIDENCE),
    Arb.string(0..80),
) { trigger, name, current, last, evidence, note -> SosPayload(trigger, name, current, last, evidence, note) }

private val arbSighting: Arb<SightingPayload> = Arb.bind(Arb.long(), Arb.string(0..20), arbFix.orNull(), Arb.boolean()) { at, label, fix, fixed ->
    SightingPayload(at, label, fix, fixed)
}

class PayloadCodecTest : FunSpec({

    test("property: any SOS payload round-trips exactly") {
        checkAll(arbSos) { payload -> PayloadCodec.decodeSosOrNull(PayloadCodec.encode(payload)) shouldBe payload }
    }

    test("property: any sighting payload round-trips exactly") {
        checkAll(arbSighting) { payload -> PayloadCodec.decodeSightingOrNull(PayloadCodec.encode(payload)) shouldBe payload }
    }

    test("property: every truncation of an SOS payload is rejected") {
        checkAll(200, arbSos) { payload ->
            val bytes = PayloadCodec.encode(payload)
            for (length in 0 until bytes.size) PayloadCodec.decodeSosOrNull(bytes.copyOf(length)).shouldBeNull()
        }
    }

    test("property: trailing bytes are rejected") {
        checkAll(arbSos) { payload -> PayloadCodec.decodeSosOrNull(PayloadCodec.encode(payload) + 0).shouldBeNull() }
    }

    test("property: check-in requests and responses round-trip and reject truncation") {
        checkAll(Arb.string(0..20), Arb.long(), Arb.byteArray(Arb.int(32..32), Arb.byte())) { name, at, key ->
            val request = CheckinRequestPayload(name, at, key)
            val bytes = PayloadCodec.encode(request)
            PayloadCodec.decodeCheckinRequestOrNull(bytes) shouldBe request
            PayloadCodec.decodeCheckinRequestOrNull(bytes.copyOf(bytes.size - 1)).shouldBeNull()
        }
        checkAll(Arb.enum<CheckinAnswer>(), Arb.long(), Arb.list(arbEvidence, 0..4)) { answer, at, evidence ->
            val response = CheckinResponsePayload(answer, at, evidence)
            val bytes = PayloadCodec.encode(response)
            PayloadCodec.decodeCheckinResponseOrNull(bytes) shouldBe response
            PayloadCodec.decodeSosOrNull(bytes).shouldBeNull()
        }
    }

    test("an SOS payload is not accepted as a sighting and vice versa") {
        val sos = SosPayload(SosTrigger.MANUAL, "Ana", null, null)
        val sighting = SightingPayload(1L, "Platform 2", null, fixedNode = true)
        PayloadCodec.decodeSightingOrNull(PayloadCodec.encode(sos)).shouldBeNull()
        PayloadCodec.decodeSosOrNull(PayloadCodec.encode(sighting)).shouldBeNull()
    }

    test("unknown codes, out-of-range values and malformed text are rejected") {
        val bytes = PayloadCodec.encode(SosPayload(SosTrigger.MANUAL, "Ana", null, null))
        PayloadCodec.decodeSosOrNull(bytes.copyOf().also { it[0] = 9 }).shouldBeNull() // version
        PayloadCodec.decodeSosOrNull(bytes.copyOf().also { it[2] = 9 }).shouldBeNull() // trigger
        PayloadCodec.decodeSosOrNull(bytes.copyOf().also { it[5] = 0xFF.toByte() }).shouldBeNull() // invalid UTF-8 in name
    }

    test("constructors reject values that cannot be encoded faithfully") {
        shouldThrow<IllegalArgumentException> { LocationFix(LocationFix.MAX_LAT_E7 + 1, 0, 5, LocationSource.GNSS, 0) }
        shouldThrow<IllegalArgumentException> { SosPayload(SosTrigger.MANUAL, "x".repeat(65), null, null) }
        shouldThrow<IllegalArgumentException> { SosPayload(SosTrigger.MANUAL, "\uD800", null, null) }
        shouldThrow<IllegalArgumentException> { Evidence.Steps(1, startMillis = 10, endMillis = 5, source = "phone") }
    }

    test("property: a coarsened fix stays within one grid cell and never claims more accuracy") {
        checkAll(arbFix) { fix ->
            val coarse = fix.coarsened()
            abs(coarse.latitudeE7.toLong() - fix.latitudeE7) shouldBeLessThanOrEqual LocationFix.PASSENGER_GRID_E7.toLong()
            abs(coarse.longitudeE7.toLong() - fix.longitudeE7) shouldBeLessThanOrEqual LocationFix.PASSENGER_GRID_E7.toLong()
            coarse.accuracyMeters shouldBeGreaterThanOrEqual fix.accuracyMeters
        }
    }

    test("nearby positions in the same cell coarsen to the same point") {
        val a = LocationFix.of(-0.18001, -78.46701, 5, LocationSource.GNSS, 0).coarsened()
        val b = LocationFix.of(-0.18009, -78.46709, 5, LocationSource.GNSS, 0).coarsened()
        a.latitudeE7 shouldBe b.latitudeE7
        a.longitudeE7 shouldBe b.longitudeE7
    }
})

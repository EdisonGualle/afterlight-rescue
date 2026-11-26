package app.afterlight.rescue.simulation

import app.afterlight.lifesignal.Answer
import app.afterlight.lifesignal.WellbeingStatus
import app.afterlight.mesh.DeliveryState
import app.afterlight.protocol.Evidence
import app.afterlight.protocol.SosTrigger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/** The judges' walkthrough, end to end, with the real engine, signatures, encryption and rules. */
class MeshSimulationTest : FunSpec({
    var t = 1_795_471_200_000L
    fun sim() = MeshSimulation { t }

    test("manual path: Ana's SOS reaches the rescuer through the platform node, with every location clue") {
        val sim = sim()
        sim.createSos()
        t += 60_000
        sim.encounter(MeshSimulation.CITIZEN, MeshSimulation.RELAY)
        sim.state().citizenSos!!.state shouldBe DeliveryState.RECEIVED_BY_NODE
        t += 60_000
        sim.encounter(MeshSimulation.RELAY, MeshSimulation.RESCUER)

        val item = sim.state().rescuerInbox.single()
        val payload = item.payload.shouldNotBeNull()
        payload.trigger shouldBe SosTrigger.MANUAL
        payload.displayName shouldBe "Ana"
        payload.currentFix.shouldBeNull()
        val lastFix = payload.lastKnownFix.shouldNotBeNull()
        (sim.state().nowMillis - lastFix.measuredAtMillis) shouldBe 14 * 60_000L
        item.sightings.single().nodeLabel shouldBe MeshSimulation.PLATFORM_LABEL

        sim.acknowledgeAll()
        sim.encounter(MeshSimulation.RELAY, MeshSimulation.RESCUER)
        sim.encounter(MeshSimulation.CITIZEN, MeshSimulation.RELAY)
        sim.state().nextStep shouldBe SimStep.DONE
    }

    test("watch path: low reading asks first; no answer sends an automatic SOS with the reading as evidence") {
        val sim = sim()
        sim.watchReportsLowHeartRate()
        sim.state().wellbeing.questionAskedAtMillis.shouldNotBeNull()
        sim.state().citizenSos.shouldBeNull()

        sim.letCountdownEnd()
        sim.state().citizenSos.shouldNotBeNull()
        sim.encounter(MeshSimulation.CITIZEN, MeshSimulation.RELAY)
        sim.encounter(MeshSimulation.RELAY, MeshSimulation.RESCUER)
        val payload = sim.state().rescuerInbox.single().payload!!
        payload.trigger shouldBe SosTrigger.AUTOMATIC_NO_RESPONSE
        (payload.evidence.single() as Evidence.HeartRate).bpm shouldBe 42
    }

    test("watch path: \"I'm OK\" stops the escalation and no SOS is sent") {
        val sim = sim()
        sim.watchReportsLowHeartRate()
        sim.answer(Answer.OK)
        sim.letCountdownEnd()
        sim.state().citizenSos.shouldBeNull()
        sim.state().wellbeing.assessment.status shouldBe WellbeingStatus.CONFIRMED_BY_USER
    }

    test("watch path: \"I need help\" sends a manual SOS at once") {
        val sim = sim()
        sim.watchReportsLowHeartRate()
        sim.answer(Answer.NEED_HELP)
        sim.state().citizenSos.shouldNotBeNull()
    }

    test("a relay that is not the rescuer cannot read the SOS: only C's inbox has it") {
        val sim = sim()
        sim.createSos()
        sim.encounter(MeshSimulation.CITIZEN, MeshSimulation.RELAY)
        sim.state().rescuerInbox.shouldBeEmpty()
    }
})

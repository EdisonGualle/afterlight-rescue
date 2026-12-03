package app.afterlight.rescue

import app.afterlight.rescue.gateway.answeredIds
import app.afterlight.rescue.notify.shippedStrings
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.util.UUID

/** Texts may claim only what the app knows (product steering: never claim more than the state proves). */
class HonestTextTest : FunSpec({
    val strings = shippedStrings()

    test("server answer: only the ids at the answered indexes count") {
        val own = UUID.randomUUID()
        val other = UUID.randomUUID()
        val third = UUID.randomUUID()
        val sent = listOf(other, own, third)
        answeredIds(sent, setOf(0, 2)) shouldBe setOf(other, third)
        answeredIds(sent, setOf(1)) shouldBe setOf(own)
        // An answer for other messages in the batch says nothing about the person's own SOS.
        (own in answeredIds(sent, setOf(0, 2))) shouldBe false
        answeredIds(sent, emptySet()) shouldBe emptySet()
        // An index the batch does not have is ignored.
        answeredIds(sent, setOf(1, 3, -1)) shouldBe setOf(own)
        answeredIds(emptyList(), setOf(0)) shouldBe emptySet()
    }

    test("\"Reached the server\" says only that the server answered, with the time") {
        strings.getValue("real_uploaded_at") shouldBe "Reached the server at %1\$s."
    }

    test("the server hint says each phone uploads only to its own server, and only with Internet") {
        val hint = strings.getValue("setup_server_hint")
        hint shouldBe "Each phone that carries your SOS uploads it only to the server set on that phone, " +
            "and only if one is set and the phone finds Internet. " +
            "The server notifies registered contacts only if it has an SMS or push provider; the demo server only writes a log. " +
            "The server learns which registered user sent each SOS."
        hint shouldNotContain "this server"
        hint shouldNotContain "any phone"
    }

    test("the SMS status claims only what the network confirmed, not delivery") {
        val sent = strings.getValue("esc_sms_sent")
        sent shouldBe "The network confirmed sending at least one SMS to a contact. Delivery is not confirmed."
        sent shouldNotContain "were texted"
    }

    test("an automatic SOS from the test reading says why nobody was texted or called") {
        strings.getValue("esc_test_reading") shouldBe
            "Your contacts were not texted or called, because this automatic SOS came only from the simulated test reading."
    }
})

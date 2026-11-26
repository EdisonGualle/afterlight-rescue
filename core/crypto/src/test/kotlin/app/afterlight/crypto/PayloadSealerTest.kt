package app.afterlight.crypto

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.util.UUID

class PayloadSealerTest : FunSpec({
    val rescuer = RecipientKeys.generate()
    val family = RecipientKeys.generate()
    val stranger = RecipientKeys.generate()
    val plaintext = "SOS payload".toByteArray()

    test("every listed recipient can open the payload") {
        val id = UUID.randomUUID()
        val sealed = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey, family.publicKey), id)
        PayloadSealer.openOrNull(sealed, rescuer, id) shouldBe plaintext
        PayloadSealer.openOrNull(sealed, family, id) shouldBe plaintext
    }

    test("a relay that is not a recipient cannot open it") {
        val id = UUID.randomUUID()
        val sealed = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey), id)
        PayloadSealer.openOrNull(sealed, stranger, id).shouldBeNull()
    }

    test("a payload moved to another message id does not open") {
        val sealed = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey), UUID.randomUUID())
        PayloadSealer.openOrNull(sealed, rescuer, UUID.randomUUID()).shouldBeNull()
    }

    test("property: flipping any byte makes the payload unreadable for the recipient") {
        val id = UUID.randomUUID()
        val sealed = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey), id)
        checkAll(100, Arb.int(0 until sealed.size)) { index ->
            val tampered = sealed.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }
            PayloadSealer.openOrNull(tampered, rescuer, id).shouldBeNull()
        }
    }

    test("property: random bytes never open and never throw") {
        checkAll(200, Arb.byteArray(Arb.int(0..300), Arb.byte())) { junk ->
            PayloadSealer.openOrNull(junk, rescuer, UUID.randomUUID()).shouldBeNull()
        }
    }

    test("the same plaintext sealed twice gives different ciphertexts") {
        val id = UUID.randomUUID()
        val a = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey), id)
        val b = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey), id)
        (a.contentEquals(b)) shouldBe false
    }

    test("recipient key ids are readable without decrypting") {
        val sealed = PayloadSealer.seal(plaintext, listOf(rescuer.publicKey, family.publicKey), UUID.randomUUID())
        val ids = PayloadSealer.recipientKeyIds(sealed)!!
        ids shouldHaveSize 2
        ids[0] shouldBe rescuer.keyId
        ids[1] shouldBe family.keyId
    }

    test("recipient count is bounded") {
        shouldThrow<IllegalArgumentException> { PayloadSealer.seal(plaintext, emptyList(), UUID.randomUUID()) }
        val five = List(5) { RecipientKeys.generate().publicKey }
        shouldThrow<IllegalArgumentException> { PayloadSealer.seal(plaintext, five, UUID.randomUUID()) }
    }

    test("key pair toString never prints the private key") {
        rescuer.toString().contains(rescuer.privateKey.joinToString("") { "%02x".format(it) }) shouldBe false
    }
})

package app.afterlight.rescue

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.afterlight.crypto.PayloadSealer
import app.afterlight.crypto.RecipientKeys
import app.afterlight.mesh.DeliveryState
import app.afterlight.mesh.EnvelopeFactory
import app.afterlight.mesh.MeshNode
import app.afterlight.mesh.MeshSync
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.SignatureVerifier
import app.afterlight.rescue.data.RescuerPairing
import app.afterlight.rescue.data.SqliteMessageStore
import app.afterlight.rescue.data.truncateUtf8
import app.afterlight.rescue.identity.DeviceIdentity
import com.google.crypto.tink.subtle.Ed25519Verify
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.GeneralSecurityException
import java.util.UUID

/** Runs on real Android: Keystore, SQLite and Tink on the device, not on the JVM. */
@RunWith(AndroidJUnit4::class)
class DataLayerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbNames = listOf("test-a.db", "test-b.db", "test-c.db")

    private object Verifier : SignatureVerifier {
        override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean = try {
            Ed25519Verify(publicKey).verify(signature, message); true
        } catch (_: GeneralSecurityException) { false } catch (_: IllegalArgumentException) { false }
    }

    @Before
    @After
    fun clean() {
        dbNames.forEach { context.deleteDatabase(it) }
        DeviceIdentity(context).erase()
    }

    @Test
    fun keysPersistAcrossInstancesAndSignVerifiably() {
        val first = DeviceIdentity(context)
        val signature = first.signer.sign("hello".toByteArray())
        val second = DeviceIdentity(context)
        assertArrayEquals(first.signer.publicKey, second.signer.publicKey)
        assertArrayEquals(first.recipientKeys.publicKey, second.recipientKeys.publicKey)
        assertTrue(Verifier.verify(second.signer.publicKey, "hello".toByteArray(), signature))
        assertFalse(second.keysWereReset)
    }

    @Test
    fun eraseGivesNewKeysImmediatelyWithoutRestart() {
        val identity = DeviceIdentity(context)
        val before = identity.signer.publicKey
        identity.erase()
        assertFalse(before.contentEquals(identity.signer.publicKey))
    }

    @Test
    fun corruptedStoredKeysAreRecreatedInsteadOfCrashing() {
        DeviceIdentity(context).signer.publicKey
        context.getSharedPreferences("identity", Context.MODE_PRIVATE).edit().putString("signing_seed", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").commit()
        val identity = DeviceIdentity(context)
        assertEquals(32, identity.signer.publicKey.size)
        assertTrue(identity.keysWereReset)
    }

    @Test
    fun devicePrivateKeyOpensPayloadsSealedForIt() {
        val identity = DeviceIdentity(context)
        val id = UUID.randomUUID()
        val sealed = PayloadSealer.seal("sos".toByteArray(), listOf(identity.recipientKeys.publicKey), id)
        assertArrayEquals("sos".toByteArray(), PayloadSealer.openOrNull(sealed, DeviceIdentity(context).recipientKeys, id))
    }

    @Test
    fun meshOverRealSqliteSurvivesRestartAndStillDeduplicates() {
        val rescuerIdentity = DeviceIdentity(context)
        val rescuerKeyId = RecipientKeys.keyId(rescuerIdentity.recipientKeys.publicKey)
        val trusted = listOf(rescuerIdentity.signer.publicKey)
        fun node(name: String, db: String, own: List<ByteArray> = emptyList()) =
            MeshNode(name, EnvelopeValidator(Verifier), SqliteMessageStore(context, db), trusted, own)

        val citizenSigner = app.afterlight.rescue.identity.TestSigner()
        val now = System.currentTimeMillis()
        var a = node("A", dbNames[0])
        val b = node("B", dbNames[1])
        val c = node("C", dbNames[2], listOf(rescuerKeyId))
        val sosId = a.originate(EnvelopeFactory(citizenSigner) { "A".toByteArray() }.sos(rescuerKeyId, ByteArray(32), now), now)

        // "Restart" A: a new store instance on the same database file.
        a = node("A", dbNames[0])
        assertEquals(DeliveryState.SAVED, a.deliveryOf(sosId)!!.state)

        MeshSync.encounter(a, b, now + 1_000)
        assertEquals(DeliveryState.RECEIVED_BY_NODE, a.deliveryOf(sosId)!!.state)
        MeshSync.encounter(b, c, now + 2_000)
        val sos = c.sosForMe().single()
        val ack = EnvelopeFactory(rescuerIdentity.signer) { "C".toByteArray() }.ack(sos.header, now + 3_000)
        c.originate(ack, now + 3_000)
        MeshSync.encounter(c, b, now + 4_000)
        MeshSync.encounter(b, a, now + 5_000)
        assertEquals(DeliveryState.RECEIVED_BY_RESCUER, a.deliveryOf(sosId)!!.state)

        // After a restart, B still remembers it has seen the SOS and does not take it again.
        val bAgain = node("B", dbNames[1])
        assertTrue(bAgain.missingFrom(listOf(app.afterlight.mesh.InventoryEntry(sosId, now + 60_000)), now + 6_000).isEmpty())
    }

    @Test
    fun pairingCodeRoundTripsAndRejectsGarbage() {
        val identity = DeviceIdentity(context)
        val pairing = RescuerPairing(identity.signer.publicKey, identity.recipientKeys.publicKey)
        val parsed = RescuerPairing.parseOrNull(pairing.code())
        assertNotNull(parsed)
        assertEquals(pairing.fingerprint(), parsed!!.fingerprint())
        assertNull(RescuerPairing.parseOrNull("AL1:not-a-code"))
        assertNull(RescuerPairing.parseOrNull("hello"))
    }

    @Test
    fun utf8TruncationNeverSplitsCharactersOrOverflows() {
        val name = "张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟张伟" + "😀"
        val cut = truncateUtf8(name, 64)
        assertTrue(cut.toByteArray(Charsets.UTF_8).size <= 64)
        assertEquals(21, cut.length)
        assertEquals("ab", truncateUtf8("a\uD800b", 64))
    }
}

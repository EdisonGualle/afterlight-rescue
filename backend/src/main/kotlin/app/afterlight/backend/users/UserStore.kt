package app.afterlight.backend.users

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Encrypted contact as stored. */
class EncryptedContact(val nameEnc: ByteArray, val phoneEnc: ByteArray)

class StoredUser(val id: UUID, val signingKey: ByteArray, val displayNameEnc: ByteArray, val contacts: List<EncryptedContact>)

interface UserStore {
    /** Creates or replaces the user identified by [signingKey] and all their contacts. Returns the user id. */
    fun upsert(signingKey: ByteArray, displayNameEnc: ByteArray, contacts: List<EncryptedContact>, now: Instant): UUID

    fun findBySigningKey(signingKey: ByteArray): StoredUser?
}

@Repository
class JdbcUserStore(private val jdbc: JdbcClient) : UserStore {

    @Transactional
    override fun upsert(signingKey: ByteArray, displayNameEnc: ByteArray, contacts: List<EncryptedContact>, now: Instant): UUID {
        val at = now.atOffset(ZoneOffset.UTC)
        val id = jdbc.sql(
            """
            INSERT INTO users (id, signing_key, display_name_enc, created_at, updated_at)
            VALUES (:id, :key, :name, :now, :now)
            ON CONFLICT (signing_key) DO UPDATE SET display_name_enc = EXCLUDED.display_name_enc, updated_at = EXCLUDED.updated_at
            RETURNING id
            """.trimIndent(),
        )
            .param("id", UUID.randomUUID())
            .param("key", signingKey)
            .param("name", displayNameEnc)
            .param("now", at)
            .query(UUID::class.java)
            .single()
        jdbc.sql("DELETE FROM contacts WHERE user_id = :id").param("id", id).update()
        contacts.forEachIndexed { position, contact ->
            jdbc.sql("INSERT INTO contacts (user_id, position, name_enc, phone_enc) VALUES (:id, :position, :name, :phone)")
                .param("id", id)
                .param("position", position)
                .param("name", contact.nameEnc)
                .param("phone", contact.phoneEnc)
                .update()
        }
        return id
    }

    override fun findBySigningKey(signingKey: ByteArray): StoredUser? {
        val user = jdbc.sql("SELECT id, display_name_enc FROM users WHERE signing_key = :key")
            .param("key", signingKey)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getBytes("display_name_enc") }
            .optional()
            .orElse(null) ?: return null
        val contacts = jdbc.sql("SELECT name_enc, phone_enc FROM contacts WHERE user_id = :id ORDER BY position")
            .param("id", user.first)
            .query { rs, _ -> EncryptedContact(rs.getBytes("name_enc"), rs.getBytes("phone_enc")) }
            .list()
        return StoredUser(user.first, signingKey, user.second, contacts)
    }
}

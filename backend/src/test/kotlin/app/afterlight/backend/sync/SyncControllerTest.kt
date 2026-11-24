package app.afterlight.backend.sync

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/** HTTP contract: validation of the request body, including fields inside list elements. */
@Tag("integration")
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class SyncControllerTest {

    companion object {
        @Container
        @ServiceConnection
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }

    @Autowired lateinit var mvc: MockMvc

    @Test
    fun `empty batch is rejected with 400`() {
        mvc.post("/api/v1/sync/messages") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"envelopes":[]}"""
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `invalid field inside an element is rejected with 400`() {
        mvc.post("/api/v1/sync/messages") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"envelopes":[{"headerBytes":"AQID","encryptedPayload":"","signature":"AAAA","hopCount":999}]}"""
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `unknown property is rejected with 400`() {
        mvc.post("/api/v1/sync/messages") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"envelopes":[{"headerBytes":"AQID","encryptedPayload":"","signature":"AAAA","hopCount":0,"extra":1}]}"""
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `malformed envelope returns 200 with a per-item rejection`() {
        mvc.post("/api/v1/sync/messages") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"envelopes":[{"headerBytes":"AQID","encryptedPayload":"","signature":"AAAA","hopCount":0}]}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.results[0].status") { value("REJECTED") }
            jsonPath("$.results[0].reason") { value("MALFORMED_HEADER") }
        }
    }
}

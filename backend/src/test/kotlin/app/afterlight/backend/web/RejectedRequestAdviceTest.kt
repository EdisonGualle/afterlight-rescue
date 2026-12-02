package app.afterlight.backend.web

import app.afterlight.backend.sync.EnvelopeDto
import app.afterlight.backend.sync.SyncRequest
import app.afterlight.backend.users.ContactDto
import app.afterlight.backend.users.RegisterRequest
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validation
import jakarta.validation.constraints.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.validation.beanvalidation.MethodValidationAdapter
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.HandlerMapping
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Validation paths the current controllers do not reach over HTTP (their `@Valid` bodies are
 * rejected first), checked with violations from the real validator. RejectedRequestTest covers
 * the reachable ones end to end.
 */
class RejectedRequestAdviceTest {
    private val advice = RejectedRequestAdvice(Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC))
    private val marker = "QA" + UUID.randomUUID().toString().replace("-", "").take(16)

    class Lookup {
        fun find(@Size(max = 8) name: String) = name
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `constraint violations from a validated controller proxy name fields, not values`(output: CapturedOutput) {
        val request = RegisterRequest("a2V5", "Y2hhbGxlbmdl", "c2ln", marker + "x".repeat(70), listOf(ContactDto("Mom", "${marker}phone")))
        val violations = Validation.buildDefaultValidatorFactory().use { it.validator.validate(request) }

        val response = advice.constraintViolation(ConstraintViolationException(violations), post("/api/v1/users"))

        assertEquals(400, response.statusCode.value())
        assertEquals(setOf(RejectedField("displayName", "Size"), RejectedField("contacts[0].phone", "Pattern")), response.body!!.errors.toSet())
        assertNoMarker(response.body!!, output)
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `built-in method validation names the parameter, not its value`(output: CapturedOutput) {
        val method = Lookup::class.java.getMethod("find", String::class.java)
        val result = MethodValidationAdapter().validateArguments(Lookup(), method, null, arrayOf(marker), arrayOf())

        val response = advice.invalidArguments(HandlerMethodValidationException(result), post("/lookup"))

        assertEquals(400, response.statusCode.value())
        assertEquals(listOf(RejectedField("name", "Size")), response.body!!.errors)
        assertNoMarker(response.body!!, output)
    }

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun `a huge invalid batch is reported with its count and the first ten failures`(output: CapturedOutput) {
        val batch = SyncRequest(List(15) { EnvelopeDto(headerBytes = "", encryptedPayload = "", signature = "", hopCount = 0) })
        val violations = Validation.buildDefaultValidatorFactory().use { it.validator.validate(batch) }

        val response = advice.constraintViolation(ConstraintViolationException(violations), post("/api/v1/sync/messages"))

        assertEquals(30, violations.size)
        assertEquals(10, response.body!!.errors.size)
        val line = output.all.lines().single { "request rejected" in it }
        assertTrue(line.contains("path=/api/v1/sync/messages status=400 errors=30 ["), line)
    }

    private fun post(pattern: String) = MockHttpServletRequest("POST", pattern).apply {
        setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern)
    }

    private fun assertNoMarker(body: RejectedRequestBody, output: CapturedOutput) {
        assertFalse(body.toString().contains(marker), body.toString())
        assertFalse(output.all.contains(marker), "the log contains the rejected value")
        assertEquals(1, output.all.lines().count { "request rejected" in it }, output.all)
    }
}

package app.afterlight.backend.web

import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.validation.method.ParameterErrors
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.HandlerMapping
import tools.jackson.core.JacksonException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.databind.exc.PropertyBindingException
import java.time.Clock
import java.time.Instant

/** One failed check: the field and the constraint code, never the rejected value. */
data class RejectedField(val field: String, val code: String)

/** The fields of Spring Boot's default error body (timestamp, status, error, path) plus the failed checks. */
data class RejectedRequestBody(
    val timestamp: Instant,
    val status: Int,
    val error: String,
    val path: String,
    val errors: List<RejectedField>,
)

/**
 * Answers requests rejected by validation or JSON parsing (security-privacy R5.2 and R8.2).
 *
 * Spring's default resolver logs each exception message, and those messages quote the rejected
 * values: names, phone numbers, whole encrypted payloads. Here the body and the single log line
 * carry only field names and constraint codes. Status codes are the ones Spring would use.
 */
@RestControllerAdvice
class RejectedRequestAdvice(private val clock: Clock) {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun invalidBody(ex: MethodArgumentNotValidException, request: HttpServletRequest): ResponseEntity<RejectedRequestBody> {
        val result = ex.bindingResult
        val errors = result.fieldErrors.map { RejectedField(it.field, it.code ?: INVALID) } +
            result.globalErrors.map { RejectedField(it.objectName, it.code ?: INVALID) }
        return reject(HttpStatus.BAD_REQUEST, request, errors)
    }

    /** Spring's built-in method validation, used by controllers without `@Validated`. */
    @ExceptionHandler(HandlerMethodValidationException::class)
    fun invalidArguments(ex: HandlerMethodValidationException, request: HttpServletRequest): ResponseEntity<RejectedRequestBody> {
        val errors = ex.parameterValidationResults.flatMap { result ->
            val parameter = result.methodParameter
            val name = (parameter.parameterName ?: "arg${parameter.parameterIndex}") + (result.containerIndex?.let { "[$it]" } ?: "")
            if (result is ParameterErrors) {
                result.fieldErrors.map { RejectedField("$name.${it.field}", it.code ?: INVALID) } +
                    result.globalErrors.map { RejectedField(name, it.code ?: INVALID) }
            } else {
                result.resolvableErrors.map { RejectedField(name, it.codes?.lastOrNull() ?: INVALID) }
            }
        }
        return reject(ex.statusCode, request, errors)
    }

    /** Raised by the method-validation proxy of `@Validated` controllers. */
    @ExceptionHandler(ConstraintViolationException::class)
    fun constraintViolation(ex: ConstraintViolationException, request: HttpServletRequest): ResponseEntity<RejectedRequestBody> {
        val errors = ex.constraintViolations.orEmpty().map {
            RejectedField(it.propertyPath.toString(), it.constraintDescriptor.annotation.annotationClass.java.simpleName)
        }
        return reject(HttpStatus.BAD_REQUEST, request, errors)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadableBody(ex: HttpMessageNotReadableException, request: HttpServletRequest): ResponseEntity<RejectedRequestBody> =
        reject(HttpStatus.BAD_REQUEST, request, listOf(unreadable(ex)))

    /** A query or path parameter that does not convert, such as a non-numeric `limit`. */
    @ExceptionHandler(TypeMismatchException::class)
    fun typeMismatch(ex: TypeMismatchException, request: HttpServletRequest): ResponseEntity<RejectedRequestBody> =
        reject(HttpStatus.BAD_REQUEST, request, listOf(RejectedField(ex.propertyName ?: PARAMETER, ex.errorCode)))

    private fun reject(status: HttpStatusCode, request: HttpServletRequest, errors: List<RejectedField>): ResponseEntity<RejectedRequestBody> {
        val path = endpoint(request)
        // A huge invalid batch must not turn into a huge log line or body.
        val shown = errors.take(MAX_REPORTED)
        // One line and no stack trace: a bad request is not a server fault.
        log.warn(
            "request rejected method={} path={} status={} errors={} {}",
            request.method,
            path,
            status.value(),
            errors.size,
            shown.joinToString(prefix = "[", postfix = "]") { "${it.field}:${it.code}" },
        )
        val body = RejectedRequestBody(clock.instant(), status.value(), HttpStatus.resolve(status.value())?.reasonPhrase.orEmpty(), path, shown)
        // A fixed content type: if content negotiation failed because the client does not accept
        // JSON, Spring would fall back to its default resolver, which logs the values.
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body)
    }

    /**
     * Jackson messages quote the offending input, so only its position is kept: known property
     * names and list indexes. The name of an unknown property is chosen by the client and dropped.
     */
    private fun unreadable(ex: HttpMessageNotReadableException): RejectedField {
        val causes = generateSequence(ex.cause) { it.cause }.toList()
        val jackson = causes.filterIsInstance<JacksonException>().firstOrNull() ?: return RejectedField(BODY, "unreadable")
        val unknownProperty = causes.any { it is PropertyBindingException }
        val path = if (unknownProperty) jackson.path.dropLast(1) else jackson.path
        val code = when {
            unknownProperty -> "unknownProperty"
            causes.any { it is StreamReadException } -> "malformedJson"
            else -> "invalidValue"
        }
        return RejectedField(jsonPath(path), code)
    }

    private fun jsonPath(path: List<JacksonException.Reference>): String =
        path.joinToString("") { ref -> ref.propertyName?.let { ".$it" } ?: "[${ref.index}]" }
            .removePrefix(".")
            .ifEmpty { BODY }

    // The mapping pattern rather than the raw URI, which can carry client-chosen ;parameters.
    private fun endpoint(request: HttpServletRequest): String =
        request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) as? String ?: request.servletPath

    private companion object {
        const val MAX_REPORTED = 10
        const val INVALID = "invalid"
        const val BODY = "body"
        const val PARAMETER = "parameter"
    }
}

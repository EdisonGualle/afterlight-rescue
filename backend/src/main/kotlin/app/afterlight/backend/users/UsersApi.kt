package app.afterlight.backend.users

import app.afterlight.protocol.RegistrationContact
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.Base64

data class ChallengeResponse(val challenge: String)

data class ContactDto(
    @field:NotBlank @field:Size(max = 64)
    val name: String,
    @field:Pattern(regexp = "^\\+[1-9][0-9]{6,14}$")
    val phone: String,
) {
    override fun toString(): String = "ContactDto(redacted)"
}

/** Binary fields are standard Base64. [signature] covers RegistrationMessage.bytes(...). */
data class RegisterRequest(
    @field:NotBlank @field:Size(max = 64)
    val signingKey: String,
    @field:NotBlank @field:Size(max = 128)
    val challenge: String,
    @field:NotBlank @field:Size(max = 128)
    val signature: String,
    @field:NotBlank @field:Size(max = 64)
    val displayName: String,
    @field:Size(min = 1, max = 5)
    val contacts: List<@Valid ContactDto>,
) {
    override fun toString(): String = "RegisterRequest(redacted)"
}

data class RegisterResponse(val status: RegistrationOutcome)

@RestController
@Validated
@RequestMapping("/api/v1/users")
class UsersController(private val challenges: ChallengeService, private val registration: RegistrationService) {

    @PostMapping("/challenge")
    fun challenge(): ChallengeResponse = ChallengeResponse(Base64.getEncoder().encodeToString(challenges.issue()))

    @PostMapping
    fun register(@Valid @RequestBody request: RegisterRequest): ResponseEntity<RegisterResponse> {
        val command = try {
            val decoder = Base64.getDecoder()
            RegisterCommand(
                signingKey = decoder.decode(request.signingKey),
                challenge = decoder.decode(request.challenge),
                signature = decoder.decode(request.signature),
                displayName = request.displayName,
                contacts = request.contacts.map { RegistrationContact(it.name, it.phone) },
            )
        } catch (_: IllegalArgumentException) {
            return ResponseEntity.badRequest().body(RegisterResponse(RegistrationOutcome.INVALID_REQUEST))
        }
        val outcome = registration.register(command)
        val status = when (outcome) {
            RegistrationOutcome.REGISTERED -> HttpStatus.OK
            RegistrationOutcome.INVALID_CHALLENGE, RegistrationOutcome.INVALID_SIGNATURE -> HttpStatus.UNAUTHORIZED
            RegistrationOutcome.INVALID_REQUEST -> HttpStatus.BAD_REQUEST
        }
        return ResponseEntity.status(status).body(RegisterResponse(outcome))
    }
}

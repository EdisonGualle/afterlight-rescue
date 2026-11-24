package app.afterlight.backend

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

/**
 * Optional sync server (P2). Devices upload envelopes when they regain Internet access.
 * The server verifies and stores envelopes but cannot read their encrypted payloads.
 */
@SpringBootApplication
@EnableScheduling
class AfterlightBackendApplication

fun main(args: Array<String>) {
    runApplication<AfterlightBackendApplication>(*args)
}

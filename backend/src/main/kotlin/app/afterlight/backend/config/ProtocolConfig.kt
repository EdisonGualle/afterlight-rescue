package app.afterlight.backend.config

import app.afterlight.backend.crypto.TinkSignatureVerifier
import app.afterlight.protocol.EnvelopeValidator
import app.afterlight.protocol.ProtocolLimits
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration(proxyBeanMethods = false)
class ProtocolConfig {

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun protocolLimits(): ProtocolLimits = ProtocolLimits()

    @Bean
    fun envelopeValidator(limits: ProtocolLimits): EnvelopeValidator =
        EnvelopeValidator(TinkSignatureVerifier, limits)
}

package app.afterlight.backend.config

import app.afterlight.backend.messaging.DirectEventSink
import app.afterlight.backend.messaging.EnvelopeEventHandler
import app.afterlight.backend.messaging.EventSink
import app.afterlight.backend.messaging.OutboxEnvelopeListener
import app.afterlight.backend.messaging.OutboxRelay
import app.afterlight.backend.messaging.OutboxStore
import app.afterlight.backend.notify.NewEnvelopeListener
import app.afterlight.backend.notify.NotificationService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.support.TransactionOperations
import java.time.Clock

/**
 * Event flow shared by both modes: SyncService -> outbox (same transaction) -> OutboxRelay -> EventSink.
 * The sink is Kafka when afterlight.messaging.mode=kafka (KafkaMessagingConfig), otherwise in-process.
 */
@Configuration(proxyBeanMethods = false)
class MessagingConfig {

    @Bean
    fun newEnvelopeListener(outbox: OutboxStore, clock: Clock): NewEnvelopeListener = OutboxEnvelopeListener(outbox, clock)

    @Bean
    fun envelopeEventHandler(notifications: NotificationService) = EnvelopeEventHandler(notifications)

    @Bean
    @ConditionalOnProperty(name = ["afterlight.messaging.mode"], havingValue = "direct", matchIfMissing = true)
    fun directEventSink(handler: EnvelopeEventHandler): EventSink = DirectEventSink(handler)

    @Bean
    fun outboxRelay(outbox: OutboxStore, sink: EventSink, tx: TransactionOperations, clock: Clock) = OutboxRelay(outbox, sink, tx, clock)
}

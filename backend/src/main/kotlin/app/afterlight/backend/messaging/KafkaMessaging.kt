package app.afterlight.backend.messaging

import org.apache.kafka.clients.admin.NewTopic
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.kafka.config.TopicBuilder
import org.springframework.kafka.core.KafkaOperations
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.CommonErrorHandler
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.stereotype.Component
import org.springframework.util.backoff.FixedBackOff
import java.util.concurrent.TimeUnit

/**
 * Kafka mode (afterlight.messaging.mode=kafka): the outbox relay publishes to Kafka and a
 * consumer group sends the notifications. Producer and consumer settings are in application.yaml.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = ["afterlight.messaging.mode"], havingValue = "kafka")
class KafkaMessagingConfig {

    /** Created by KafkaAdmin at startup; the broker has auto-creation disabled. */
    @Bean
    fun envelopesAcceptedTopic(): NewTopic = TopicBuilder.name(ENVELOPES_ACCEPTED_TOPIC).partitions(3).replicas(1).build()

    @Bean
    fun envelopesAcceptedDeadLetterTopic(): NewTopic = TopicBuilder.name("$ENVELOPES_ACCEPTED_TOPIC.DLT").partitions(3).replicas(1).build()

    /** Three retries one second apart, then the record goes to "<topic>.DLT" for inspection. */
    @Bean
    fun kafkaErrorHandler(template: KafkaOperations<*, *>): CommonErrorHandler =
        DefaultErrorHandler(DeadLetterPublishingRecoverer(template), FixedBackOff(1_000L, 3L))

    @Bean
    fun kafkaEventSink(template: KafkaTemplate<String, ByteArray>): EventSink = KafkaEventSink(template)
}

/** Waits for the broker acknowledgement, so the outbox marks an event published only once Kafka has it. */
class KafkaEventSink(private val template: KafkaTemplate<String, ByteArray>) : EventSink {
    override fun publish(event: OutboxEvent) {
        template.send(event.topic, event.key, event.payload).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private companion object {
        const val SEND_TIMEOUT_SECONDS = 10L
    }
}

@Component
@ConditionalOnProperty(name = ["afterlight.messaging.mode"], havingValue = "kafka")
class EnvelopeEventsConsumer(private val handler: EnvelopeEventHandler) {
    private val log = LoggerFactory.getLogger(javaClass)

    @KafkaListener(topics = [ENVELOPES_ACCEPTED_TOPIC], groupId = "afterlight-notifications")
    fun onEvent(record: ConsumerRecord<String, ByteArray>) {
        log.debug("envelope event partition={} offset={}", record.partition(), record.offset())
        handler.handle(record.value())
    }
}

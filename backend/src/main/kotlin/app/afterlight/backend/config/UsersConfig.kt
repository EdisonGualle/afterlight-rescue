package app.afterlight.backend.config

import app.afterlight.backend.crypto.TinkSignatureVerifier
import app.afterlight.backend.notify.LoggingNotificationDispatcher
import app.afterlight.backend.notify.NotificationDispatcher
import app.afterlight.backend.notify.NotificationService
import app.afterlight.backend.notify.NotificationStore
import app.afterlight.backend.users.ChallengeService
import app.afterlight.backend.users.Contact
import app.afterlight.backend.users.ContactCipher
import app.afterlight.backend.users.RegistrationService
import app.afterlight.backend.users.UserStore
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AfterlightProperties::class)
class UsersConfig {

    @Bean
    fun contactCipher(properties: AfterlightProperties) = ContactCipher(properties.contactsKeyBytes())

    @Bean
    fun challengeService(properties: AfterlightProperties, clock: Clock) =
        ChallengeService(properties.challengeSecretBytes(), clock, properties.challengeTtl)

    @Bean
    fun registrationService(challenges: ChallengeService, cipher: ContactCipher, users: UserStore, clock: Clock) =
        RegistrationService(challenges, TinkSignatureVerifier, cipher, users, clock)

    /** Replace by defining another NotificationDispatcher bean (SMS or push provider). */
    @Bean
    @ConditionalOnMissingBean(NotificationDispatcher::class)
    fun notificationDispatcher(): NotificationDispatcher = LoggingNotificationDispatcher()

    @Bean
    fun notificationService(
        users: UserStore,
        registration: RegistrationService,
        store: NotificationStore,
        dispatcher: NotificationDispatcher,
        clock: Clock,
        properties: AfterlightProperties,
    ): NotificationService {
        val center = properties.rescueCenter.takeIf { it.phone.isNotBlank() }?.let { Contact(it.name.ifBlank { "Rescue center" }, it.phone) }
        return NotificationService(users, registration, store, dispatcher, clock, properties.notifications.dailyLimitPerUser, center)
    }
}

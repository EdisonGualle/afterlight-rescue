package app.afterlight.backend.notify

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The dashboard reads these flags, so it never claims that a log-only alert reached someone. */
class NotificationDispatcherTest {

    @Test
    fun `the default log dispatcher says that nobody is contacted`() {
        val dispatcher = LoggingNotificationDispatcher()
        assertEquals("log", dispatcher.provider)
        assertFalse(dispatcher.reachesPeople)
    }

    @Test
    fun `a provider written as a lambda counts as reaching people`() {
        val dispatcher = NotificationDispatcher { true }
        assertEquals("custom", dispatcher.provider)
        assertTrue(dispatcher.reachesPeople)
    }
}

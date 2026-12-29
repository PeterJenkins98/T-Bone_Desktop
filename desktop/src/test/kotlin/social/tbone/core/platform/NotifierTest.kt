package social.tbone.core.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** F6 notifier: pure command construction + missing-binary no-op. */
class NotifierTest {

    @Test
    fun notifySendCommandCarriesAppNameTitleBody() {
        assertEquals(
            listOf("/usr/bin/notify-send", "--app-name=T-Bone Desktop", "T-Bone Desktop", "New reply to your note"),
            LinuxNotifier.buildCommand("/usr/bin/notify-send", "T-Bone Desktop", "New reply to your note"),
        )
    }

    @Test
    fun missingBinaryIsANoOpNotACrash() {
        val notifier = LinuxNotifier(binary = null)
        assertFalse(notifier.available)
        notifier.notify("title", "body") // must not throw
    }
}

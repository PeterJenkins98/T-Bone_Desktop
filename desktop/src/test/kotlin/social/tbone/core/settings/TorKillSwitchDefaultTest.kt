package social.tbone.core.settings

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.tbone.core.store.DesktopDatabase
import social.tbone.core.store.SettingsStore
import java.io.File

/**
 * Kill-switch default (user correction): off by default when Tor is not
 * configured on the device, on when it is — and a persisted user choice is
 * never overwritten by seeding.
 */
class TorKillSwitchDefaultTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var db: DesktopDatabase? = null

    @After
    fun tearDown() {
        db?.close()
        db = null
    }

    private fun openStore(dir: File = tmp.root): SettingsStore {
        runCatching { DesktopDatabase.current().close() }
        val opened = DesktopDatabase.open(dir)
        db = opened
        return SettingsStore(opened)
    }

    @Test
    fun unseededDefaultIsOff() {
        val settings = AppSettings(openStore())
        assertFalse(settings.torKillSwitch.value)
    }

    @Test
    fun seedingWithoutTorConfiguredLeavesOffAndUnpersisted() {
        val store = openStore()
        val settings = AppSettings(store)
        settings.seedTorKillSwitchDefault(torConfigured = false)
        assertFalse(settings.torKillSwitch.value)
        // Not persisted: providing Tor later can still seed ON.
        assertFalse(store.has(AppSettings.KEY_TOR_KILL_SWITCH))
        settings.seedTorKillSwitchDefault(torConfigured = true)
        assertTrue(settings.torKillSwitch.value)
    }

    @Test
    fun seedingWithTorConfiguredTurnsOnAndPersists() {
        val store = openStore()
        AppSettings(store).seedTorKillSwitchDefault(torConfigured = true)
        assertTrue(store.has(AppSettings.KEY_TOR_KILL_SWITCH))
        // A fresh AppSettings over the same store reads the persisted ON.
        assertTrue(AppSettings(store).torKillSwitch.value)
    }

    @Test
    fun persistedUserChoiceIsNeverOverwritten() {
        val store = openStore()
        val settings = AppSettings(store)
        settings.setTorKillSwitch(false) // user explicitly off
        settings.seedTorKillSwitchDefault(torConfigured = true)
        assertFalse(settings.torKillSwitch.value)

        settings.setTorKillSwitch(true) // user explicitly on
        settings.seedTorKillSwitchDefault(torConfigured = false)
        assertTrue(settings.torKillSwitch.value)
    }
}

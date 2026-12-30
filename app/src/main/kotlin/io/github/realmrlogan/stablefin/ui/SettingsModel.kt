package io.github.realmrlogan.stablefin.ui

import androidx.lifecycle.ViewModel
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.Limits
import io.github.realmrlogan.stablefin.download.Volumes
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.update.UpdateState
import io.github.realmrlogan.stablefin.update.Updates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SettingsModel(
    private val settings: SettingsStore,
    private val downloads: Downloads,
    volumes: Volumes,
    val hasMobileData: Boolean,
    private val appScope: CoroutineScope,
    private val updates: Updates,
    val signOut: () -> Unit,
) : ViewModel() {
    val update: StateFlow<UpdateState> = updates.state
    val rules: StateFlow<Settings> = settings.settings
    val server: String get() = settings.lastServer
    val hasCard: Boolean = volumes.all().any { it.isCard }
    val limits: Limits = DeviceDecoders.limits()
    val storageBytes: Long = volumes.all().minOf { it.totalBytes }

    fun checkForUpdate() {
        appScope.launch { updates.check() }
    }

    fun installUpdate() = updates.install()

    fun change(edit: (Settings) -> Settings) {
        val before = rules.value
        settings.update(edit)
        val after = rules.value
        if (before.wifiOnly != after.wifiOnly || before.onlyWhileCharging != after.onlyWhileCharging) {
            appScope.launch { downloads.start(rulesChanged = true) }
        }
    }
}

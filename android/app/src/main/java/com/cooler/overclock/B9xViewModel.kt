package com.cooler.overclock

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.cooler.overclock.core.B9xRepository
import com.cooler.overclock.core.LinkState
import com.cooler.overclock.core.ModelInfo
import com.cooler.overclock.core.ScannedDevice
import com.cooler.overclock.core.Snapshot
import com.cooler.overclock.core.TempSample
import com.cooler.overclock.core.ThemeMode
import com.cooler.overclock.core.UpdateChannel
import com.cooler.overclock.core.UpdateState
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

class B9xViewModel(application: Application) : AndroidViewModel(application) {

    val repo = B9xRepository(application)

    val snapshot: StateFlow<Snapshot?> = repo.snapshot
    val models: StateFlow<List<ModelInfo>> = repo.models
    val scanned: StateFlow<List<ScannedDevice>> = repo.scanned
    val scanning: StateFlow<Boolean> = repo.scanning
    val scanError: StateFlow<String?> = repo.scanError
    val linkState: StateFlow<LinkState> = repo.linkState
    val connectingMac: StateFlow<String?> = repo.connectingMac
    val demoModel: StateFlow<String> = repo.demoModel
    val demoTier: StateFlow<Int> = repo.demoTier
    val themeMode: StateFlow<ThemeMode> = repo.themeMode
    val autoCheckUpdate: StateFlow<Boolean> = repo.autoCheckUpdate
    val updateChannel: StateFlow<UpdateChannel> = repo.updateChannel
    val updateState: StateFlow<UpdateState> = repo.updateState
    val liveTempHistory: StateFlow<List<TempSample>> = repo.liveTempHistory
    val deviceTempHistoryFetchedAtMs: StateFlow<Long> = repo.deviceTempHistoryFetchedAtMs
    val messages = repo.messages

    fun action(type: String, build: JSONObject.() -> Unit = {}) = repo.sendAction(type, build)
    fun startDemo(modelCode: String, tier: Int, silent: Boolean = false) = repo.startDemo(modelCode, tier, silent)
    fun switchDemo(modelCode: String, tier: Int) = repo.switchDemo(modelCode, tier)
    fun connectTo(device: ScannedDevice): Boolean = repo.connectTo(device)
    fun disconnect() = repo.disconnect()
    fun startScan() = repo.startScan()
    fun stopScan() = repo.stopScan()
    fun hasBlePermissions(): Boolean = repo.hasBlePermissions()
    fun setThemeMode(mode: ThemeMode) = repo.setThemeMode(mode)
    fun setAutoCheckUpdate(enabled: Boolean) = repo.setAutoCheckUpdate(enabled)
    fun setUpdateChannel(channel: UpdateChannel) = repo.setUpdateChannel(channel)
    fun checkUpdate(silent: Boolean = false) = repo.checkUpdate(silent)
    fun clearLiveTempHistory() = repo.clearLiveTempHistory()
    fun toast(message: String) = repo.toast(message)
    fun setForeground(active: Boolean) = repo.setForeground(active)
    val nativeUnavailable: Boolean get() = repo.nativeUnavailable

    override fun onCleared() {
        repo.close()
        super.onCleared()
    }
}

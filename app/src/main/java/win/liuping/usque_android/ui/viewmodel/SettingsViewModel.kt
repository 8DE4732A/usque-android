package win.liuping.usque_android.ui.viewmodel

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import win.liuping.usque_android.data.GeoDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import win.liuping.usque_android.data.ConfigRepository
import win.liuping.usque_android.data.Settings
import win.liuping.usque_android.data.UsqueConfig
import win.liuping.usque_android.nativebridge.ErrorCode
import win.liuping.usque_android.nativebridge.UsqueException
import win.liuping.usque_android.nativebridge.UsqueNative

sealed interface EnrollUiState {
    data object Idle : EnrollUiState
    data object Loading : EnrollUiState
    data object Success : EnrollUiState
    data class Error(val message: String, val code: ErrorCode) : EnrollUiState
}

class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = ConfigRepository(app)

    private val _settings = MutableStateFlow(repo.loadSettings())
    val settings: StateFlow<Settings> = _settings

    private val _config = MutableStateFlow(repo.loadConfig() ?: UsqueConfig())
    val config: StateFlow<UsqueConfig> = _config

    private val _enrollState = MutableStateFlow<EnrollUiState>(EnrollUiState.Idle)
    val enrollState: StateFlow<EnrollUiState> = _enrollState

    fun update(settings: Settings) {
        _settings.value = settings
        viewModelScope.launch { repo.saveSettings(settings) }
    }

    private val _ruleMessage = MutableStateFlow<String?>(null)
    val ruleMessage: StateFlow<String?> = _ruleMessage

    fun saveRoutingRules(text: String) {
        if (_geoBusy.value) return
        _geoBusy.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    GeoDataStore.withPaths(getApplication()) { site, ip ->
                        mobile.Mobile.validateRoutingRulesWithGeo(text, site, ip)
                    }
                }
                update(_settings.value.copy(routingRules = text))
                _ruleMessage.value = "Rules saved. Reconnect to apply."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ruleMessage.value = e.message ?: "Invalid routing rules"
            } finally {
                _geoBusy.value = false
            }
        }
    }

    private val _geoBusy = MutableStateFlow(false)
    val geoBusy: StateFlow<Boolean> = _geoBusy
    private val _geoMessage = MutableStateFlow<String?>(null)
    val geoMessage: StateFlow<String?> = _geoMessage
    private val _geoSummary = MutableStateFlow<Map<GeoDataStore.Kind, String>>(emptyMap())
    val geoSummary: StateFlow<Map<GeoDataStore.Kind, String>> = _geoSummary
    private val _geoGroups = MutableStateFlow<String?>(null)
    val geoGroups: StateFlow<String?> = _geoGroups

    init { refreshGeoSummary() }

    private fun refreshGeoSummary() {
        _geoSummary.value = GeoDataStore.Kind.entries.associateWith {
            runCatching { GeoDataStore.summary(getApplication(), it) }.getOrDefault("Unavailable")
        }
    }

    private fun geoOperation(label: String, action: () -> Unit) {
        if (_geoBusy.value) return
        _geoBusy.value = true
        _geoMessage.value = label
        viewModelScope.launch {
            try {
                runInterruptible(Dispatchers.IO) { action() }
                _geoMessage.value = "Ready. Reconnect to apply changes."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _geoMessage.value = e.message ?: "Geodata operation failed"
            } finally {
                refreshGeoSummary()
                _geoBusy.value = false
            }
        }
    }

    fun downloadGeo(kind: GeoDataStore.Kind) = geoOperation("Downloading ${kind.fileName}…") {
        GeoDataStore.download(getApplication(), kind) { repo.loadSettings().routingRules }
    }

    fun importGeo(kind: GeoDataStore.Kind, uri: Uri) = geoOperation("Importing ${kind.fileName}…") {
        GeoDataStore.importFile(getApplication(), kind, uri) { repo.loadSettings().routingRules }
    }

    fun showGeoGroups(kind: GeoDataStore.Kind) = geoOperation("Reading ${kind.fileName}…") {
        _geoGroups.value = GeoDataStore.groups(getApplication(), kind)
    }

    fun dismissGeoGroups() { _geoGroups.value = null }

    fun updateConfigField(key: String, value: String) {
        repo.updateConfigFields(mapOf(key to value))
        _config.value = repo.loadConfig() ?: _config.value
    }

    fun enroll(jwt: String = "") {
        viewModelScope.launch {
            _enrollState.value = EnrollUiState.Loading
            try {
                val configJson = repo.loadConfigJson()
                    ?: run {
                        _enrollState.value = EnrollUiState.Error("No config found", ErrorCode.UNKNOWN)
                        return@launch
                    }
                val enrolled = UsqueNative.enrollExisting(configJson, jwt)
                repo.saveConfig(enrolled)
                _config.value = repo.loadConfig() ?: _config.value
                _enrollState.value = EnrollUiState.Success
            } catch (e: UsqueException) {
                _enrollState.value = EnrollUiState.Error(e.message ?: "Unknown error", e.code)
            } catch (e: Exception) {
                _enrollState.value = EnrollUiState.Error(e.message ?: "Unknown error", ErrorCode.UNKNOWN)
            }
        }
    }

    fun resetEnrollState() {
        _enrollState.value = EnrollUiState.Idle
    }

    fun clearConfig() {
        repo.clearConfig()
    }
}

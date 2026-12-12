package com.verbatim.recorder.data

import android.content.Context
import com.verbatim.recorder.audio.Preset
import com.verbatim.recorder.audio.RecordingConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("verbatim_settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _config = MutableStateFlow(readConfig())
    val config: StateFlow<RecordingConfig> = _config

    private val _preset = MutableStateFlow(prefs.getString(K_PRESET, Preset.MEETING.name) ?: Preset.MEETING.name)
    val preset: StateFlow<String> = _preset

    private val _autoBackup = MutableStateFlow(prefs.getBoolean(K_BACKUP, true))
    val autoBackup: StateFlow<Boolean> = _autoBackup

    private val _keepScreenOn = MutableStateFlow(prefs.getBoolean(K_SCREEN, false))
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn

    private val _inputDevice = MutableStateFlow(prefs.getString(K_INPUT, null))
    val inputDevice: StateFlow<String?> = _inputDevice

    private fun readConfig(): RecordingConfig =
        prefs.getString(K_CONFIG, null)?.let {
            runCatching { json.decodeFromString(RecordingConfig.serializer(), it) }.getOrNull()
        } ?: Preset.MEETING.config

    fun applyPreset(p: Preset) = save(p.config, p.name)

    fun updateConfig(transform: (RecordingConfig) -> RecordingConfig) = save(transform(_config.value), CUSTOM)

    private fun save(c: RecordingConfig, presetName: String) {
        _config.value = c
        _preset.value = presetName
        prefs.edit()
            .putString(K_CONFIG, json.encodeToString(RecordingConfig.serializer(), c))
            .putString(K_PRESET, presetName)
            .apply()
    }

    fun setAutoBackup(v: Boolean) { _autoBackup.value = v; prefs.edit().putBoolean(K_BACKUP, v).apply() }
    fun setKeepScreenOn(v: Boolean) { _keepScreenOn.value = v; prefs.edit().putBoolean(K_SCREEN, v).apply() }
    fun setInputDevice(key: String?) { _inputDevice.value = key; prefs.edit().putString(K_INPUT, key).apply() }

    fun presetLabel(): String = Preset.entries.firstOrNull { it.name == _preset.value }?.label ?: "Recording"

    companion object {
        const val CUSTOM = "CUSTOM"
        private const val K_CONFIG = "config"
        private const val K_PRESET = "preset"
        private const val K_BACKUP = "auto_backup"
        private const val K_SCREEN = "keep_screen_on"
        private const val K_INPUT = "input_device"
    }
}

package com.verbatim.recorder.data

import com.verbatim.recorder.S
import com.verbatim.recorder.R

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

    private fun boolFlow(key: String, def: Boolean) = MutableStateFlow(prefs.getBoolean(key, def))
    private fun setBool(flow: MutableStateFlow<Boolean>, key: String, v: Boolean) { flow.value = v; prefs.edit().putBoolean(key, v).apply() }

    private val _liveTranscribe = boolFlow("live_transcribe", false)
    val liveTranscribe: StateFlow<Boolean> = _liveTranscribe
    fun setLiveTranscribe(v: Boolean) = setBool(_liveTranscribe, "live_transcribe", v)

    private val _labelSpeakers = boolFlow("label_speakers", true)
    val labelSpeakers: StateFlow<Boolean> = _labelSpeakers
    fun setLabelSpeakers(v: Boolean) = setBool(_labelSpeakers, "label_speakers", v)

    private val _autoTitle = boolFlow("auto_title", true)
    val autoTitle: StateFlow<Boolean> = _autoTitle
    fun setAutoTitle(v: Boolean) = setBool(_autoTitle, "auto_title", v)

    private val _driveBackup = boolFlow("drive_backup", false)
    val driveBackup: StateFlow<Boolean> = _driveBackup
    fun setDriveBackup(v: Boolean) = setBool(_driveBackup, "drive_backup", v)

    private val _splitMinutes = MutableStateFlow(prefs.getInt("split_minutes", 0))
    /** 0 = never split; otherwise start a new file every N minutes. */
    val splitMinutes: StateFlow<Int> = _splitMinutes
    fun setSplitMinutes(v: Int) { _splitMinutes.value = v; prefs.edit().putInt("split_minutes", v).apply() }

    private fun intFlow(key: String, def: Int) = MutableStateFlow(prefs.getInt(key, def))
    private fun setInt(flow: MutableStateFlow<Int>, key: String, v: Int) { flow.value = v; prefs.edit().putInt(key, v).apply() }
    private fun strFlow(key: String, def: String) = MutableStateFlow(prefs.getString(key, def) ?: def)
    private fun setStr(flow: MutableStateFlow<String>, key: String, v: String) { flow.value = v; prefs.edit().putString(key, v).apply() }

    // Appearance
    private val _themeMode = strFlow("theme_mode", "dark") // system | dark | light
    val themeMode: StateFlow<String> = _themeMode
    fun setThemeMode(v: String) = setStr(_themeMode, "theme_mode", v)
    private val _dynamicColor = boolFlow("dynamic_color", false)
    val dynamicColor: StateFlow<Boolean> = _dynamicColor
    fun setDynamicColor(v: Boolean) = setBool(_dynamicColor, "dynamic_color", v)
    private val _accent = intFlow("accent", 0)
    val accent: StateFlow<Int> = _accent
    fun setAccent(v: Int) = setInt(_accent, "accent", v)
    private val _haptics = boolFlow("haptics", true)
    val haptics: StateFlow<Boolean> = _haptics
    fun setHaptics(v: Boolean) = setBool(_haptics, "haptics", v)

    // Privacy
    private val _appLock = boolFlow("app_lock", false)
    val appLock: StateFlow<Boolean> = _appLock
    fun setAppLock(v: Boolean) = setBool(_appLock, "app_lock", v)

    // First run
    private val _onboarded = boolFlow("onboarded", false)
    val onboarded: StateFlow<Boolean> = _onboarded
    fun setOnboarded(v: Boolean) = setBool(_onboarded, "onboarded", v)

    // Library view
    private val _sortBy = strFlow("sort_by", "date") // date | duration | name | size
    val sortBy: StateFlow<String> = _sortBy
    fun setSortBy(v: String) = setStr(_sortBy, "sort_by", v)
    private val _sortAsc = boolFlow("sort_asc", false)
    val sortAsc: StateFlow<Boolean> = _sortAsc
    fun setSortAsc(v: Boolean) = setBool(_sortAsc, "sort_asc", v)
    private val _compact = boolFlow("compact", false)
    val compact: StateFlow<Boolean> = _compact
    fun setCompact(v: Boolean) = setBool(_compact, "compact", v)

    // Transcription language ("" = phone default), high contrast, meeting mode, folder backup
    private val _txLanguage = strFlow("tx_language", "")
    val txLanguage: StateFlow<String> = _txLanguage
    fun setTxLanguage(v: String) = setStr(_txLanguage, "tx_language", v)
    private val _highContrast = boolFlow("high_contrast", false)
    val highContrast: StateFlow<Boolean> = _highContrast
    fun setHighContrast(v: Boolean) = setBool(_highContrast, "high_contrast", v)
    private val _calendarTitles = boolFlow("calendar_titles", false)
    val calendarTitles: StateFlow<Boolean> = _calendarTitles
    fun setCalendarTitles(v: Boolean) = setBool(_calendarTitles, "calendar_titles", v)
    private val _backupFolder = strFlow("backup_folder", "")
    /** SAF tree URI of a folder that gets a copy of every new recording ("" = off). */
    val backupFolder: StateFlow<String> = _backupFolder
    fun setBackupFolder(v: String) = setStr(_backupFolder, "backup_folder", v)

    // Storage
    private val _autoDeleteDays = intFlow("auto_delete_days", 0)
    val autoDeleteDays: StateFlow<Int> = _autoDeleteDays
    fun setAutoDeleteDays(v: Int) = setInt(_autoDeleteDays, "auto_delete_days", v)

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

    fun presetLabel(): String = Preset.entries.firstOrNull { it.name == _preset.value }?.label ?: S(R.string.recording)

    companion object {
        const val CUSTOM = "CUSTOM"
        private const val K_CONFIG = "config"
        private const val K_PRESET = "preset"
        private const val K_BACKUP = "auto_backup"
        private const val K_SCREEN = "keep_screen_on"
        private const val K_INPUT = "input_device"
    }
}

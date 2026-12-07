package com.voxa.sip.data.repository

import android.content.ContentResolver
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.reflect.TypeToken
import com.voxa.sip.R
import com.voxa.sip.data.model.BatteryProfile
import com.voxa.sip.data.model.CallIntegrationMode
import com.voxa.sip.data.model.IncomingCallMode
import com.voxa.sip.data.model.KeypadDesign
import com.voxa.sip.data.model.PreferredCodec
import com.voxa.sip.data.model.RedirectionBehavior
import com.voxa.sip.data.model.RegStatus
import com.voxa.sip.data.model.SipAccount
import com.voxa.sip.data.model.SrtpMode
import com.voxa.sip.data.model.ThemeMode
import com.voxa.sip.data.model.TurnTransport
import com.voxa.sip.util.CryptoHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.lang.reflect.Type
import java.util.UUID

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "voxa_accounts",
    // Without this, a corrupt preferences file throws CorruptionException on every
    // read, so the app crashed on launch until it was reinstalled.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class AccountRepository(private val context: Context) {

    private val gson: Gson = GsonBuilder()
        .registerTypeAdapter(PreferredCodec::class.java, object : JsonDeserializer<PreferredCodec> {
            override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): PreferredCodec? {
                return try {
                    PreferredCodec.valueOf(json.asString)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        })
        .registerTypeAdapter(SrtpMode::class.java, object : JsonDeserializer<SrtpMode> {
            override fun deserialize(json: JsonElement, typeOfT: Type, context: JsonDeserializationContext): SrtpMode {
                return try {
                    SrtpMode.valueOf(json.asString)
                } catch (_: IllegalArgumentException) {
                    SrtpMode.OPTIONAL
                }
            }
        })
        .create()

    private val accountsKey = stringPreferencesKey("accounts")
    private val ringtoneKey = stringPreferencesKey("global_ringtone")
    private val dndKey = booleanPreferencesKey("dnd_enabled")
    private val vibrateKey = booleanPreferencesKey("global_vibrate")
    private val themeKey = stringPreferencesKey("theme_mode")
    private val fontSizeKey = stringPreferencesKey("font_size_multiplier")
    private val appIconKey = stringPreferencesKey("app_icon_alias")
    private val keypadDesignKey = stringPreferencesKey("keypad_design")
    private val incomingCallModeKey = stringPreferencesKey("incoming_call_mode")
    private val defaultDomainKey = stringPreferencesKey("default_domain")
    private val lastDialedKey = stringPreferencesKey("last_dialed")
    private val deviceIdKey = stringPreferencesKey("device_id")
    private val batteryNoticeShownKey = booleanPreferencesKey("battery_notice_shown")
    private val autoRecordKey = booleanPreferencesKey("auto_record_enabled")
    private val globalNoiseCancellationKey = booleanPreferencesKey("global_noise_cancellation")
    private val proximityWakeLockKey = booleanPreferencesKey("proximity_wake_lock_enabled")
    private val globalEcEnabledKey = booleanPreferencesKey("software_ec_enabled")
    private val globalNsEnabledKey = booleanPreferencesKey("software_ns_enabled")
    private val globalAgcEnabledKey = booleanPreferencesKey("global_agc_enabled")
    private val fullScreenContactPhotoKey = booleanPreferencesKey("full_screen_contact_photo")
    private val savedLabelsKey = stringPreferencesKey("saved_labels")
    private val savedHostsKey = stringPreferencesKey("saved_hosts")

    private val turnServerKey = stringPreferencesKey("turn_server")
    private val turnUsernameKey = stringPreferencesKey("turn_username")
    private val turnPasswordKey = stringPreferencesKey("turn_password")
    private val turnTransportKey = stringPreferencesKey("turn_transport")

    // Groundwire-style Google Phone & Android Telecom integration settings
    private val callIntegrationModeKey = stringPreferencesKey("call_integration_mode")
    private val redirectionBehaviorKey = stringPreferencesKey("redirection_behavior")
    private val redirectionPrefixesKey = stringPreferencesKey("redirection_prefixes")
    private val syncSystemCallLogKey = booleanPreferencesKey("sync_system_call_log")

    // Battery & RFC 8599 Push Notification settings
    private val batteryProfileKey = stringPreferencesKey("battery_profile")
    private val pushEnabledKey = booleanPreferencesKey("push_enabled")
    private val pushProviderKey = stringPreferencesKey("push_provider")
    private val pushParamKey = stringPreferencesKey("push_param")
    private val pushTokenKey = stringPreferencesKey("push_token")

    val savedLabels: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val json = prefs[savedLabelsKey] ?: "[]"
        val type = object : TypeToken<List<String>>() {}.type
        runCatching { gson.fromJson<List<String>>(json, type) }.getOrNull().orEmpty()
    }

    val savedHosts: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val json = prefs[savedHostsKey] ?: "[]"
        val type = object : TypeToken<List<String>>() {}.type
        runCatching { gson.fromJson<List<String>>(json, type) }.getOrNull().orEmpty()
    }

    suspend fun addSavedLabel(label: String) {
        if (label.isBlank()) return
        context.dataStore.edit { prefs ->
            val type = object : TypeToken<List<String>>() {}.type
            val current = runCatching {
                gson.fromJson<List<String>>(prefs[savedLabelsKey] ?: "[]", type)
            }.getOrNull().orEmpty().toMutableSet()
            current.add(label)
            prefs[savedLabelsKey] = gson.toJson(current.toList())
        }
    }

    suspend fun addSavedHost(host: String) {
        if (host.isBlank()) return
        context.dataStore.edit { prefs ->
            val type = object : TypeToken<List<String>>() {}.type
            val current = runCatching {
                gson.fromJson<List<String>>(prefs[savedHostsKey] ?: "[]", type)
            }.getOrNull().orEmpty().toMutableSet()
            current.add(host)
            prefs[savedHostsKey] = gson.toJson(current.toList())
        }
    }

    companion object {
        private val _liveRegStatus = MutableStateFlow<Map<String, Pair<RegStatus, String>>>(emptyMap())
    }

    /**
     * Emits only when the persisted account list in DataStore actually changes
     * (never on transient registration status ticks). Prevents idle battery churn.
     */
    val savedAccounts: Flow<List<SipAccount>> = context.dataStore.data
        .catch { e ->
            android.util.Log.e("AccountRepo", "Failed to read stored accounts: ${e.message}", e)
            emit(emptyPreferences())
        }
        .map { prefs -> prefs[accountsKey] ?: "" }
        .distinctUntilChanged()
        .map { json ->
            if (json.isBlank()) return@map emptyList()
            val parsed = runCatching {
                val type = object : TypeToken<List<SipAccount>>() {}.type
                gson.fromJson<List<SipAccount>>(json, type)
            }.onFailure { e ->
                android.util.Log.e("AccountRepo", "Stored account list is unreadable: ${e.message}", e)
            }.getOrNull() ?: emptyList()
            parsed.map { unsecureAccount(it) }
        }

    val accounts: Flow<List<SipAccount>> = combine(
        savedAccounts,
        _liveRegStatus
    ) { accountList, statusMap ->
        accountList.map { acc ->
            if (!acc.isEnabled) {
                acc.copy(regStatus = RegStatus.UNREGISTERED, regStatusText = "Disabled")
            } else {
                val live = statusMap[acc.id]
                if (live != null) {
                    acc.copy(regStatus = live.first, regStatusText = live.second)
                } else {
                    acc.copy(regStatus = RegStatus.UNREGISTERED, regStatusText = "")
                }
            }
        }
    }

    val globalRingtone: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[ringtoneKey] ?: builtInRingtoneUri()
    }

    fun builtInRingtoneUri(): String =
        ContentResolver.SCHEME_ANDROID_RESOURCE + "://" +
            context.packageName + "/" + R.raw.voxa_ringtone

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        try { ThemeMode.valueOf(prefs[themeKey] ?: "Dark") } catch (_: Exception) { ThemeMode.Dark }
    }
    val dndEnabled: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[dndKey] ?: false }
    val globalVibrate: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[vibrateKey] ?: true }

    val fontSizeMultiplier: Flow<Float> = context.dataStore.data.map { prefs ->
        prefs[fontSizeKey]?.toFloatOrNull() ?: 1.0f
    }

    val appIconAlias: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[appIconKey] ?: "Default"
    }

    val keypadDesign: Flow<KeypadDesign> = context.dataStore.data.map { prefs ->
        try { KeypadDesign.valueOf(prefs[keypadDesignKey] ?: "Rounded") } catch (_: Exception) { KeypadDesign.Rounded }
    }

    val incomingCallMode: Flow<IncomingCallMode> = context.dataStore.data.map { prefs ->
        try { IncomingCallMode.valueOf(prefs[incomingCallModeKey] ?: "Slider") } catch (_: Exception) { IncomingCallMode.Slider }
    }

    // No hardcoded ISP IP default — Quick Provider Presets in AccountsScreen handle 1-tap setup
    val defaultDomain: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[defaultDomainKey] ?: ""
    }

    val lastDialedNumber: Flow<String?> = context.dataStore.data.map { it[lastDialedKey] }
    val deviceId: Flow<String?> = context.dataStore.data.map { it[deviceIdKey] }
    val autoRecordEnabled: Flow<Boolean> = context.dataStore.data.map { it[autoRecordKey] ?: false }
    val proximityWakeLockEnabled: Flow<Boolean> = context.dataStore.data.map { it[proximityWakeLockKey] ?: true }
    val batteryNoticeShown: Flow<Boolean> = context.dataStore.data.map { it[batteryNoticeShownKey] ?: false }
    val globalNoiseCancellation: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[globalNoiseCancellationKey] ?: true }
    val globalEcEnabled: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[globalEcEnabledKey] ?: false }
        .distinctUntilChanged()
    val globalNsEnabled: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[globalNsEnabledKey] ?: false }
        .distinctUntilChanged()
    val globalAgcEnabled: Flow<Boolean> = context.dataStore.data
        .map { prefs -> prefs[globalAgcEnabledKey] ?: true }
        .distinctUntilChanged()

    val turnServer: Flow<String> = context.dataStore.data.map { it[turnServerKey] ?: "" }.distinctUntilChanged()
    val turnUsername: Flow<String> = context.dataStore.data.map { it[turnUsernameKey] ?: "" }.distinctUntilChanged()
    val turnPassword: Flow<String> = context.dataStore.data
        .map { CryptoHelper.decryptFromStorage(it[turnPasswordKey] ?: "") }
        .distinctUntilChanged()
    val turnTransport: Flow<TurnTransport> = context.dataStore.data.map { prefs ->
        try { TurnTransport.valueOf(prefs[turnTransportKey] ?: "UDP") } catch (_: Exception) { TurnTransport.UDP }
    }.distinctUntilChanged()

    val fullScreenContactPhoto: Flow<Boolean> = context.dataStore.data.map { it[fullScreenContactPhotoKey] ?: false }.distinctUntilChanged()

    val callIntegrationMode: Flow<CallIntegrationMode> = context.dataStore.data.map { prefs ->
        try {
            CallIntegrationMode.valueOf(prefs[callIntegrationModeKey] ?: CallIntegrationMode.DISABLED.name)
        } catch (_: Exception) {
            CallIntegrationMode.DISABLED
        }
    }.distinctUntilChanged()

    val redirectionBehavior: Flow<RedirectionBehavior> = context.dataStore.data.map { prefs ->
        try {
            RedirectionBehavior.valueOf(prefs[redirectionBehaviorKey] ?: RedirectionBehavior.ASK_EVERY_TIME.name)
        } catch (_: Exception) {
            RedirectionBehavior.ASK_EVERY_TIME
        }
    }.distinctUntilChanged()

    val redirectionPrefixes: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[redirectionPrefixesKey] ?: "+880,01,096"
    }.distinctUntilChanged()

    val syncSystemCallLog: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[syncSystemCallLogKey] ?: true
    }.distinctUntilChanged()

    val batteryProfile: Flow<BatteryProfile> = context.dataStore.data.map { prefs ->
        try {
            BatteryProfile.valueOf(prefs[batteryProfileKey] ?: BatteryProfile.BALANCED.name)
        } catch (_: Exception) {
            BatteryProfile.BALANCED
        }
    }.distinctUntilChanged()
    val pushEnabled: Flow<Boolean> = context.dataStore.data.map { it[pushEnabledKey] ?: false }.distinctUntilChanged()
    val pushProvider: Flow<String> = context.dataStore.data.map { it[pushProviderKey] ?: "fcm" }.distinctUntilChanged()
    val pushParam: Flow<String> = context.dataStore.data.map { it[pushParamKey] ?: "com.voxa.sip" }.distinctUntilChanged()
    val pushToken: Flow<String> = context.dataStore.data
        .map { CryptoHelper.decryptFromStorage(it[pushTokenKey] ?: "") }
        .distinctUntilChanged()

    suspend fun getOrCreateDeviceId(): String {
        val current = context.dataStore.data.map { it[deviceIdKey] }.first()
        if (!current.isNullOrBlank()) return current
        val newId = UUID.randomUUID().toString()
        context.dataStore.edit { it[deviceIdKey] = newId }
        return newId
    }

    suspend fun setThemeMode(mode: ThemeMode) = context.dataStore.edit { it[themeKey] = mode.name }
    suspend fun setDnd(enabled: Boolean) = context.dataStore.edit { it[dndKey] = enabled }
    suspend fun setGlobalVibrate(enabled: Boolean) = context.dataStore.edit { it[vibrateKey] = enabled }
    suspend fun setFontSizeMultiplier(multiplier: Float) = context.dataStore.edit { it[fontSizeKey] = multiplier.toString() }
    suspend fun setAppIconAlias(alias: String) = context.dataStore.edit { it[appIconKey] = alias }
    suspend fun setKeypadDesign(design: KeypadDesign) = context.dataStore.edit { it[keypadDesignKey] = design.name }
    suspend fun setIncomingCallMode(mode: IncomingCallMode) = context.dataStore.edit { it[incomingCallModeKey] = mode.name }
    suspend fun setDefaultDomain(domain: String) = context.dataStore.edit { it[defaultDomainKey] = domain }
    suspend fun setLastDialedNumber(number: String) = context.dataStore.edit { it[lastDialedKey] = number }
    suspend fun setDeviceId(id: String) = context.dataStore.edit { it[deviceIdKey] = id }
    suspend fun setBatteryNoticeShown(shown: Boolean) = context.dataStore.edit { it[batteryNoticeShownKey] = shown }
    suspend fun setAutoRecordEnabled(enabled: Boolean) = context.dataStore.edit { it[autoRecordKey] = enabled }
    suspend fun setProximityWakeLockEnabled(enabled: Boolean) = context.dataStore.edit { it[proximityWakeLockKey] = enabled }
    suspend fun setGlobalNoiseCancellation(enabled: Boolean) = context.dataStore.edit { it[globalNoiseCancellationKey] = enabled }
    suspend fun setGlobalEcEnabled(enabled: Boolean) = context.dataStore.edit { it[globalEcEnabledKey] = enabled }
    suspend fun setGlobalNsEnabled(enabled: Boolean) = context.dataStore.edit { it[globalNsEnabledKey] = enabled }
    suspend fun setGlobalAgcEnabled(enabled: Boolean) = context.dataStore.edit { it[globalAgcEnabledKey] = enabled }

    suspend fun setTurnServer(server: String) = context.dataStore.edit { it[turnServerKey] = server.trim() }
    suspend fun setTurnUsername(username: String) = context.dataStore.edit { it[turnUsernameKey] = username.trim() }
    suspend fun setTurnPassword(password: String) = context.dataStore.edit {
        it[turnPasswordKey] = CryptoHelper.encryptForStorage(password.trim())
    }
    suspend fun setTurnTransport(tp: TurnTransport) = context.dataStore.edit { it[turnTransportKey] = tp.name }
    suspend fun setFullScreenContactPhoto(enabled: Boolean) = context.dataStore.edit { it[fullScreenContactPhotoKey] = enabled }

    suspend fun setCallIntegrationMode(mode: CallIntegrationMode) = context.dataStore.edit {
        it[callIntegrationModeKey] = mode.name
    }
    suspend fun setRedirectionBehavior(behavior: RedirectionBehavior) = context.dataStore.edit {
        it[redirectionBehaviorKey] = behavior.name
    }
    suspend fun setRedirectionPrefixes(prefixes: String) = context.dataStore.edit {
        it[redirectionPrefixesKey] = prefixes.trim()
    }
    suspend fun setSyncSystemCallLog(enabled: Boolean) = context.dataStore.edit {
        it[syncSystemCallLogKey] = enabled
    }
    suspend fun setBatteryProfile(profile: BatteryProfile) = context.dataStore.edit {
        it[batteryProfileKey] = profile.name
    }
    suspend fun setPushEnabled(enabled: Boolean) = context.dataStore.edit {
        it[pushEnabledKey] = enabled
    }
    suspend fun setPushProvider(provider: String) = context.dataStore.edit {
        it[pushProviderKey] = provider.trim()
    }
    suspend fun setPushParam(param: String) = context.dataStore.edit {
        it[pushParamKey] = param.trim()
    }
    suspend fun setPushToken(token: String) = context.dataStore.edit {
        it[pushTokenKey] = CryptoHelper.encryptForStorage(token.trim())
    }

    suspend fun setGlobalRingtone(uri: String?) {
        context.dataStore.edit { prefs ->
            if (uri == null) prefs.remove(ringtoneKey)
            else prefs[ringtoneKey] = uri
        }
    }

    suspend fun resetSettings() = context.dataStore.edit { prefs ->
        prefs.remove(themeKey)
        prefs.remove(fontSizeKey)
        prefs.remove(appIconKey)
        prefs.remove(keypadDesignKey)
        prefs.remove(incomingCallModeKey)
        prefs.remove(defaultDomainKey)
        prefs.remove(callIntegrationModeKey)
        prefs.remove(redirectionBehaviorKey)
        prefs.remove(redirectionPrefixesKey)
        prefs.remove(syncSystemCallLogKey)
        prefs.remove(ringtoneKey)
        prefs.remove(dndKey)
        prefs.remove(vibrateKey)
        prefs.remove(fullScreenContactPhotoKey)
    }

    private fun parseAccountsFromPrefs(json: String?): List<SipAccount> {
        if (json.isNullOrBlank()) return emptyList()
        val type = object : TypeToken<List<SipAccount>>() {}.type
        return runCatching { gson.fromJson<List<SipAccount>>(json, type) }
            .getOrNull()
            .orEmpty()
            .map { unsecureAccount(it) }
    }

    suspend fun saveAccounts(list: List<SipAccount>) {
        val secured = list.map { secureAccount(it) }
        val json = gson.toJson(secured)
        context.dataStore.edit { prefs ->
            prefs[accountsKey] = json
        }
    }

    suspend fun saveAccount(account: SipAccount) {
        context.dataStore.edit { prefs ->
            val current = parseAccountsFromPrefs(prefs[accountsKey]).toMutableList()
            val index = current.indexOfFirst { it.id == account.id }
            if (index >= 0) {
                current[index] = account
            } else {
                current.add(account)
            }
            prefs[accountsKey] = gson.toJson(current.map { secureAccount(it) })
        }
    }

    suspend fun deleteAccount(id: String) {
        context.dataStore.edit { prefs ->
            val current = parseAccountsFromPrefs(prefs[accountsKey]).filter { it.id != id }
            prefs[accountsKey] = gson.toJson(current.map { secureAccount(it) })
        }
        _liveRegStatus.value = _liveRegStatus.value - id
    }

    suspend fun setDefault(id: String) {
        context.dataStore.edit { prefs ->
            val current = parseAccountsFromPrefs(prefs[accountsKey]).map { it.copy(isDefault = (it.id == id)) }
            prefs[accountsKey] = gson.toJson(current.map { secureAccount(it) })
        }
    }

    suspend fun updateRegStatus(accountId: String, status: RegStatus, text: String = "") {
        val current = _liveRegStatus.value.toMutableMap()
        current[accountId] = Pair(status, text)
        _liveRegStatus.value = current
    }

    /**
     * Exports all SIP accounts inside a PBKDF2 + AES-256-GCM passphrase-encrypted JSON envelope.
     * Never exports plaintext passwords.
     */
    suspend fun exportEncryptedBackup(passphrase: String): String {
        val current = accounts.first().map {
            it.copy(regStatus = RegStatus.UNREGISTERED, regStatusText = "")
        }
        val plainJson = gson.toJson(current)
        return CryptoHelper.encryptBackupPayload(plainJson, passphrase)
    }

    /**
     * Imports accounts from a passphrase-encrypted `.voxabackup` payload, merging atomically by ID.
     */
    suspend fun importEncryptedBackup(envelopeJson: String, passphrase: String): Int {
        val plainJson = CryptoHelper.decryptBackupPayload(envelopeJson, passphrase)
        val type = object : TypeToken<List<SipAccount>>() {}.type
        val imported = gson.fromJson<List<SipAccount>>(plainJson, type).orEmpty()
        if (imported.isEmpty()) return 0

        context.dataStore.edit { prefs ->
            val merged = parseAccountsFromPrefs(prefs[accountsKey]).associateBy { it.id }.toMutableMap()
            for (acc in imported) {
                merged[acc.id] = acc.copy(regStatus = RegStatus.UNREGISTERED, regStatusText = "")
            }
            prefs[accountsKey] = gson.toJson(merged.values.map { secureAccount(it) })
        }
        return imported.size
    }

    private fun secureAccount(acc: SipAccount): SipAccount {
        val sanitized = acc.copy(regStatus = RegStatus.UNREGISTERED, regStatusText = "")
        if (sanitized.password.isBlank()) return sanitized
        return sanitized.copy(password = CryptoHelper.encryptForStorage(sanitized.password))
    }

    private fun unsecureAccount(acc: SipAccount): SipAccount {
        val decodedPass = if (acc.password.isBlank()) "" else CryptoHelper.decryptFromStorage(acc.password)
        return acc.copy(password = decodedPass)
    }
}

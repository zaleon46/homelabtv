package dev.homelabtv.ui

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dev.homelabtv.data.ChannelGuide
import dev.homelabtv.data.ChannelRepository
import dev.homelabtv.data.GuideRepository
import dev.homelabtv.data.GuideState
import dev.homelabtv.data.PhysicalChannel
import dev.homelabtv.data.Program
import dev.homelabtv.data.ScannedStation
import dev.homelabtv.data.TunerPreference
import dev.homelabtv.data.XmltvTime
import dev.homelabtv.data.auditLineup
import dev.homelabtv.data.channelMajor
import dev.homelabtv.data.channelMinor
import dev.homelabtv.data.normalizeChannelNumber
import dev.homelabtv.data.preferredLineup
import dev.homelabtv.ui.guide.GuideCategoryScope
import dev.homelabtv.ui.guide.GuideDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class Reminder(val channel: String, val title: String, val startMillis: Long)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("homelab_prefs", Context.MODE_PRIVATE)
    private val guideRepository = GuideRepository(app)
    private val channelRepository = ChannelRepository(app)

    val guideState: StateFlow<GuideState> = guideRepository.state

    private var scannedChannels = listOf<PhysicalChannel>()

    var tunerPreference by mutableStateOf(TunerPreference.fromPreference(prefs.getString("tuner_preference", null)))
        private set

    var physicalChannels by mutableStateOf(listOf<PhysicalChannel>())
        private set

    var currentChannelIndex by mutableIntStateOf(0)
        private set
    private var previousChannelIndex = -1

    var serverUrl by mutableStateOf(prefs.getString("server_url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL)
        private set

    var numberEntryMode by mutableStateOf(loadNumberEntryMode())
        private set

    var quickThreshold by mutableIntStateOf(prefs.getInt("quick_threshold", 5).coerceIn(1, 8))
        private set

    var guideDensity by mutableStateOf(GuideDensity.fromPreference(prefs.getString("guide_density", null)))
        private set

    var guideCategoryScope by mutableStateOf(
        GuideCategoryScope.fromPreference(prefs.getString("guide_category_scope", null)),
    )
        private set

    fun updateGuideCategoryScope(scope: GuideCategoryScope) {
        if (guideCategoryScope == scope) return
        guideCategoryScope = scope
        prefs.edit().putString("guide_category_scope", scope.name).apply()
    }

    fun cycleGuideDensity() {
        guideDensity = guideDensity.next()
        prefs.edit().putString("guide_density", guideDensity.name).apply()
    }

    fun cycleNumberEntryMode() {
        numberEntryMode =
            when (numberEntryMode) {
                NumberEntryMode.AUTO -> NumberEntryMode.LEADING_ZERO
                NumberEntryMode.LEADING_ZERO -> NumberEntryMode.QUICK
                NumberEntryMode.QUICK -> NumberEntryMode.AUTO
            }
        prefs.edit().putString("number_entry_mode", numberEntryMode.name).apply()
    }

    fun cycleQuickThreshold() {
        quickThreshold = if (quickThreshold >= 8) 1 else quickThreshold + 1
        prefs.edit().putInt("quick_threshold", quickThreshold).apply()
    }

    private fun loadNumberEntryMode(): NumberEntryMode {
        prefs.getString("number_entry_mode", null)?.let { stored ->
            try {
                return NumberEntryMode.valueOf(stored)
            } catch (_: IllegalArgumentException) {}
        }
        // Migrate the old boolean setting; new installs default to AUTO
        return if (prefs.getBoolean("number_entry_quick", false)) NumberEntryMode.QUICK
        else NumberEntryMode.AUTO
    }

    /** Number entry uses the same rules in live TV and the guide. */
    fun isMajorEntryComplete(prefix: String): Boolean =
        majorEntryComplete(prefix, physicalChannels.map { it.displayNumber }, numberEntryMode, quickThreshold)

    val fallbackInputId: String? by lazy { channelRepository.defaultTunerInputId() }

    val currentChannel: PhysicalChannel?
        get() = physicalChannels.getOrNull(currentChannelIndex)

    private var refreshJob: Job? = null
    private var refreshingUrl: String? = null

    init {
        scannedChannels = channelRepository.getPhysicalChannels()
        applyTunerPreference()
        viewModelScope.launch {
            guideRepository.loadCache(serverUrl)
            while (true) {
                val remaining = guideRepository.remainingRefreshDelay()
                if (remaining > 0) {
                    delay(remaining)
                    continue
                }
                refreshNow()
                refreshJob?.join()
                // A cancelled request (e.g. editing the server address) must
                // not spin in a tight loop.
                if (guideRepository.remainingRefreshDelay() == 0L) delay(1_000)
            }
        }
        viewModelScope.launch {
            // Delay first: Main.immediate would otherwise run checkReminders()
            // synchronously inside the constructor, before the reminder
            // properties below are initialized
            while (true) {
                delay(15_000)
                checkReminders()
            }
        }
    }

    fun refreshNow() {
        val url = serverUrl
        if (refreshJob?.isActive == true && refreshingUrl == url) return
        refreshJob?.cancel()
        refreshingUrl = url
        refreshJob = viewModelScope.launch { refreshGuide(url) }
    }

    private suspend fun refreshGuide(url: String) {
        if (!guideRepository.refresh(url) || url != serverUrl) return
        // Only log after a successful live refresh, and only in debug builds.
        val flags = getApplication<Application>().applicationInfo.flags
        if ((flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0 || scannedChannels.isEmpty()) return
        val audit = auditLineup(
            scannedChannels.map { ScannedStation(it.displayNumber, it.displayName) },
            guideState.value.channels,
        )
        Log.d("HomelabMapping", "Tuner rows=${audit.tunerRows}; distinct numbers=${audit.distinctNumbers}; " +
            "server mappings=${audit.serverMappings}; exact matches=${audit.exactMatches}; " +
            "unmapped=${audit.unmapped.size}; empty schedules=${audit.emptySchedules.size}; " +
            "server-only=${audit.serverOnly.size}")
        for (station in audit.unmapped) {
            val fallback = station.nameFallbackNumbers.joinToString(", ").ifEmpty { "none" }
            Log.d("HomelabMapping", "UNMAPPED ${station.number}: ${station.names.joinToString(" / ")}; name fallback=$fallback")
        }
        for (mapping in audit.emptySchedules) {
            Log.d("HomelabMapping", "EMPTY SCHEDULE ${mapping.physical_channel}: ${mapping.name}")
        }
        for (mapping in audit.serverOnly) {
            Log.d("HomelabMapping", "SERVER ONLY ${mapping.physical_channel}: ${mapping.name}")
        }
        Log.d("HomelabMapping", "Lineup comparison complete")
    }

    /** Re-query TvContract, e.g. after READ_TV_LISTINGS is granted or a channel rescan. */
    fun reloadChannels() {
        scannedChannels = channelRepository.getPhysicalChannels()
        applyTunerPreference()
    }

    fun updateTunerPreference(preference: TunerPreference) {
        if (preference == tunerPreference) return
        tunerPreference = preference
        prefs.edit().putString("tuner_preference", tunerPreference.name).apply()
        applyTunerPreference()
        rememberCurrentChannel()
    }

    private fun applyTunerPreference() {
        val stayOn = currentChannel
        val previous = physicalChannels.getOrNull(previousChannelIndex)
        physicalChannels = preferredLineup(
            scannedChannels, tunerPreference, PhysicalChannel::displayNumber, PhysicalChannel::broadcastStandard,
        )
        // Prefer the exact tuner row, then its virtual number. If the current
        // version was hidden, select its remaining counterpart automatically.
        currentChannelIndex = stayOn?.let { indexOfChannelId(it.id, it.displayNumber) ?: indexOfChannelNumber(it.displayNumber) }
            ?: restoreLastChannelIndex()
        // Don't let jump-back indices point at unrelated rows after filtering.
        previousChannelIndex = previous?.let {
            indexOfChannelId(it.id, it.displayNumber) ?: indexOfChannelNumber(it.displayNumber)
        }?.takeIf { it != currentChannelIndex } ?: -1
        Log.d("HomelabLineup", "${tunerPreference.label}: ${physicalChannels.size}/${scannedChannels.size} channels visible")
    }

    private fun restoreLastChannelIndex(): Int {
        val saved = prefs.getString("last_channel", null) ?: return 0
        val savedId = prefs.getLong("last_channel_id", -1L)
        return indexOfChannelId(savedId, saved) ?: indexOfChannelNumber(saved) ?: 0
    }

    private fun indexOfChannelId(id: Long, displayNumber: String): Int? {
        val target = normalizeChannelNumber(displayNumber)
        return physicalChannels.indexOfFirst {
            it.id == id && normalizeChannelNumber(it.displayNumber) == target
        }.takeIf { it >= 0 }
    }

    private fun indexOfChannelNumber(displayNumber: String): Int? {
        val target = normalizeChannelNumber(displayNumber)
        val preferred = tunerPreference.preferred
        val matches = physicalChannels.withIndex().filter { normalizeChannelNumber(it.value.displayNumber) == target }
        return (matches.firstOrNull { preferred != null && it.value.broadcastStandard == preferred }
            ?: matches.firstOrNull())?.index
    }

    fun updateServerUrl(url: String) {
        if (url == serverUrl) return
        refreshJob?.cancel()
        serverUrl = url
        prefs.edit().putString("server_url", url).apply()
    }

    // ----- channel selection (tracks the previous channel for jump-back) -----

    private fun selectChannel(index: Int) {
        if (index == currentChannelIndex || index !in physicalChannels.indices) return
        previousChannelIndex = currentChannelIndex
        currentChannelIndex = index
        rememberCurrentChannel()
    }

    private fun rememberCurrentChannel() {
        // Keep both the exact tuner row and a rescan-safe channel number.
        val selected = currentChannel ?: return
        prefs.edit()
            .putString("last_channel", selected.displayNumber)
            .putLong("last_channel_id", selected.id)
            .apply()
    }

    /** Swap back to the channel watched before this one ("last channel" key). */
    fun jumpBack(): Boolean {
        if (previousChannelIndex !in physicalChannels.indices) return false
        selectChannel(previousChannelIndex)
        return true
    }

    fun zap(delta: Int) {
        val size = physicalChannels.size
        if (size == 0) return
        selectChannel(((currentChannelIndex + delta) % size + size) % size)
    }

    /**
     * Tune directly to a typed channel number like "7.1" or "20.3". A major-only
     * entry ("13", "7") goes to that station's .1 subchannel, falling back to the
     * lowest subchannel that exists. False if no match.
     */
    fun tuneToNumber(entry: String): Boolean {
        val cleaned = entry.trim().trimEnd('.')
        if (cleaned.isEmpty()) return false
        val major = cleaned.substringBefore('.').toIntOrNull() ?: return false
        val minor = cleaned.substringAfter('.', "").toIntOrNull()

        val majorMatches = physicalChannels.withIndex().filter { majorOf(it.value) == major }
        val match =
            if (minor != null) {
                majorMatches.firstOrNull { minorOf(it.value) == minor }
            } else {
                majorMatches.firstOrNull { minorOf(it.value) == 1 }
                    ?: majorMatches.minByOrNull { minorOf(it.value) }
            }
        if (match == null) return false
        selectChannel(indexOfChannelNumber(match.value.displayNumber) ?: match.index)
        return true
    }

    private fun majorOf(channel: PhysicalChannel): Int = channelMajor(channel.displayNumber)

    private fun minorOf(channel: PhysicalChannel): Int = channelMinor(channel.displayNumber)

    /** Tune to the exact scanned row chosen in the live channel picker. */
    fun tuneToPhysicalChannel(channel: PhysicalChannel): Boolean {
        val index = indexOfChannelId(channel.id, channel.displayNumber) ?: return false
        selectChannel(index)
        return true
    }

    /** Tune to the physical channel a guide row is mapped to. False if no tuner match. */
    fun tuneTo(guide: ChannelGuide): Boolean {
        val target = normalizeChannelNumber(guide.physical_channel)
        val index = guide.tunerChannelId?.let { indexOfChannelId(it, target) }
            ?: indexOfChannelNumber(target) ?: -1
        if (index >= 0) {
            selectChannel(index)
            return true
        }
        return false
    }

    // ----- program reminders -----

    private val gson = Gson()

    var reminders by mutableStateOf(loadReminders())
        private set

    /** The reminder whose show is starting right now, if any — drives the banner. */
    var dueReminder by mutableStateOf<Reminder?>(null)
        private set

    private fun loadReminders(): List<Reminder> =
        try {
            val json = prefs.getString("reminders", null)
            if (json == null) emptyList()
            else gson.fromJson(json, object : TypeToken<List<Reminder>>() {}.type)
        } catch (e: Exception) {
            emptyList()
        }

    private fun saveReminders() {
        prefs.edit().putString("reminders", gson.toJson(reminders)).apply()
    }

    /** @return true if a reminder was added, false if an existing one was removed. */
    fun toggleReminder(channel: ChannelGuide, program: Program): Boolean {
        val start = XmltvTime.parse(program.start) ?: return false
        val number = normalizeChannelNumber(channel.physical_channel)
        val existing = reminders.firstOrNull { it.channel == number && it.startMillis == start }
        reminders =
            if (existing != null) reminders - existing
            else reminders + Reminder(number, program.title ?: "Program", start)
        saveReminders()
        return existing == null
    }

    private fun checkReminders() {
        val now = System.currentTimeMillis()
        // Drop reminders whose show is long underway
        val stale = reminders.filter { it.startMillis + STALE_REMINDER_MS < now }
        if (stale.isNotEmpty()) {
            reminders = reminders - stale.toSet()
            saveReminders()
        }
        if (dueReminder == null) {
            val due = reminders.firstOrNull { it.startMillis - 30_000 <= now }
            if (due != null) {
                dueReminder = due
                reminders = reminders - due
                saveReminders()
            }
        }
    }

    fun watchReminder() {
        dueReminder?.let { tuneToNumber(it.channel) }
        dueReminder = null
    }

    fun dismissReminder() {
        dueReminder = null
    }

    companion object {
        const val DEFAULT_SERVER_URL = ""
        private const val STALE_REMINDER_MS = 5L * 60 * 1000
    }
}

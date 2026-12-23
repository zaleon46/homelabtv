package dev.homelabtv.data

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class GuideState(
    val channels: List<ChannelGuide> = emptyList(),
    val isOnline: Boolean = false,
    val lastUpdatedMillis: Long? = null,
    val hasLoadedCache: Boolean = false,
    val genreIndex: GuideGenreIndex = GuideGenreIndex.EMPTY,
    val timeIndex: GuideTimeIndex = GuideTimeIndex.EMPTY,
    val scheduleIndex: GuideScheduleIndex = GuideScheduleIndex.EMPTY,
    val hasCheckedServer: Boolean = false,
)

/**
 * Offline-first guide source. Serialize disk operations; a failed or cancelled
 * request cannot publish a partial cache or replace the last good guide.
 */
class GuideRepository(context: Context) {
    private val gson = Gson()
    private val guideType = object : TypeToken<List<ChannelGuide>>() {}.type
    private val cacheFile = File(context.filesDir, "guide_cache.json")
    private val atomicCache = AtomicFile(cacheFile)
    private var cacheNeedsWrite = false
    private var nextCheckElapsed = 0L

    companion object {
        private val operations = Mutex()
        // Retain exactly one prepared guide in this process. Sony foreground
        // relaunches recreate the activity/ViewModel, not necessarily the process.
        private var memory: MemoryGuide? = null
    }

    private data class MemoryGuide(
        val serverKey: String,
        val state: GuideState,
        val nextCheckElapsed: Long,
        val cacheNeedsWrite: Boolean,
    )

    private val _state = MutableStateFlow(GuideState())
    val state: StateFlow<GuideState> = _state

    fun remainingRefreshDelay(): Long =
        (nextCheckElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    private fun GuideState.withGuide(guide: List<ChannelGuide>): GuideState {
        val started = SystemClock.elapsedRealtime()
        val times = GuideTimeIndex.build(guide)
        val timestampsDone = SystemClock.elapsedRealtime()
        val genres = GuideGenreIndex.build(guide)
        val genresDone = SystemClock.elapsedRealtime()
        val schedule = GuideScheduleIndex.build(guide, times)
        Log.d("HomelabGuide", "Guide indexes: timestamps=${timestampsDone - started} ms; genres=${genresDone - timestampsDone} ms; schedule=${SystemClock.elapsedRealtime() - genresDone} ms")
        return copy(
            channels = guide,
            genreIndex = genres,
            timeIndex = times,
            scheduleIndex = schedule,
        )
    }

    private fun keepInMemory(serverUrl: String, value: GuideState) {
        val key = guideBaseUrl(serverUrl)?.toString() ?: return
        memory = MemoryGuide(key, value, nextCheckElapsed, cacheNeedsWrite)
    }

    suspend fun loadCache(serverUrl: String): Unit = operations.withLock {
        val started = SystemClock.elapsedRealtime()
        val key = guideBaseUrl(serverUrl)?.toString()
        val retained = memory?.takeIf { key != null && it.serverKey == key }
        if (retained != null) {
            nextCheckElapsed = retained.nextCheckElapsed
            cacheNeedsWrite = retained.cacheNeedsWrite
            if (!retained.state.scheduleIndex.covers(System.currentTimeMillis(), MIN_CACHED_COVERAGE_MS)) {
                nextCheckElapsed = started
            }
            _state.value = retained.state
            Log.d("HomelabGuide", "Prepared memory cache in ${SystemClock.elapsedRealtime() - started} ms; refresh in ${remainingRefreshDelay()} ms")
            return@withLock
        }
        val cachedState = withContext(Dispatchers.IO) {
            try {
                val diskStarted = SystemClock.elapsedRealtime()
                val raw = readCache()
                val diskDone = SystemClock.elapsedRealtime()
                val cached = raw?.let { sanitizeGuideArtwork(it, guideBaseUrl(serverUrl)) }
                Log.d("HomelabGuide", "Disk cache read=${diskDone - diskStarted} ms; artwork validation=${SystemClock.elapsedRealtime() - diskDone} ms")
                val prepared = cached?.let { GuideState().withGuide(it) } ?: GuideState()
                prepared.copy(
                    lastUpdatedMillis = if (cached != null) cacheFile.lastModified() else null,
                    hasLoadedCache = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A syntactically valid but structurally corrupt cache is not usable.
                GuideState(hasLoadedCache = true)
            }
        }
        nextCheckElapsed = SystemClock.elapsedRealtime() +
            initialGuideRefreshDelay(cachedState.scheduleIndex, System.currentTimeMillis())
        _state.value = cachedState
        keepInMemory(serverUrl, cachedState)
        Log.d("HomelabGuide", "Disk cache prepared in ${SystemClock.elapsedRealtime() - started} ms; refresh in ${remainingRefreshDelay()} ms")
    }

    suspend fun refresh(serverUrl: String): Boolean = operations.withLock {
        val started = SystemClock.elapsedRealtime()
        try {
            val updated = withContext(Dispatchers.IO) {
                val url = requireNotNull(guideBaseUrl(serverUrl)) { "Invalid guide server URL" }
                val guide = sanitizeGuideArtwork(RetrofitClient.getInstance(serverUrl).getEnrichedGuide(), url)
                val existing = _state.value
                val changed = guide != existing.channels
                val next = if (changed || !existing.scheduleIndex.zoneMatches()) existing.withGuide(guide) else existing

                currentCoroutineContext().ensureActive()
                if (changed || cacheNeedsWrite || !cacheFile.exists()) {
                    try {
                        writeCache(guide)
                        cacheNeedsWrite = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        cacheNeedsWrite = true
                        // Live listings can still be used when the disk is full.
                        Log.w("HomelabGuide", "Unable to update offline guide cache")
                    }
                }
                next.copy(isOnline = true, lastUpdatedMillis = System.currentTimeMillis(), hasCheckedServer = true)
            }
            // withContext returns on the caller dispatcher; cancellation of an
            // old server request prevents publishing that request's result.
            nextCheckElapsed = SystemClock.elapsedRealtime() + GUIDE_REFRESH_INTERVAL_MS
            _state.value = updated
            keepInMemory(serverUrl, updated)
            Log.d("HomelabGuide", "Background refresh completed in ${SystemClock.elapsedRealtime() - started} ms")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            nextCheckElapsed = SystemClock.elapsedRealtime() +
                failedGuideRefreshDelay(_state.value.scheduleIndex, System.currentTimeMillis())
            val offline = _state.value.copy(isOnline = false, hasCheckedServer = true)
            _state.value = offline
            // Do not relabel a retained guide from an old server as a new
            // server's cache after an unsuccessful settings change.
            if (memory?.serverKey == guideBaseUrl(serverUrl)?.toString()) keepInMemory(serverUrl, offline)
            Log.d("HomelabGuide", "Refresh failed; retained cached guide")
            false
        }
    }

    private fun readCache(): List<ChannelGuide>? = try {
        atomicCache.openRead().use { input ->
            if (input.channel.size() > MAX_GUIDE_BYTES) null
            else gson.fromJson<List<ChannelGuide>>(input.bufferedReader(Charsets.UTF_8), guideType)
        }
    } catch (e: Exception) {
        null
    }

    private fun writeCache(guide: List<ChannelGuide>) {
        val output = atomicCache.startWrite()
        try {
            val writer = output.bufferedWriter(Charsets.UTF_8)
            gson.toJson(guide, guideType, writer)
            writer.flush()
            if (output.channel.size() > MAX_GUIDE_BYTES) throw IOException("Guide cache exceeds byte limit")
            atomicCache.finishWrite(output)
        } catch (e: Throwable) {
            atomicCache.failWrite(output)
            throw e
        }
    }
}

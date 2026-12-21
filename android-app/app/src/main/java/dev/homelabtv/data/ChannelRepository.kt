package dev.homelabtv.data

import android.content.Context
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import android.util.Log

data class PhysicalChannel(
    val id: Long,
    val displayName: String,
    val displayNumber: String,
    val inputId: String?,
    val uri: Uri,
    val channelType: String? = null,
    val videoFormat: String? = null,
) {
    val broadcastStandard: BroadcastStandard get() = BroadcastStandard.fromChannelType(channelType)
}

class ChannelRepository(private val context: Context) {

    fun getPhysicalChannels(): List<PhysicalChannel> {
        val tunerInputIds = tunerInputIds()
        val channels = mutableListOf<PhysicalChannel>()
        val projection =
            arrayOf(
                TvContract.Channels._ID,
                TvContract.Channels.COLUMN_DISPLAY_NAME,
                TvContract.Channels.COLUMN_DISPLAY_NUMBER,
                TvContract.Channels.COLUMN_INPUT_ID,
                TvContract.Channels.COLUMN_TYPE,
            )
        try {
            // The optional public format column is not populated on every TV.
            // Fall back to the original projection if the OEM provider rejects it.
            val withFormat = try {
                context.contentResolver.query(
                    TvContract.Channels.CONTENT_URI,
                    projection + TvContract.Channels.COLUMN_VIDEO_FORMAT, null, null, null,
                )
            } catch (e: RuntimeException) {
                Log.d("HomelabMedia", "Channel video format column unavailable: ${e.javaClass.simpleName}")
                null
            }
            (withFormat ?: context.contentResolver.query(
                TvContract.Channels.CONTENT_URI, projection, null, null, null,
            ))?.use { cursor ->
                val idIndex = cursor.getColumnIndex(TvContract.Channels._ID)
                val nameIndex = cursor.getColumnIndex(TvContract.Channels.COLUMN_DISPLAY_NAME)
                val numberIndex = cursor.getColumnIndex(TvContract.Channels.COLUMN_DISPLAY_NUMBER)
                val inputIndex = cursor.getColumnIndex(TvContract.Channels.COLUMN_INPUT_ID)
                val typeIndex = cursor.getColumnIndex(TvContract.Channels.COLUMN_TYPE)
                val formatIndex = cursor.getColumnIndex(TvContract.Channels.COLUMN_VIDEO_FORMAT)
                while (cursor.moveToNext()) {
                    // Streaming apps register promo "preview"/"other" channels in the
                    // same table (e.g. Google's "Movies & TV" on 1-1); those aren't
                    // tunable broadcasts — skip them.
                    val type = if (typeIndex >= 0) cursor.getString(typeIndex) else null
                    if (type == TvContract.Channels.TYPE_PREVIEW || type == TvContract.Channels.TYPE_OTHER) continue

                    val inputId = if (inputIndex >= 0) cursor.getString(inputIndex) else null
                    if (inputId != null && inputId.startsWith("com.google.android.videos")) continue
                    // If we know the device's hardware tuner inputs, only keep their channels
                    if (tunerInputIds.isNotEmpty() && inputId != null && inputId !in tunerInputIds) continue

                    val id = cursor.getLong(idIndex)
                    channels.add(
                        PhysicalChannel(
                            id = id,
                            displayName = cursor.getString(nameIndex) ?: "Unknown",
                            displayNumber = cursor.getString(numberIndex) ?: "0",
                            inputId = inputId,
                            uri = TvContract.buildChannelUri(id),
                            channelType = type,
                            videoFormat = if (formatIndex >= 0) cursor.getString(formatIndex) else null,
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        // ATSC channels always live on subchannels (.1 and up); whole-number rows
        // (e.g. a bare "20" with no minor) are scan artifacts — drop them. Keep the
        // unfiltered list only if filtering would leave nothing (non-ATSC devices).
        val subchannels = channels.filter { minorNumber(it.displayNumber) >= 1 }
        val result = if (subchannels.isNotEmpty()) subchannels else channels
        val sorted = result.sortedWith(compareBy({ majorNumber(it.displayNumber) }, { minorNumber(it.displayNumber) }))
        val counts = sorted.groupingBy { it.broadcastStandard }.eachCount()
        Log.d("HomelabLineup", "Scanned ${sorted.size} channels: $counts")
        val formats = sorted.groupingBy { channelVideoFormatLabel(it.videoFormat) ?: "unreported" }.eachCount()
        Log.d("HomelabMedia", "Declared channel formats: $formats")
        // Check device-specific type reporting without reading any private tuner data.
        for ((number, matches) in sorted.groupBy { normalizeChannelNumber(it.displayNumber) }) {
            if (matches.size > 1) {
                val variants = matches.joinToString(" | ") {
                    "id=${it.id} name=${it.displayName} type=${it.channelType} input=${it.inputId}"
                }
                Log.d("HomelabLineup", "Duplicate $number: $variants")
            }
        }
        return sorted
    }

    private fun tunerInputIds(): Set<String> {
        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptySet()
        return manager.tvInputList
            .filter { it.type == TvInputInfo.TYPE_TUNER && !it.isPassthroughInput }
            .map { it.id }
            .toSet()
    }

    /** First real tuner input on the device — fallback when a channel row has no input id. */
    fun defaultTunerInputId(): String? {
        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return null
        val inputs = manager.tvInputList
        return (inputs.firstOrNull { it.type == TvInputInfo.TYPE_TUNER && !it.isPassthroughInput }
            ?: inputs.firstOrNull { !it.isPassthroughInput })
            ?.id
    }

    private fun majorNumber(number: String): Int =
        number.replace('-', '.').substringBefore('.').trim().toIntOrNull() ?: Int.MAX_VALUE

    private fun minorNumber(number: String): Int =
        number.replace('-', '.').substringAfter('.', "0").trim().toIntOrNull() ?: 0
}

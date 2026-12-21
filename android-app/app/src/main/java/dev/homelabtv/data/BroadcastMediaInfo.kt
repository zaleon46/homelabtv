package dev.homelabtv.data

import java.util.Locale

/** Actual tuner-reported track properties, never the TV panel's resolution. */
data class BroadcastMediaInfo(
    val width: Int = 0,
    val height: Int = 0,
    val frameRate: Float = 0f,
    val videoEncoding: String? = null,
    val audioEncoding: String? = null,
    val audioChannels: Int = 0,
    val audioSampleRate: Int = 0,
    val audioLanguage: String? = null,
) {
    val videoQuality: String?
        get() = when {
            width <= 0 || height <= 0 -> null
            width >= 7680 && height >= 4320 -> "8K UHD"
            width >= 3840 && height >= 2160 -> "4K UHD"
            height >= 720 -> "HD"
            else -> "SD"
        }

    fun videoLabel(detailed: Boolean = false): String? {
        val resolution = videoQuality?.let { "$it ${width}×${height}" }
        val fps = frameRate.takeIf { detailed && it.isFinite() && it > 0f }?.let {
            String.format(Locale.US, "%.2f", it).trimEnd('0').trimEnd('.') + " fps"
        }
        return listOfNotNull(resolution, videoCodecLabel(videoEncoding).takeIf { detailed }, fps)
            .joinToString(" · ").ifEmpty { null }
    }

    fun audioLabel(detailed: Boolean = false): String? {
        // Track channel count alone cannot distinguish 5.1 from six full-range
        // channels; do not infer surround layouts or Atmos from it.
        val layout = audioChannelLabel(audioChannels)
        val codec = audioCodecLabel(audioEncoding)
        // Some tuner implementations report only sample rate and language.
        // Keep those useful values visible even in the compact banner.
        val sampleRate = audioSampleRate.takeIf { it > 0 && (detailed || (codec == null && layout == null)) }?.let {
            String.format(Locale.US, "%.3f", it / 1000.0).trimEnd('0').trimEnd('.') + " kHz"
        }
        val language = audioLanguage?.trim()?.takeIf { it.isNotEmpty() && !it.equals("und", true) }?.let {
            Locale.forLanguageTag(it.replace('_', '-')).getDisplayLanguage(Locale.ENGLISH).ifBlank { it }
        }
        return listOfNotNull(codec, layout, sampleRate, language)
            .joinToString(" · ").ifEmpty { null }
    }

    companion object {
        val EMPTY = BroadcastMediaInfo()
    }
}

internal fun audioChannelLabel(count: Int): String? = when {
    count == 1 -> "Mono"
    count == 2 -> "Stereo"
    count > 2 -> "$count ch"
    else -> null
}

internal fun audioCodecLabel(encoding: String?): String? = when (encoding?.trim()?.lowercase(Locale.ROOT)) {
    "audio/ac3", "audio/ac-3" -> "Dolby Digital"
    "audio/eac3", "audio/eac-3" -> "Dolby Digital Plus"
    "audio/eac3-joc" -> "Dolby Digital Plus (JOC)"
    "audio/ac4", "audio/ac-4" -> "AC-4"
    "audio/mp4a-latm", "audio/aac" -> "AAC"
    "audio/mpeg" -> "MPEG Audio"
    "audio/raw" -> "PCM"
    "audio/opus" -> "Opus"
    null, "" -> null
    else -> encoding?.trim()
}

internal fun videoCodecLabel(encoding: String?): String? = when (encoding?.trim()?.lowercase(Locale.ROOT)) {
    "video/avc" -> "H.264"
    "video/hevc" -> "HEVC"
    "video/mpeg2", "video/mpeg" -> "MPEG-2"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp9" -> "VP9"
    null, "" -> null
    else -> encoding?.trim()
}

/** The guide may carry multiple classification systems; show values as supplied. */
internal fun ratingLabels(ratings: List<String?>?): List<String> =
    ratings.orEmpty().mapNotNull {
        val value = it?.trim() ?: return@mapNotNull null
        if (value.isEmpty() || value.lowercase(Locale.ROOT) in setOf("unknown", "n/a", "none")) null
        else {
            // Normalize common US TV rating spellings without guessing classifications.
            when (value.uppercase(Locale.ROOT)) {
                "TVY", "TV-Y" -> "TV-Y"
                "TVY7", "TV-Y7" -> "TV-Y7"
                "TVG", "TV-G" -> "TV-G"
                "TVPG", "TV-PG" -> "TV-PG"
                "TV14", "TV-14" -> "TV-14"
                "TVMA", "TV-MA" -> "TV-MA"
                else -> value
            }
        }
    }.distinctBy { it.uppercase(Locale.ROOT) }.take(3)

internal fun listedVideoLabel(value: String?): String? = when (value?.trim()?.lowercase(Locale.ROOT)) {
    "hdtv", "hd" -> "HD"
    "sdtv", "sd" -> "SD"
    "uhd", "4k", "4k uhd" -> "4K UHD"
    null, "", "unknown", "n/a" -> null
    else -> value?.trim()
}

internal fun listedAudioLabel(value: String?): String? = when (value?.trim()?.lowercase(Locale.ROOT)) {
    "mono" -> "Mono"
    "stereo" -> "Stereo"
    "dolby" -> "Dolby"
    "dolby digital" -> "Dolby Digital"
    "surround" -> "Surround"
    "bilingual" -> "Bilingual"
    null, "", "unknown", "n/a" -> null
    else -> value?.trim()
}

/** Typical channel format declared by the TV provider, not a measured video track. */
internal fun channelVideoFormatLabel(value: String?): String? = when (
    value?.trim()?.uppercase(Locale.ROOT)?.removePrefix("VIDEO_FORMAT_")
) {
    "240P" -> "SD 240p"
    "360P" -> "SD 360p"
    "480I" -> "SD 480i"
    "480P" -> "SD 480p"
    "576I" -> "SD 576i"
    "576P" -> "SD 576p"
    "720P" -> "HD 720p"
    "1080I" -> "HD 1080i"
    "1080P" -> "HD 1080p"
    "2160P" -> "4K UHD 2160p"
    "4320P" -> "8K UHD 4320p"
    else -> null
}

/** Schedule and channel formats are not measured signals; identify their source. */
internal fun programMetadataLine(
    program: Program?,
    signal: BroadcastMediaInfo? = null,
    detailed: Boolean = false,
    guide: Boolean = false,
    channelVideoFormat: String? = null,
): String {
    val labels = ratingLabels(program?.ratings).toMutableList()
    val video = if (guide) signal?.videoQuality else signal?.videoLabel(detailed)
    val audio = signal?.audioLabel(detailed)
    // Track properties are not evidence that the program is airing live.
    video?.let { labels.add("Video: $it") }
    audio?.let { labels.add("Audio: $it") }
    if (signal?.videoQuality == null) {
        channelVideoFormatLabel(channelVideoFormat)?.let { labels.add("Channel: $it") }
    }
    // A language or sample rate alone does not tell us the audio format.
    val hasAudioFormat = signal != null &&
        (audioCodecLabel(signal.audioEncoding) != null || signal.audioChannels > 0)
    val listed = listOfNotNull(
        listedVideoLabel(program?.video_quality).takeIf { signal?.videoQuality == null },
        listedAudioLabel(program?.audio_format).takeUnless { hasAudioFormat },
    ).joinToString(" · ")
    if (listed.isNotEmpty()) labels.add("Listed: $listed")
    return labels.joinToString(" · ")
}

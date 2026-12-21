package dev.homelabtv.data

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BroadcastMediaInfoTest {
    @Test
    fun resolutionUsesBroadcastDimensionsNotScanTypeOrPanelResolution() {
        assertEquals("SD 720×480", BroadcastMediaInfo(720, 480).videoLabel())
        assertEquals("HD 1280×720", BroadcastMediaInfo(1280, 720).videoLabel())
        assertEquals("HD 1920×1080", BroadcastMediaInfo(1920, 1080).videoLabel())
        assertEquals("4K UHD 3840×2160", BroadcastMediaInfo(3840, 2160).videoLabel())
        assertNull(BroadcastMediaInfo(0, 1080).videoLabel())
        assertNull(BroadcastMediaInfo.EMPTY.videoLabel())
    }

    @Test
    fun audioDoesNotAssumeSpeakerLayoutOrCodec() {
        assertEquals("Stereo", BroadcastMediaInfo(audioChannels = 2).audioLabel())
        assertEquals("Dolby Digital · 6 ch", BroadcastMediaInfo(audioEncoding = "audio/ac3", audioChannels = 6).audioLabel())
        assertEquals("AC-4 · 48 kHz", BroadcastMediaInfo(audioEncoding = "audio/ac4", audioSampleRate = 48000).audioLabel(true))
        assertNull(BroadcastMediaInfo.EMPTY.audioLabel(true))
    }

    @Test
    fun programMetadataSeparatesMeasuredAndScheduledFormats() {
        val program = Program(
            "Example", null, null, null, null, null,
            ratings = listOf("TVPG", "tv-pg"), video_quality = "HDTV", audio_format = "stereo",
        )
        val live = BroadcastMediaInfo(1920, 1080, audioEncoding = "audio/eac3", audioChannels = 6)
        assertEquals("TV-PG · Video: HD 1920×1080 · Audio: Dolby Digital Plus · 6 ch", programMetadataLine(program, live))
        assertEquals("TV-PG · Video: HD · Audio: Dolby Digital Plus · 6 ch", programMetadataLine(program, live, guide = true))
        assertEquals("TV-PG · Listed: HD · Stereo", programMetadataLine(program, guide = true))
        assertEquals("TV-PG · Video: HD 1920×1080 · Listed: Stereo", programMetadataLine(program, BroadcastMediaInfo(1920, 1080)))
    }

    @Test
    fun compactAudioShowsPartialTrackMetadata() {
        val languageOnly = BroadcastMediaInfo(audioLanguage = "eng")
        assertEquals("English", languageOnly.audioLabel())
        assertEquals("Audio: English", programMetadataLine(null, languageOnly, guide = true))
        assertEquals("Audio: English", programMetadataLine(null, languageOnly))
        assertEquals("Video: HD", programMetadataLine(null, BroadcastMediaInfo(1920, 1080), guide = true))
        val rateAndLanguage = BroadcastMediaInfo(audioSampleRate = 48000, audioLanguage = "eng")
        assertEquals("48 kHz · English", rateAndLanguage.audioLabel())
        assertEquals("Audio: 48 kHz · English", programMetadataLine(null, rateAndLanguage, guide = true))
        assertEquals("Stereo · English", BroadcastMediaInfo(audioChannels = 2, audioSampleRate = 48000, audioLanguage = "en-US").audioLabel())
        assertEquals("Stereo · 48 kHz · English", BroadcastMediaInfo(audioChannels = 2, audioSampleRate = 48000, audioLanguage = "en-US").audioLabel(true))
        assertNull(BroadcastMediaInfo(audioLanguage = "und").audioLabel())
    }

    @Test
    fun declaredFormatIsLabeledAndNeverOverridesMeasuredVideo() {
        assertEquals("HD 1080i", channelVideoFormatLabel("VIDEO_FORMAT_1080I"))
        assertEquals("SD 480i", channelVideoFormatLabel("480i"))
        assertEquals("4K UHD 2160p", channelVideoFormatLabel("VIDEO_FORMAT_2160P"))
        assertNull(channelVideoFormatLabel("unknown"))
        assertNull(channelVideoFormatLabel(null))
        assertEquals("Channel: HD 1080i", programMetadataLine(null, channelVideoFormat = "VIDEO_FORMAT_1080I"))
        assertEquals(
            "Video: HD 1280×720",
            programMetadataLine(null, BroadcastMediaInfo(1280, 720), channelVideoFormat = "VIDEO_FORMAT_1080I"),
        )
    }

    @Test
    fun partialAudioDoesNotHideListedAudioFormat() {
        val program = Program("Example", null, null, null, null, null, audio_format = "stereo")
        assertEquals(
            "Audio: English · Channel: HD 1080i · Listed: Stereo",
            programMetadataLine(program, BroadcastMediaInfo(audioLanguage = "en"), channelVideoFormat = "VIDEO_FORMAT_1080I"),
        )
    }

    @Test
    fun olderGuideCacheRemainsCompatible() {
        val program = Gson().fromJson("""{"title":"Example"}""", Program::class.java)
        assertEquals("", programMetadataLine(program))
        assertEquals(listOf("TV-Y7", "PG-13", "NR"), ratingLabels(listOf("TVY7", "PG-13", "NR", null, "unknown")))
    }
}

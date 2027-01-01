// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay

import io.github.jqssun.airplay.library.SubtitleFormat
import io.github.jqssun.airplay.library.Subtitles
import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class SubtitleFormatsTest {
    private val events = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    private val dialogue = "Dialogue: 0,0:00:01.09,0:00:02.10,Default,,0,0,0,,"
    private val vttCue = "00:01.123 --> 00:02.456\n镜屿\n\n"

    @Test fun srtRestoresLongerCuesAfterNestedOverlapsAndBackwardsSeek() {
        val text = """
            1
            00:00:02,000 --> 00:00:04,000
            中

            2
            00:00:01,000 --> 00:00:06,000
            <i>长</i>

            3
            00:00:03.000 --> 00:00:03.500
            短
        """.trimIndent()
        val cues = requireNotNull(Subtitles.parse(text.toByteArray()))
        assertNull(cues.at(-1))
        assertEquals("长", cues.at(1_000))
        assertEquals("短", cues.at(3_499))
        assertEquals("中", cues.at(3_500))
        assertEquals("长", cues.at(4_000))
        assertNull(cues.at(6_000))
        assertEquals("短", cues.at(3_000))
    }

    @Test fun assKeepsCommasAndLineBreaksButHidesOverridesCommentsAndDrawings() {
        val text = events + dialogue + """{\an8\pos(12,34)}第一句,后半句\N{\i1}第二句{\i0}""" + "\n" +
            dialogue.replace("Dialogue:", "Comment:") + "注释\n" +
            dialogue.replace("01.09", "01.50") + """{\p1}m 0 0 l 1 1{\p0}"""
        val cues = requireNotNull(Subtitles.parse(text.toByteArray(), SubtitleFormat.ASS))
        assertNull(cues.at(1_089))
        assertEquals("第一句,后半句\n第二句", cues.at(1_090))
        assertEquals("第一句,后半句\n第二句", cues.at(2_099))
        assertNull(cues.at(2_100))
    }

    @Test fun ssaUsesDeclaredFieldOrderAndCentiseconds() {
        val text = """
            [Script Info]
            ScriptType: v4.00
            [Events]
            Format: Marked, Style, Start, End, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: Marked=0,Default,1:01:01.99,1:01:02.00,,0,0,0,,小节,尾声
        """.trimIndent()
        val cues = requireNotNull(Subtitles.parse(text.toByteArray(), SubtitleFormat.SSA))
        assertNull(cues.at(3_661_989))
        assertEquals("小节,尾声", cues.at(3_661_990))
        assertNull(cues.at(3_662_000))
    }

    @Test fun webVttSkipsMetadataAndRendersCueTextAtMillisecondBoundaries() {
        val text = """
            WEBVTT - 片段

            NOTE
            00:00.000 --> 00:05.000
            注释里的时间轴

            STYLE
            ::cue { color: red }

            scene-1
            00:01.123 --> 00:02.456 align:start position:5%
            <v 老师><c.blue>甲 &amp; 乙</c></v>
            <b>&lt;镜屿&gt;</b>

            01:00:00.001 --> 01:00:00.999
            片尾
        """.trimIndent()
        val cues = requireNotNull(Subtitles.parse(text.toByteArray(), SubtitleFormat.WEBVTT))
        assertNull(cues.at(1_122))
        assertEquals("甲 & 乙\n<镜屿>", cues.at(1_123))
        assertNull(cues.at(2_456))
        assertEquals("片尾", cues.at(3_600_001))
        assertNull(cues.at(3_600_999))
    }

    @Test fun newFormatsUseTheSameTextDecodingAsSrt() {
        for ((format, text) in listOf(SubtitleFormat.ASS to (events + dialogue + "镜屿"),
            SubtitleFormat.WEBVTT to ("WEBVTT\n\n" + vttCue))) {
            val crlf = text.replace("\n", "\r\n")
            for (bytes in listOf(("\uFEFF" + crlf).toByteArray(), crlf.toByteArray(Charsets.UTF_16),
                crlf.toByteArray(Charset.forName("GB18030")))) {
                assertEquals("镜屿", Subtitles.parse(bytes, format)?.at(1_200))
            }
            assertNull(Subtitles.parse((crlf + "\u0000").toByteArray(), format))
        }
    }

    @Test fun brokenHeadersEventsAndTimeRangesDoNotProduceCaptions() {
        for (header in listOf("", "WEBVTTbad\n\n")) {
            assertNull(Subtitles.parse((header + vttCue).toByteArray(), SubtitleFormat.WEBVTT))
        }
        val broken = events + "Dialogue: 0,broken\n" +
            dialogue.replace("01.09", "02.10") + "零时长\n" +
            dialogue.replace("01.09", "03.00") + "倒置\n" +
            dialogue.replace("02.10", "90.00") + "秒数超界\n"
        assertNull(Subtitles.parse(broken.toByteArray(), SubtitleFormat.ASS))
        assertEquals("保留", Subtitles.parse((broken + dialogue + "保留").toByteArray(), SubtitleFormat.ASS)?.at(1_100))
    }

    @Test fun fileSizeLimitAppliesEvenWhenTheFirstCueIsValid() {
        val bytes = ("WEBVTT\n\n" + vttCue).toByteArray()
        val full = bytes + ByteArray(1024 * 1024 - bytes.size) { ' '.code.toByte() }
        assertEquals("镜屿", Subtitles.parse(full, SubtitleFormat.WEBVTT)?.at(1_200))
        assertNull(Subtitles.parse(full + ' '.code.toByte(), SubtitleFormat.WEBVTT))
    }

    @Test fun cueLimitCountsOverlapsBeforeCombiningThem() {
        for ((format, header, cue) in listOf(Triple(SubtitleFormat.ASS, events, dialogue + "镜屿\n"),
            Triple(SubtitleFormat.WEBVTT, "WEBVTT\n\n", vttCue))) {
            val full = header + cue.repeat(10_000)
            assertEquals("镜屿", Subtitles.parse(full.toByteArray(), format)?.at(1_200))
            val extra = (full + cue).toByteArray()
            assertTrue(extra.size < Subtitles.MAX_BYTES)
            assertNull(Subtitles.parse(extra, format))
        }
    }
}

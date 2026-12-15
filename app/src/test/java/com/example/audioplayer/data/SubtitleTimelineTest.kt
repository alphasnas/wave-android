package com.example.audioplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleTimelineTest {
    @Test
    fun overlappingCuesPreserveFileOrderAndEndExclusively() {
        val timeline = SubtitleTimeline(listOf(
            SubtitleCue(1100, 1300, "두 번째로 시작한 대사"),
            SubtitleCue(1000, 1400, "먼저 시작한 대사")
        ))

        assertEquals("먼저 시작한 대사", timeline.textAt(1000))
        assertEquals("두 번째로 시작한 대사\n먼저 시작한 대사", timeline.textAt(1100))
        assertEquals("먼저 시작한 대사", timeline.textAt(1300))
        assertNull(timeline.textAt(1400))
    }

    @Test
    fun boundariesIncludeCuesShorterThanThePositionRefreshInterval() {
        val timeline = SubtitleTimeline(listOf(
            SubtitleCue(1020, 1040, "짧은 자막"),
            SubtitleCue(1040, 2000, "다음 자막"),
            SubtitleCue(0, 0, "잘못된 시간"),
            SubtitleCue(100, 200, " ")
        ))

        assertEquals(1020L, timeline.nextBoundaryAfter(1000))
        assertEquals(1040L, timeline.nextBoundaryAfter(1020))
        assertEquals("다음 자막", timeline.textAt(1040))
        assertNull(timeline.nextBoundaryAfter(2000))
    }
}

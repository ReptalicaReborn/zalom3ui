package com.zalom3ui.app.call

import java.time.ZoneId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRecordingCoreTest {
    private val frame = 320

    private fun frameOf(v: Int) = ShortArray(frame) { v.toShort() }

    @Test
    fun ringWrapsAndKeepsOrder() {
        val ring = SampleRing(10)
        assertTrue(ring.write(shortArrayOf(1, 2, 3, 4, 5, 6)))
        val out = ShortArray(4)
        assertEquals(4, ring.read(out, 0, 4))
        assertArrayEquals(shortArrayOf(1, 2, 3, 4), out)
        assertTrue(ring.write(shortArrayOf(7, 8, 9, 10, 11, 12))) // wraps around the end
        val rest = ShortArray(8)
        assertEquals(8, ring.read(rest, 0, 8))
        assertArrayEquals(shortArrayOf(5, 6, 7, 8, 9, 10, 11, 12), rest)
        assertEquals(0, ring.available())
    }

    @Test
    fun ringRefusesAndCountsWhenFull() {
        val ring = SampleRing(8)
        assertTrue(ring.write(ShortArray(6)))
        assertFalse(ring.write(ShortArray(4)))
        assertEquals(4, ring.droppedSamples)
        assertEquals(6, ring.available())
    }

    @Test
    fun mixerPairsFramesAndSums() {
        val m = SampleRing(frame * 8)
        val r = SampleRing(frame * 8)
        val mixer = CallMixer(m, r, frame)
        val out = ShortArray(frame)
        assertFalse(mixer.next(out))
        m.write(frameOf(100))
        assertFalse(mixer.next(out)) // waits for the other side, which may only be a little late
        r.write(frameOf(-30))
        assertTrue(mixer.next(out))
        assertEquals(70, out[0].toInt())
        assertEquals(70, out[frame - 1].toInt())
        assertEquals(0L, mixer.paddedSamples)
    }

    @Test
    fun mixerClipsInsteadOfWrapping() {
        val m = SampleRing(frame * 2)
        val r = SampleRing(frame * 2)
        m.write(frameOf(30000))
        r.write(frameOf(30000))
        val out = ShortArray(frame)
        assertTrue(CallMixer(m, r, frame).next(out))
        assertEquals(Short.MAX_VALUE.toInt(), out[0].toInt())
    }

    @Test
    fun mixerPadsSilenceWhenOneSideStalls() {
        val m = SampleRing(frame * 20)
        val r = SampleRing(frame * 20)
        val mixer = CallMixer(m, r, frame, maxLeadSamples = frame * 2)
        val out = ShortArray(frame)
        repeat(2) { m.write(frameOf(5)) }
        assertFalse(mixer.next(out)) // 2 frames ahead is within the lead we tolerate
        m.write(frameOf(5))
        assertTrue(mixer.next(out)) // 3 ahead (frame + lead): the remote side has a gap
        assertEquals(5, out[0].toInt())
        assertEquals(frame.toLong(), mixer.paddedSamples)
        // The other side comes back and the two stay paired from here on.
        r.write(frameOf(1))
        assertTrue(mixer.next(out))
        assertEquals(6, out[0].toInt())
    }

    @Test
    fun mixerFlushEmitsTheTailPadded() {
        val m = SampleRing(frame * 4)
        val r = SampleRing(frame * 4)
        val mixer = CallMixer(m, r, frame)
        m.write(frameOf(9))
        val out = ShortArray(frame)
        assertFalse(mixer.next(out))
        assertTrue(mixer.next(out, flush = true))
        assertEquals(9, out[0].toInt())
        assertFalse(mixer.next(out, flush = true))
    }

    @Test
    fun beepStartsRightAwayThenRepeatsEveryInterval() {
        val rate = 16000
        val beep = BeepTone(rate, intervalMs = 1000, durationMs = 100)
        fun energyOfNextSecond(): LongArray {
            // One value per 20 ms frame: loudest sample in it.
            return LongArray(50) {
                val f = ShortArray(320)
                beep.mixInto(f)
                f.maxOf { Math.abs(it.toInt()).toLong() }
            }
        }
        val first = energyOfNextSecond()
        val second = energyOfNextSecond()
        // 100 ms of beep = 5 frames, then silence, then again.
        for (s in listOf(first, second)) {
            for (i in 0 until 4) assertTrue("frame $i should hold the beep", s[i] > 100)
            for (i in 6 until 50) assertEquals("frame $i should be silent", 0L, s[i])
        }
    }

    @Test
    fun beepIsQuietAndKeepsTheVoice() {
        val beep = BeepTone(16000)
        val f = frameOf(1000)
        beep.mixInto(f)
        val max = f.maxOf { it.toInt() }
        val min = f.minOf { it.toInt() }
        assertTrue(max < 1000 + 3000 && min > 1000 - 3000)
    }

    @Test
    fun namesLookLikeTheDocumentedExample() {
        val zone = ZoneId.of("UTC")
        // 2026-11-29 14:05 UTC
        val t = java.time.ZonedDateTime.of(2026, 11, 29, 14, 5, 30, 0, zone).toInstant().toEpochMilli()
        assertEquals("2026-11-29 14-05 Name (voice).m4a", RecordingNames.build(t, "Name", false, zone))
        assertEquals("2026-11-29 14-05 Name (video).m4a", RecordingNames.build(t, "Name", true, zone))
    }

    @Test
    fun namesAreSafeAndUnique() {
        val zone = ZoneId.of("UTC")
        val t = 0L
        assertEquals("Unknown", RecordingNames.cleanName("  / \\ ? "))
        assertEquals("a b", RecordingNames.cleanName("a/b"))
        assertEquals(60, RecordingNames.cleanName("x".repeat(100)).length)
        val taken = setOf("1970-01-01 00-00 Ann (voice).m4a", "1970-01-01 00-00 Ann (voice)-2.m4a")
        assertEquals("1970-01-01 00-00 Ann (voice)-3.m4a", RecordingNames.build(t, "Ann", false, zone) { it in taken })
    }

    @Test
    fun adtsHeaderMatchesTheSpec() {
        val h = AdtsHeader.build(payloadSize = 100, sampleRate = 16000, channels = 1)
        assertEquals(7, h.size)
        assertEquals(0xFF, h[0].toInt() and 0xFF)
        assertEquals(0xF1, h[1].toInt() and 0xF0 or 1)
        // frame length is 13 bits spread over bytes 3..5
        val len = ((h[3].toInt() and 3) shl 11) or ((h[4].toInt() and 0xFF) shl 3) or ((h[5].toInt() and 0xFF) shr 5)
        assertEquals(107, len)
        assertEquals(8, (h[2].toInt() shr 2) and 0xF) // 16 kHz
        assertEquals(1, ((h[2].toInt() and 1) shl 2) or ((h[3].toInt() and 0xFF) shr 6))
    }
}

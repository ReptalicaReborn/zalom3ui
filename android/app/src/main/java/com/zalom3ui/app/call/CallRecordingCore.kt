package com.zalom3ui.app.call

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicLong

/**
 * Where the audio engine hands copies of its PCM to the call recorder. Both calls come from the real-time audio
 * threads, so an implementation must only copy the frame and return: no I/O, no locks that can block, no encoding.
 */
interface CallAudioTap {
    /**
     * The microphone frame about to be Opus-encoded (silence while muted), on the capture thread. The tap may mix the
     * recording beep into [frame] in place, which is how the other person hears it.
     */
    fun onOutgoing(frame: ShortArray)

    /** The decoded frame about to go to the speaker (silence while the jitter buffer fills), on the playback thread. */
    fun onIncoming(frame: ShortArray)
}

/**
 * A fixed-size ring of PCM samples for one writer thread and one reader thread, no locks. A write either fits whole or
 * is refused and counted, so a stalled reader makes the recording lose audio instead of stalling the call.
 */
class SampleRing(private val capacity: Int) {
    private val buf = ShortArray(capacity)

    // Only the writer moves [tail] and only the reader moves [head]; the atomics publish the samples between them.
    private val head = AtomicLong()
    private val tail = AtomicLong()
    private val dropped = AtomicLong()

    /** Samples refused because the ring was full. */
    val droppedSamples: Long get() = dropped.get()

    fun available(): Int = (tail.get() - head.get()).toInt()

    /** Writer side. False (and counted) when [len] samples don't fit. */
    fun write(src: ShortArray, off: Int = 0, len: Int = src.size): Boolean {
        val t = tail.get()
        if (capacity - (t - head.get()) < len) {
            dropped.addAndGet(len.toLong())
            return false
        }
        var pos = (t % capacity).toInt()
        var i = 0
        while (i < len) {
            val n = minOf(len - i, capacity - pos)
            System.arraycopy(src, off + i, buf, pos, n)
            i += n
            pos = 0
        }
        tail.set(t + len)
        return true
    }

    /** Reader side. Copies up to [len] samples out and returns how many. */
    fun read(dst: ShortArray, off: Int, len: Int): Int {
        val h = head.get()
        val n = minOf(len, (tail.get() - h).toInt())
        var pos = (h % capacity).toInt()
        var i = 0
        while (i < n) {
            val c = minOf(n - i, capacity - pos)
            System.arraycopy(buf, pos, dst, off + i, c)
            i += c
            pos = 0
        }
        head.set(h + n)
        return n
    }
}

/**
 * Turns the two sides of a call (our microphone and what the other side said) into one mono stream, in time.
 *
 * Both sides deliver a frame every 20 ms but on different clocks, so they are paired frame by frame. When one side is
 * more than [maxLeadSamples] ahead of the other, the other is treated as having a gap: silence is used for it, so one
 * side never drifts further and further away from the other, and a missing side never blocks the file.
 */
class CallMixer(
    private val first: SampleRing,
    private val second: SampleRing,
    private val frameSize: Int,
    private val maxLeadSamples: Int = frameSize * 6,
) {
    private val a = ShortArray(frameSize)
    private val b = ShortArray(frameSize)

    /** Silence samples inserted for either side because the other ran ahead. */
    var paddedSamples = 0L
        private set

    /**
     * Writes the next mixed frame (always [frameSize] samples) to [out] and returns true, or returns false when there is
     * nothing to write yet. With [flush] (the call ended) whatever is left comes out, padded with silence.
     */
    fun next(out: ShortArray, flush: Boolean = false): Boolean {
        val fa = first.available()
        val fb = second.available()
        val takeA: Boolean
        val takeB: Boolean
        when {
            fa >= frameSize && fb >= frameSize -> { takeA = true; takeB = true }
            fa >= frameSize + maxLeadSamples && fb < frameSize -> { takeA = true; takeB = false }
            fb >= frameSize + maxLeadSamples && fa < frameSize -> { takeA = false; takeB = true }
            flush && (fa > 0 || fb > 0) -> { takeA = fa > 0; takeB = fb > 0 }
            else -> return false
        }
        a.fill(0)
        b.fill(0)
        if (takeA) first.read(a, 0, frameSize) else paddedSamples += frameSize
        if (takeB) second.read(b, 0, frameSize) else paddedSamples += frameSize
        for (i in 0 until frameSize) {
            out[i] = (a[i] + b[i]).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return true
    }
}

/**
 * The reminder tone mixed into our outgoing audio while recording: a short, quiet beep at the start and then every
 * [intervalMs]. Counts samples, so it keeps time with the audio and does not allocate. One thread only (capture).
 */
class BeepTone(
    private val sampleRate: Int,
    intervalMs: Int = 15_000,
    durationMs: Int = 250,
    private val frequencyHz: Int = 1000,
    amplitude: Double = 0.08,
) {
    private val period = sampleRate.toLong() * intervalMs / 1000
    private val length = (sampleRate.toLong() * durationMs / 1000).toInt()
    private val peak = amplitude * Short.MAX_VALUE
    private val fade = sampleRate * 10 / 1000
    private var position = 0L

    /** Adds the beep, if one is due, to the next [frame] and moves the clock on by its length. */
    fun mixInto(frame: ShortArray) {
        for (i in frame.indices) {
            val p = (position % period).toInt()
            if (p < length) {
                val edge = minOf(p, length - 1 - p)
                val gain = if (edge < fade) edge.toDouble() / fade else 1.0
                val s = peak * gain * Math.sin(2.0 * Math.PI * frequencyHz * p / sampleRate)
                frame[i] = (frame[i] + s.toInt()).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            position++
        }
    }
}

/** File names for recordings, like `2026-11-29 14-05 Name (voice).m4a`. */
object RecordingNames {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm")

    /** Drops characters file systems and share targets dislike, and keeps the name short. */
    fun cleanName(name: String): String {
        val cleaned = name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") ' ' else it }
            .joinToString("").replace(Regex("\\s+"), " ").trim().trim('.').take(60).trim()
        return cleaned.ifEmpty { "Unknown" }
    }

    /** The name for a call at [startMillis]. [taken] says whether a file of that name already exists. */
    fun build(
        startMillis: Long,
        name: String,
        video: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        taken: (String) -> Boolean = { false },
    ): String {
        val base = "${stamp.format(Instant.ofEpochMilli(startMillis).atZone(zone))} ${cleanName(name)} (${if (video) "video" else "voice"})"
        var candidate = "$base.m4a"
        var n = 2
        while (taken(candidate)) candidate = "$base-${n++}.m4a"
        return candidate
    }
}

/** The 7-byte header that makes raw AAC frames a playable stream: the crash-safe journal of a recording. */
object AdtsHeader {
    private val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    /** AAC-LC header for a frame whose payload is [payloadSize] bytes. */
    fun build(payloadSize: Int, sampleRate: Int, channels: Int): ByteArray {
        val rate = rates.indexOf(sampleRate)
        require(rate >= 0) { "Unsupported sample rate $sampleRate" }
        val len = payloadSize + 7
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(), // MPEG-4, layer 0, no CRC
            ((1 shl 6) or (rate shl 2) or (channels shr 2)).toByte(), // profile LC, rate, channel high bit
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }
}

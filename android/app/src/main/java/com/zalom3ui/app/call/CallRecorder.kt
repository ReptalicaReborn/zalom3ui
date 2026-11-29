package com.zalom3ui.app.call

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records one call to an AAC `.m4a`. The audio engine's threads only call [onOutgoing] and [onIncoming], which copy a
 * frame into a ring and return. A background thread mixes the two rings ([CallMixer]), encodes with MediaCodec and
 * writes with MediaMuxer, so no I/O or encoding ever runs on the real-time audio threads.
 *
 * An mp4 file is only readable once its index is written at the end, so a crash would lose everything. To lose at most
 * the last seconds, every encoded frame is also appended to a `.adts` journal next to the file. A clean finish deletes
 * the journal; [recoverJournals] turns a leftover one into the `.m4a` the next time the app looks.
 */
class CallRecorder(
    private val file: File,
    beep: Boolean,
    /** Called once on the writer thread when the file is finished (or could not be started: [error] is set). */
    private val onDone: (file: File, durationMs: Long, droppedMs: Long, error: String?) -> Unit,
) : CallAudioTap {
    private val mic = SampleRing(RING_FRAMES * FRAME)
    private val remote = SampleRing(RING_FRAMES * FRAME)
    private val mixer = CallMixer(mic, remote, FRAME)
    private val beepTone = if (beep) BeepTone(RATE) else null
    private val finishing = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    // The beep is mixed in on the capture thread before the frame is copied, so the file holds what the other side heard.
    override fun onOutgoing(frame: ShortArray) {
        beepTone?.mixInto(frame)
        mic.write(frame, 0, FRAME)
    }

    override fun onIncoming(frame: ShortArray) {
        remote.write(frame, 0, FRAME)
    }

    /** Starts the writer thread. Call once. */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        Thread(::run, "call-recorder").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** Asks the writer to write what is queued, close the file and report. Returns at once; safe to call twice. */
    fun finish() {
        finishing.set(true)
    }

    private fun run() {
        val journal = journalOf(file)
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var journalOut: BufferedOutputStream? = null
        var samples = 0L
        var error: String? = null
        var muxerOk = false
        try {
            file.parentFile?.mkdirs()
            journalOut = BufferedOutputStream(FileOutputStream(journal))
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 32_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME * 2 * 4)
            }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val m = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val sink = Sink(c, m, journalOut)

            val mixed = ShortArray(FRAME)
            val bytes = ByteBuffer.allocate(FRAME * 2).order(ByteOrder.LITTLE_ENDIAN)
            while (true) {
                // Read the flag first: anything queued before finish() was called is then seen by next().
                val last = finishing.get()
                if (mixer.next(mixed, flush = last)) {
                    bytes.clear()
                    bytes.asShortBuffer().put(mixed)
                    bytes.limit(FRAME * 2)
                    sink.feed(bytes, samples * 1_000_000L / RATE, eos = false)
                    samples += FRAME
                } else if (last) {
                    break
                } else {
                    Thread.sleep(IDLE_MS)
                }
            }
            sink.feed(ByteBuffer.allocate(0), samples * 1_000_000L / RATE, eos = true)
            muxerOk = sink.muxerStarted
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            try {
                if (muxerOk) muxer?.stop()
            } catch (t: Throwable) {
                muxerOk = false
                error = error ?: t.message
            }
            runCatching { muxer?.release() }
            runCatching { journalOut?.close() }
            // A finished file needs no journal; a failed one keeps it so recoverJournals can still save the audio.
            if (muxerOk) journal.delete()
        }
        val droppedMs = (mic.droppedSamples + remote.droppedSamples) * 1000L / RATE
        onDone(file, samples * 1000L / RATE, droppedMs, error)
    }

    /** Feeds PCM to the encoder and moves what it produces to the muxer and the journal. */
    private class Sink(
        private val codec: MediaCodec,
        private val muxer: MediaMuxer,
        private val journal: BufferedOutputStream,
    ) {
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var framesSinceFlush = 0
        val muxerStarted get() = track >= 0

        fun feed(pcm: ByteBuffer, ptsUs: Long, eos: Boolean) {
            while (true) {
                val i = codec.dequeueInputBuffer(TIMEOUT_US)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    buf.clear()
                    buf.put(pcm)
                    codec.queueInputBuffer(i, 0, buf.position(), ptsUs, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    break
                }
                drain(false)
            }
            drain(eos)
        }

        private fun drain(untilEos: Boolean) {
            var idle = 0
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (untilEos) TIMEOUT_US else 0)
                when {
                    i == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!untilEos || ++idle > 500) return
                    }
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    i >= 0 -> {
                        val out = codec.getOutputBuffer(i)!!
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!isConfig && info.size > 0 && track >= 0) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            muxer.writeSampleData(track, out, info)
                            val data = ByteArray(info.size)
                            out.position(info.offset)
                            out.get(data)
                            journal.write(AdtsHeader.build(info.size, RATE, 1))
                            journal.write(data)
                            if (++framesSinceFlush >= FLUSH_EVERY_FRAMES) {
                                journal.flush()
                                framesSinceFlush = 0
                            }
                        }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(i, false)
                        if (eos) return
                    }
                }
            }
        }
    }

    companion object {
        const val RATE = 16000
        const val FRAME = 320

        /** Eight seconds per side; the writer keeps up in milliseconds, so this is a stall allowance. */
        private const val RING_FRAMES = 400
        private const val IDLE_MS = 10L
        private const val TIMEOUT_US = 10_000L
        private const val FLUSH_EVERY_FRAMES = 16

        fun journalOf(file: File) = File(file.path.removeSuffix(".m4a") + ".adts")

        /**
         * Turns journals left by a crash into playable `.m4a` files. Call only when nothing is recording. Returns how
         * many files were saved; a journal that can't be read is deleted so it is not retried forever.
         */
        fun recoverJournals(dir: File): Int {
            var saved = 0
            for (journal in dir.listFiles { f -> f.name.endsWith(".adts") }.orEmpty()) {
                val target = File(journal.path.removeSuffix(".adts") + ".m4a")
                if (remux(journal, target)) saved++ else target.delete()
                journal.delete()
            }
            return saved
        }

        private fun remux(src: File, dst: File): Boolean {
            if (src.length() < 64) return false
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var started = false
            return try {
                extractor.setDataSource(src.path)
                if (extractor.trackCount < 1) return false
                extractor.selectTrack(0)
                dst.delete()
                val m = MediaMuxer(dst.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = m
                val track = m.addTrack(extractor.getTrackFormat(0))
                m.start()
                started = true
                val buf = ByteBuffer.allocate(8192)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    buf.clear()
                    val n = extractor.readSampleData(buf, 0)
                    if (n < 0) break
                    info.set(0, n, extractor.sampleTime, 0)
                    m.writeSampleData(track, buf, info)
                    extractor.advance()
                }
                m.stop()
                started = false
                true
            } catch (_: Throwable) {
                false
            } finally {
                runCatching { if (started) muxer?.stop() }
                runCatching { muxer?.release() }
                runCatching { extractor.release() }
            }
        }
    }
}

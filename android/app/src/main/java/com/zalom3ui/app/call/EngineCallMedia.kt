package com.zalom3ui.app.call

import android.content.Context
import android.view.Surface

/**
 * The call's real audio (docs/call-audio.md): microphone and speaker through [CallAudioEngine] with Opus, frames to and
 * from the on-phone server over [CallAudioLink], which carries them to Zalo's media server. A new one per call.
 */
class EngineCallMedia(private val context: Context) : CallMedia {
    @Volatile private var engine: CallAudioEngine? = null
    @Volatile private var link: CallAudioLink? = null
    @Volatile private var decoder: VideoDecoder? = null
    @Volatile private var sender: CameraVideoSender? = null
    @Volatile private var listener: VideoListener? = null
    private var remoteSurface: Surface? = null
    private var previewSurface: Surface? = null
    private var frontCamera = true

    @Volatile
    override var muted: Boolean = false
        set(value) {
            field = value
            engine?.muted = value
        }

    @Volatile
    override var speakerOn: Boolean = false
        set(value) {
            field = value
            engine?.speakerOn = value
        }

    @Synchronized
    override fun start() {
        if (engine != null) return
        val l = CallAudioLink.forSettings(
            context,
            onAudio = { seq, timestamp, opus -> engine?.onPacket(seq, timestamp, opus) },
            // The core closes the link when the call ends; CallService hears about the end from the event stream.
            onClosed = { },
            // Video shares the link (one per call).
            onVideo = { key, timestamp, au -> decoder?.submit(key, timestamp, au) },
            onKeyFrameWanted = { sender?.requestKeyFrame() },
        ) ?: throw IllegalStateException("No Zalo server is set up")
        val e = CallAudioEngine(context.applicationContext, OpusFrameCodec(), send = { opus -> l.send(opus) })
        e.muted = muted
        e.speakerOn = speakerOn
        link = l
        engine = e
        remoteSurface?.let { startDecoder(it) }
        l.connect()
        try {
            e.start()
        } catch (err: Exception) {
            stop()
            throw err
        }
    }

    @Synchronized
    override fun setVideoListener(listener: VideoListener?) {
        this.listener = listener
    }

    @Synchronized
    override fun setRemoteSurface(surface: Surface?) {
        remoteSurface = surface
        val d = decoder
        when {
            d != null -> d.setSurface(surface)
            surface != null && link != null -> startDecoder(surface)
        }
    }

    // Called with the lock held.
    private fun startDecoder(surface: Surface) {
        val d = VideoDecoder(
            requestKeyFrame = { link?.sendKeyFrameNeeded() },
            onSize = { w, h -> listener?.onRemoteVideoSize(w, h) },
        )
        decoder = d
        d.setSurface(surface)
    }

    @Synchronized
    override fun setPreviewSurface(surface: Surface?) {
        previewSurface = surface
        sender?.setPreviewSurface(surface)
    }

    @Synchronized
    override fun setCameraOn(on: Boolean) {
        if (!on) {
            sender?.stop()
            sender = null
            return
        }
        if (sender?.isRunning == true) return
        val l = link ?: error("The call isn't connected yet")
        val s = CameraVideoSender(
            context,
            onFrame = { key, au -> l.sendVideo(key, au) },
            onError = { message -> listener?.onCameraStopped(message) },
        )
        s.setPreviewSurface(previewSurface)
        s.start(frontCamera)
        sender = s
    }

    override fun setAudioTap(tap: CallAudioTap?) {
        engine?.tap = tap
    }

    @Synchronized
    override fun switchCamera() {
        frontCamera = !frontCamera
        sender?.switchCamera()
    }

    @Synchronized
    override fun stop() {
        sender?.stop()
        sender = null
        decoder?.release()
        decoder = null
        link?.close()
        link = null
        engine?.stop()
        engine = null
    }
}

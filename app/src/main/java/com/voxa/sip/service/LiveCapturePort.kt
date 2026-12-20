package com.voxa.sip.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.pjsip.pjsua2.AudioMediaPort
import org.pjsip.pjsua2.ByteVector
import org.pjsip.pjsua2.MediaFormatAudio
import org.pjsip.pjsua2.MediaFrame
import org.pjsip.pjsua2.pjmedia_frame_type
import org.pjsip.pjsua2.pjmedia_type

/**
 * Frame geometry and frame building for the live capture port.
 *
 * Kept apart from [LiveCapturePort] so it can be unit tested on the JVM: the port
 * extends the native pjsua2 class, which cannot be loaded by a plain JVM test.
 */
internal object LivePcm {
    const val SAMPLE_RATE = 16000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val FRAME_MS = 20L
    const val FRAME_BYTES = (SAMPLE_RATE * CHANNELS * 2 * FRAME_MS / 1000).toInt()
    const val RING_BYTES = FRAME_BYTES * 25 // 500 ms ceiling
    const val SILENCE = 0

    /** Guard against a bogus request size; one 20 ms frame is 640 bytes. */
    const val MAX_FRAME_BYTES = 8192

    /**
     * Low-energy noise floor ceiling (~0.9% of 16-bit full scale 32767). Live v4.7.8 logs
     * showed a dead source emitting `peak=246` (0.75%) while keeping the far end silent;
     * treating `abs(sample) <= 300` as silent allows `CaptureSourcePolicy` to rotate sources.
     */
    const val SILENCE_PEAK_THRESHOLD = 300

    /** Minimum PCM peak (~2.7% of full scale) before logging live speech detected. */
    const val SPEECH_PEAK_LOG_THRESHOLD = 900

    /** Requested frame size in bytes, falling back to one 20 ms frame. */
    fun frameSizeBytes(requested: Long): Int =
        if (requested in 1..MAX_FRAME_BYTES.toLong()) requested.toInt() else FRAME_BYTES

    /** Outbound frame for a PJSIP request of [requestedBytes] bytes. */
    fun frameSamples(requestedBytes: Long, ring: PcmRingBuffer): ShortArray {
        val samples = ShortArray(frameSizeBytes(requestedBytes))
        ring.readInto(samples)
        return samples
    }

    /** True when every PCM sample sits at or below the dead-HAL noise floor (`<= SILENCE_PEAK_THRESHOLD`). */
    fun isZeroAmplitudeChunk(samples: ShortArray, count: Int): Boolean {
        val limit = count.coerceAtMost(samples.size)
        if (limit <= 0) return true
        for (i in 0 until limit) {
            val v = samples[i].toInt()
            if (v > SILENCE_PEAK_THRESHOLD || v < -SILENCE_PEAK_THRESHOLD) return false
        }
        return true
    }
}

/**
 * Fixed-size PCM ring buffer shared by the recorder thread (writer) and PJSIP's
 * media thread (reader).
 *
 * Bytes are stored as unsigned 8-bit values (0..255) so [readInto] can hand them to
 * a pjsua2 [ByteVector] element by element without sign surprises. When the writer
 * outruns the reader the oldest bytes are dropped, so the amount of audio waiting
 * ahead of the call can never exceed [capacity] and the far end's delay stays pinned.
 */
internal class PcmRingBuffer(val capacity: Int) {

    private val ring = ByteArray(capacity)
    private var readPos = 0
    private var writePos = 0

    var buffered = 0
        private set

    @Synchronized
    fun write(src: ByteArray, len: Int) {
        val n = if (len > src.size) src.size else len
        for (i in 0 until n) {
            ring[writePos] = src[i]
            writePos = (writePos + 1) % capacity
        }
        buffered += n
        if (buffered > capacity) {
            // Overrun: drop the oldest audio so latency stays pinned, never grows.
            val excess = buffered - capacity
            readPos = (readPos + excess) % capacity
            buffered = capacity
        }
    }

    /**
     * Fills [out] from the ring. Returns how many leading elements hold real audio;
     * the rest are zeroed, which is what the caller sends as silence on under-run.
     */
    @Synchronized
    fun readInto(out: ShortArray): Int {
        val want = out.size
        val have = if (buffered < want) buffered else want
        for (i in 0 until have) {
            out[i] = (ring[readPos].toInt() and 0xff).toShort()
            readPos = (readPos + 1) % capacity
        }
        buffered -= have
        for (i in have until want) out[i] = LivePcm.SILENCE.toShort()
        return have
    }
}

/**
 * Real-time microphone injection for the in-app capture fallback.
 *
 * The previous fallback recorded WAV chunks and bridged them through an
 * AudioMediaPlayer playlist: the player kept queuing chunks ahead of the call, so
 * the far end's delay grew a few seconds every minute (5 s, 10 s, 15 s...) and the
 * far end heard nothing at all whenever the chunk-writer thread died. This port
 * replaces that pipeline: PJSIP pulls each 20 ms frame straight out of a ring
 * buffer that Voxa's own AudioRecord fills, so there is no queue ahead of the
 * call and no file I/O in the capture path.
 *
 * The ring holds [LivePcm.RING_BYTES] (~500 ms) of audio. When the recorder
 * under-runs the port emits silence instead of stale buffered audio, so the delay
 * can never grow.
 *
 * pjsua2 contract (pjsip/src/pjsua2/media.cpp, `get_frame`): the [MediaFrame] given
 * to [onFrameRequested] starts with an EMPTY buffer, carries the number of bytes
 * PJSIP wants in `frame.size`, and the C++ layer then copies
 * `min(frame.buf.size, frame.size)` bytes to the bridge. A frame must therefore be
 * built from `frame.size` and handed back through `frame.buf`; reading `frame.buf`
 * first yields a zero-length buffer, i.e. permanent silence at the far end.
 */
class LiveCapturePort(
    private val onLog: (String, Boolean) -> Unit
) : AudioMediaPort() {

    private val ring = PcmRingBuffer(LivePcm.RING_BYTES)

    private val recorderLock = Any()
    @Volatile private var audioRecord: AudioRecord? = null
    private var readerThread: Thread? = null
    @Volatile private var running = false

    private fun mapAudioSource(name: String): Int = when (name) {
        "MIC" -> MediaRecorder.AudioSource.MIC
        "VOICE_COMMUNICATION" -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
        "VOICE_RECOGNITION" -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        "CAMCORDER" -> MediaRecorder.AudioSource.CAMCORDER
        else -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
    }

    private fun openRecorder(startIndex: Int, minBuf: Int): Pair<Int, AudioRecord>? {
        for (idx in startIndex until CaptureSourcePolicy.SOURCES.size) {
            val sourceName = CaptureSourcePolicy.SOURCES[idx]
            val rec = try {
                @SuppressLint("MissingPermission")
                AudioRecord(
                    mapAudioSource(sourceName),
                    LivePcm.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, LivePcm.RING_BYTES * 2)
                )
            } catch (e: Throwable) {
                onLog("LiveCapturePort: AudioRecord($sourceName) create failed: ${e.message}", true)
                continue
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                onLog("LiveCapturePort: AudioRecord($sourceName) not initialized", true)
                continue
            }
            try {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    rec.release()
                    onLog("LiveCapturePort: AudioRecord($sourceName) did not enter recording state", true)
                    continue
                }
            } catch (e: Throwable) {
                try { rec.release() } catch (_: Throwable) {}
                onLog("LiveCapturePort: startRecording($sourceName) failed: ${e.message}", true)
                continue
            }
            onLog("LiveCapturePort: capturing from source=$sourceName", false)
            return idx to rec
        }
        return null
    }

    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            LivePcm.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onLog("LiveCapturePort: minBufferSize failed ($minBuf)", true)
            return false
        }
        val opened = openRecorder(0, minBuf) ?: return false
        synchronized(recorderLock) {
            audioRecord = opened.second
        }
        running = true
        readerThread = Thread({ pumpLoop(opened.first, opened.second, minBuf) }, "voxa-live-capture").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        return true
    }

    private fun pumpLoop(initialIndex: Int, initialRec: AudioRecord, minBuf: Int) {
        val shortChunk = ShortArray(LivePcm.FRAME_BYTES / 2)
        val byteChunk = ByteArray(LivePcm.FRAME_BYTES)
        var sourceIndex = initialIndex
        var currentRec = initialRec
        var consecutiveZeroFrames = 0
        var silentWindows = 0
        var exhaustedLogged = false
        var livePeakLogged = false
        try {
            while (running) {
                var read = 0
                while (read < shortChunk.size && running) {
                    val n = currentRec.read(shortChunk, read, shortChunk.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) continue
                var peak = 0
                for (i in 0 until read) {
                    val s = shortChunk[i].toInt()
                    val a = if (s < 0) -s else s
                    if (a > peak) peak = a
                    byteChunk[2 * i] = (s and 0xff).toByte()
                    byteChunk[2 * i + 1] = ((s shr 8) and 0xff).toByte()
                }
                ring.write(byteChunk, read * 2)

                if (!livePeakLogged && peak >= LivePcm.SPEECH_PEAK_LOG_THRESHOLD) {
                    livePeakLogged = true
                    onLog(
                        "LiveCapturePort: live speech detected on source=${CaptureSourcePolicy.SOURCES[sourceIndex]} (peak=$peak)",
                        false
                    )
                }

                if (!LivePcm.isZeroAmplitudeChunk(shortChunk, read)) {
                    consecutiveZeroFrames = 0
                    silentWindows = 0
                } else {
                    consecutiveZeroFrames++
                    // 15 x 20ms = ~300ms at or below noise floor triggers CaptureSourcePolicy.
                    if (consecutiveZeroFrames >= 15) {
                        consecutiveZeroFrames = 0
                        val decision = CaptureSourcePolicy.decide(sourceIndex, silentWindows)
                        when (decision.action) {
                            CaptureSourcePolicy.Action.KEEP -> silentWindows++
                            CaptureSourcePolicy.Action.RESTART_NEXT_SOURCE -> {
                                silentWindows = 0
                                if (!exhaustedLogged) {
                                    onLog("LiveCapturePort: ${decision.reason} (peak=$peak)", true)
                                    val next = openRecorder(decision.nextSourceIndex, minBuf)
                                    if (next != null) {
                                        val (nextIdx, newRec) = next
                                        val oldRec = synchronized(recorderLock) {
                                            if (!running) null
                                            else audioRecord.also { audioRecord = newRec }
                                        }
                                        if (!running) {
                                            try { newRec.stop() } catch (_: Throwable) {}
                                            try { newRec.release() } catch (_: Throwable) {}
                                            break
                                        }
                                        try { oldRec?.stop() } catch (_: Throwable) {}
                                        try { oldRec?.release() } catch (_: Throwable) {}
                                        currentRec = newRec
                                        sourceIndex = nextIdx
                                        livePeakLogged = false
                                    } else {
                                        exhaustedLogged = true
                                    }
                                }
                            }
                            CaptureSourcePolicy.Action.EXHAUSTED -> {
                                if (!exhaustedLogged) {
                                    exhaustedLogged = true
                                    onLog("LiveCapturePort: ${decision.reason}", true)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** PJSIP media thread: build the frame PJSIP asked for, silence on under-run. */
    override fun onFrameRequested(frame: MediaFrame) {
        frame.buf = ByteVector(LivePcm.frameSamples(frame.size, ring))
        frame.type = pjmedia_frame_type.PJMEDIA_FRAME_TYPE_AUDIO
    }

    /** Creates the underlying PJSIP port (call on the PJSIP thread under pjsipLock). */
    fun create(name: String) {
        val fmt = MediaFormatAudio()
        fmt.type = pjmedia_type.PJMEDIA_TYPE_AUDIO
        fmt.clockRate = LivePcm.SAMPLE_RATE.toLong()
        fmt.channelCount = LivePcm.CHANNELS.toLong()
        fmt.bitsPerSample = LivePcm.BITS_PER_SAMPLE.toLong()
        fmt.frameTimeUsec = LivePcm.FRAME_MS * 1000L
        fmt.avgBps = 0
        fmt.maxBps = 0
        createPort(name, fmt)
    }

    fun stop() {
        running = false
        // Unblock a read() that is waiting for the first chunk, then let the thread exit.
        val activeRec = synchronized(recorderLock) { audioRecord }
        try { activeRec?.stop() } catch (_: Throwable) {}
        try { readerThread?.join(1500) } catch (_: Throwable) {}
        readerThread = null
        val remaining = synchronized(recorderLock) { audioRecord.also { audioRecord = null } }
        try { remaining?.release() } catch (_: Throwable) {}
    }
}

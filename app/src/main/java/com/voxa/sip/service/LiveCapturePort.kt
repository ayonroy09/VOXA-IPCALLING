package com.voxa.sip.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.pjsip.pjsua2.AudioMediaPort
import org.pjsip.pjsua2.MediaFormatAudio
import org.pjsip.pjsua2.MediaFrame
import org.pjsip.pjsua2.pjmedia_type
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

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
 * The ring buffer holds [RING_BYTES] (~500 ms) of audio. When the recorder
 * under-runs (mic starved or the port races ahead) [onFrameRequested] emits
 * silence instead of stale buffered audio, so the delay can never grow.
 */
class LiveCapturePort(
    private val onLog: (String, Boolean) -> Unit
) : AudioMediaPort() {

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        const val FRAME_MS = 20L
        const val FRAME_BYTES = (SAMPLE_RATE * CHANNELS * 2 * FRAME_MS / 1000).toInt()
        const val RING_BYTES = FRAME_BYTES * 25 // 500 ms ceiling
        const val SILENCE = 0
    }

    private val lock = ReentrantLock()
    private val ring = ByteArray(RING_BYTES)
    private var readPos = 0
    private var writePos = 0
    private var buffered = 0

    private var audioRecord: AudioRecord? = null
    private var readerThread: Thread? = null
    @Volatile private var running = false

    fun start(): Boolean {
        if (running) return true
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onLog("LiveCapturePort: minBufferSize failed ($minBuf)", true)
            return false
        }
        val rec = try {
            @SuppressLint("MissingPermission")
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, RING_BYTES * 2)
            )
        } catch (e: Throwable) {
            onLog("LiveCapturePort: AudioRecord create failed: ${e.message}", true)
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            onLog("LiveCapturePort: AudioRecord not initialized", true)
            return false
        }
        audioRecord = rec
        running = true
        rec.startRecording()
        readerThread = Thread({ pumpLoop(rec) }, "voxa-live-capture").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        return true
    }

    private fun pumpLoop(rec: AudioRecord) {
        val shortChunk = ShortArray(FRAME_BYTES / 2)
        val byteChunk = ByteArray(FRAME_BYTES)
        try {
            while (running) {
                var read = 0
                while (read < shortChunk.size && running) {
                    val n = rec.read(shortChunk, read, shortChunk.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) continue
                for (i in 0 until read) {
                    val s = shortChunk[i].toInt()
                    byteChunk[2 * i] = (s and 0xff).toByte()
                    byteChunk[2 * i + 1] = ((s shr 8) and 0xff).toByte()
                }
                push(byteChunk, read * 2)
            }
        } catch (_: Throwable) {
        }
    }

    private fun push(data: ByteArray, len: Int) {
        lock.withLock {
            for (i in 0 until len) {
                ring[writePos] = data[i]
                writePos = (writePos + 1) % RING_BYTES
            }
            buffered += len
            if (buffered > RING_BYTES) {
                // Overrun: drop the oldest audio so latency stays pinned, never grows.
                val excess = buffered - RING_BYTES
                readPos = (readPos + excess) % RING_BYTES
                buffered = RING_BYTES
            }
        }
    }

    /** PJSIP media thread: fill the requested frame from the ring, silence on under-run. */
    override fun onFrameRequested(frame: MediaFrame) {
        val out = frame.buf
        lock.withLock {
            val outLen = out.size
            val want = if (outLen < FRAME_BYTES) outLen else FRAME_BYTES
            if (buffered >= want) {
                for (i in 0 until want) {
                    out.set(i, ring[readPos].toShort())
                    readPos = (readPos + 1) % RING_BYTES
                }
                buffered -= want
            } else {
                for (i in 0 until outLen) out.set(i, SILENCE.toShort())
            }
        }
        frame.type = pjmedia_type.PJMEDIA_TYPE_AUDIO
    }

    /** Creates the underlying PJSIP port (call on the PJSIP thread under pjsipLock). */
    fun create(name: String) {
        val fmt = MediaFormatAudio()
        fmt.type = pjmedia_type.PJMEDIA_TYPE_AUDIO
        fmt.clockRate = SAMPLE_RATE.toLong()
        fmt.channelCount = CHANNELS.toLong()
        fmt.bitsPerSample = BITS_PER_SAMPLE.toLong()
        fmt.frameTimeUsec = FRAME_MS * 1000L
        fmt.avgBps = 0
        fmt.maxBps = 0
        createPort(name, fmt)
    }

    fun stop() {
        running = false
        try { readerThread?.join(1500) } catch (_: Throwable) {}
        readerThread = null
        try { audioRecord?.stop() } catch (_: Throwable) {}
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null
    }
}

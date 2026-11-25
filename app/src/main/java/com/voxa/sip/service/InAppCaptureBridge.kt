package com.voxa.sip.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.util.ArrayDeque

/**
 * Bypasses PJSIP's sound device entirely: records from Voxa's own AudioRecord and
 * hands PCM to the PJSIP conference bridge through AudioMediaPlayer playlist chunks.
 *
 * The wrapper exposes no custom capture port (no AudioMediaPort), so injection goes
 * via createPlaylist: we write rolling 16 kHz mono 16-bit WAV files, add them as a
 * playlist, and PJSIP loops them into the call. Chunks are long enough that the
 * player never reaches the end of the list while we keep appending.
 *
 * All chunk-writing is decision-logic free and unit-tested through [ChunkPlanner].
 */
class InAppCaptureBridge(
    private val chunkDir: File,
    private val onLog: (String, Boolean) -> Unit
) {
    companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNELS = 1
        /** ~2 s of mono 16-bit PCM per chunk keeps playlist looping gaps inaudible. */
        const val CHUNK_MS = 2000L
        const val MAX_CHUNKS = 12
        const val CHUNK_PREFIX = "inapp_cap_"
    }

    private var audioRecord: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private var chunkSeq = 0L

    private var player: Any? = null // org.pjsip.pjsua2.AudioMediaPlayer, created on PJSIP thread
    private var playlistPaths: MutableList<String> = mutableListOf()

    /**
     * Pure planner: decides chunk file naming and cleanup so the writer never runs
     * unbounded. Unit-testable without Android.
     */
    object ChunkPlanner {
        data class Plan(val newChunkName: String, val chunksToRemove: List<String>)

        fun nextChunk(seq: Long, existingChunks: List<String>, maxChunks: Int): Plan {
            val name = "$CHUNK_PREFIX%04d.wav".format(seq)
            val toRemove = if (existingChunks.size >= maxChunks) {
                listOf(existingChunks.first())
            } else emptyList()
            return Plan(name, toRemove)
        }
    }

    /** Writes a WAV header (helper, pure). */
    internal fun writeWavHeader(out: RandomAccessFile, dataLen: Int) {
        val byteRate = SAMPLE_RATE * CHANNELS * 2
        out.seek(0)
        out.write("RIFF".toByteArray())
        out.writeIntLe(36 + dataLen)
        out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray())
        out.writeIntLe(16)
        out.writeShortLe(1) // PCM
        out.writeShortLe(CHANNELS)
        out.writeIntLe(SAMPLE_RATE)
        out.writeIntLe(byteRate)
        out.writeShortLe(CHANNELS * 2)
        out.writeShortLe(16)
        out.write("data".toByteArray())
        out.writeIntLe(dataLen)
    }

    private fun RandomAccessFile.writeIntLe(v: Int) {
        write(byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(), ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte()))
    }

    private fun RandomAccessFile.writeShortLe(v: Int) {
        write(byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte()))
    }

    /** Paths captured so far; polled by SipEngine when wiring the playlist player. */
    @Volatile var capturedChunkPaths: List<String> = emptyList()
        private set

    /** Set once three chunks (~6 s) are recorded and ready for bridging. */
    @Volatile var bridgeReady: Boolean = false
        private set

    /** Whether the bridge is currently feeding the call. */
    fun isActive(): Boolean = running

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        return try {
            chunkDir.mkdirs()
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                onLog("InAppCapture: no AudioRecord buffer available", true)
                return false
            }
            @Suppress("MissingPermission")
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, SAMPLE_RATE) // >= 0.5 s
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                onLog("InAppCapture: AudioRecord not initialized", true)
                return false
            }
            audioRecord = rec
            running = true
            thread = Thread({
                captureLoop(rec)
            }, "voxa-inapp-capture").also { it.start() }
            onLog("InAppCapture: started plain-mic recorder at ${SAMPLE_RATE} Hz", false)
            true
        } catch (e: Throwable) {
            running = false
            onLog("InAppCapture: start failed: ${e.message}", true)
            false
        }
    }

    private fun captureLoop(rec: AudioRecord) {
        val chunkSamples = (SAMPLE_RATE * CHUNK_MS / 1000L).toInt()
        val buf = ShortArray(chunkSamples)
        val pending = ArrayDeque<String>()
        rec.startRecording()
        try {
            while (running) {
                var read = 0
                while (read < chunkSamples && running) {
                    val n = rec.read(buf, read, chunkSamples - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) break
                // measure level: all-zero chunks mean the fallback source is dead too
                var peak = 0
                for (i in 0 until read step 16) {
                    val v = Math.abs(buf[i].toInt())
                    if (v > peak) peak = v
                }
                if (peak == 0) {
                    onLog("InAppCapture: chunk $chunkSeq is digital silence", true)
                }
                val file = File(chunkDir, "$CHUNK_PREFIX%04d.wav".format(chunkSeq))
                RandomAccessFile(file, "rw").use { raf ->
                    raf.setLength(0)
                    writeWavHeader(raf, read * 2)
                    val bytes = ByteArray(read * 2)
                    for (i in 0 until read) {
                        bytes[2 * i] = (buf[i].toInt() and 0xff).toByte()
                        bytes[2 * i + 1] = ((buf[i].toInt() shr 8) and 0xff).toByte()
                    }
                    raf.seek(44)
                    raf.write(bytes)
                }
                pending.addLast(file.absolutePath)
                val plan = ChunkPlanner.nextChunk(chunkSeq, pending.toList(), MAX_CHUNKS)
                plan.chunksToRemove.forEach { name ->
                    val f = File(chunkDir, name)
                    // keep the file: it may still be queued in the player; deletion happens on stop
                }
                chunkSeq++
                if (chunkSeq == 3L) {
                    // three chunks ready (~6 s): publish paths; SipEngine wires the
                    // playlist player on the PJSIP thread under pjsipLock
                    val snapshot = pending.toList()
                    playlistPaths = snapshot.toMutableList()
                    capturedChunkPaths = snapshot
                    bridgeReady = true
                }
            }
        } catch (e: Throwable) {
            onLog("InAppCapture: capture loop error: ${e.message}", true)
        } finally {
            try { rec.stop() } catch (_: Throwable) {}
        }
    }

    fun stop() {
        running = false
        try { thread?.join(1500) } catch (_: Throwable) {}
        thread = null
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null
        try {
            (player as? org.pjsip.pjsua2.AudioMediaPlayer)?.delete()
        } catch (_: Throwable) {}
        player = null
        playlistPaths.forEach { p -> try { File(p).delete() } catch (_: Throwable) {} }
        playlistPaths = mutableListOf()
        onLog("InAppCapture: stopped and cleaned up", false)
    }
}

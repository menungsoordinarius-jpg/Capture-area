package com.example.record

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Merekam audio internal perangkat menggunakan AudioPlaybackCaptureConfiguration
 * lalu mengkodekannya menjadi AAC untuk digabung oleh [SharedMuxerCoordinator].
 */
class InternalAudioRecorder(
    private val mediaProjection: MediaProjection,
    private val muxerCoordinator: SharedMuxerCoordinator,
    private val startTimeNs: Long,
) {

    private var audioRecord: AudioRecord? = null
    private var audioEncoder: MediaCodec? = null
    private var workerThread: Thread? = null
    private val running = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun start(): Result<Unit> {
        if (!running.compareAndSet(false, true)) return Result.success(Unit)

        return try {
            val channelMask = selectChannelMask()
            val channelCount = if (channelMask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) {
                error("Ukuran buffer AudioRecord tidak valid: $minBuffer")
            }
            val bufferSize = maxOf(minBuffer * 2, 4096)

            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(channelMask)
                .build()

            val recorder = AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                error("AudioRecord gagal diinisialisasi.")
            }

            val codecFormat = MediaFormat.createAudioFormat(MIME_AAC, SAMPLE_RATE, channelCount).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }

            val encoder = MediaCodec.createEncoderByType(MIME_AAC)
            encoder.configure(codecFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            recorder.startRecording()

            audioRecord = recorder
            audioEncoder = encoder

            workerThread = Thread(
                { runAudioLoop(recorder, encoder, bufferSize) },
                "TangkapAreaAudioRecord",
            ).apply { start() }

            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(LOG_TAG, "Gagal memulai audio internal, lanjut tanpa suara: ${t.message}", t)
            running.set(false)
            releaseResources()
            Result.failure(t)
        }
    }

    fun stop() {
        running.set(false)
        runCatching { workerThread?.join(JOIN_TIMEOUT_MS) }
        workerThread = null
        releaseResources()
    }

    private fun runAudioLoop(recorder: AudioRecord, encoder: MediaCodec, bufferSize: Int) {
        val pcmBuffer = ByteArray(minOf(bufferSize, 4096))
        val bufferInfo = MediaCodec.BufferInfo()
        var eosSent = false

        while (running.get() || !eosSent) {
            if (running.get()) {
                val readBytes = recorder.read(pcmBuffer, 0, pcmBuffer.size)
                if (readBytes > 0) {
                    val inputIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = encoder.getInputBuffer(inputIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            val toCopy = minOf(readBytes, inputBuffer.remaining())
                            inputBuffer.put(pcmBuffer, 0, toCopy)
                            val ptsUs = ((System.nanoTime() - startTimeNs) / 1000L).coerceAtLeast(0L)
                            encoder.queueInputBuffer(inputIndex, 0, toCopy, ptsUs, 0)
                        }
                    }
                }
            } else if (!eosSent) {
                val inputIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
                if (inputIndex >= 0) {
                    val ptsUs = ((System.nanoTime() - startTimeNs) / 1000L).coerceAtLeast(0L)
                    encoder.queueInputBuffer(
                        inputIndex,
                        0,
                        0,
                        ptsUs,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                    )
                    eosSent = true
                }
            }

            if (drainAudioEncoder(encoder, bufferInfo) && eosSent) {
                break
            }
        }
    }

    private fun drainAudioEncoder(encoder: MediaCodec, bufferInfo: MediaCodec.BufferInfo): Boolean {
        while (true) {
            val outIndex = try {
                encoder.dequeueOutputBuffer(bufferInfo, 0L)
            } catch (_: Throwable) {
                return true
            }
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    muxerCoordinator.addAudioTrack(encoder.outputFormat)
                }

                outIndex >= 0 -> {
                    val outBuffer = encoder.getOutputBuffer(outIndex)
                    if (outBuffer != null) {
                        muxerCoordinator.writeAudioSample(outBuffer, bufferInfo)
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        return true
                    }
                }
            }
        }
    }

    private fun selectChannelMask(): Int {
        val stereoMin = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        return if (stereoMin > 0) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
    }

    private fun releaseResources() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaRecord"
        private const val MIME_AAC = "audio/mp4a-latm"
        private const val SAMPLE_RATE = 44100
        private const val AUDIO_BITRATE = 128_000
        private const val TIMEOUT_US = 10_000L
        private const val JOIN_TIMEOUT_MS = 1_500L
    }
}

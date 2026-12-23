package com.example.record

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedVideoOutput(
    val uri: Uri,
    val displayName: String,
)

/**
 * Mengelola MediaMuxer secara thread-safe untuk menulis track video H.264 dan
 * audio AAC (opsional) langsung ke file MP4 di Movies/TangkapArea lewat MediaStore.
 */
class SharedMuxerCoordinator(
    private val context: Context,
    expectAudio: Boolean,
) {

    private val lock = Any()
    private var expectedTrackCount = if (expectAudio) 2 else 1
    private var audioTrackEnabled = expectAudio

    private var videoUri: Uri? = null
    private var displayName: String = ""
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var muxer: MediaMuxer? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var closed = false
    private var hasVideoSample = false

    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L

    fun prepare(): Result<Unit> = runCatching {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        displayName = "TangkapArea_$timestamp.mp4"

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER_NAME")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val insertedUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Gagal membuat entri MediaStore untuk video.")

        val pfd = resolver.openFileDescriptor(insertedUri, "rw")
            ?: run {
                resolver.delete(insertedUri, null, null)
                error("Gagal membuka FileDescriptor MediaStore.")
            }

        synchronized(lock) {
            videoUri = insertedUri
            fileDescriptor = pfd
            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    fun isStarted(): Boolean = synchronized(lock) { muxerStarted }

    fun disableAudioTrack() {
        synchronized(lock) {
            if (!audioTrackEnabled || muxerStarted || closed) return
            audioTrackEnabled = false
            expectedTrackCount = 1
            maybeStartMuxerLocked()
        }
    }

    fun addVideoTrack(format: MediaFormat): Int {
        synchronized(lock) {
            if (closed || videoTrackIndex >= 0) return videoTrackIndex
            val activeMuxer = muxer ?: return -1
            videoTrackIndex = activeMuxer.addTrack(format)
            maybeStartMuxerLocked()
            return videoTrackIndex
        }
    }

    fun addAudioTrack(format: MediaFormat): Int {
        synchronized(lock) {
            if (closed || !audioTrackEnabled || audioTrackIndex >= 0) return audioTrackIndex
            val activeMuxer = muxer ?: return -1
            audioTrackIndex = activeMuxer.addTrack(format)
            maybeStartMuxerLocked()
            return audioTrackIndex
        }
    }

    fun writeVideoSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (info.size <= 0 || (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
        synchronized(lock) {
            if (!muxerStarted || closed || videoTrackIndex < 0) return
            val activeMuxer = muxer ?: return
            val safePts = if (info.presentationTimeUs <= lastVideoPtsUs) {
                lastVideoPtsUs + 1L
            } else {
                info.presentationTimeUs
            }
            lastVideoPtsUs = safePts
            val adjusted = MediaCodec.BufferInfo().apply {
                set(info.offset, info.size, safePts, info.flags)
            }
            buffer.position(adjusted.offset)
            buffer.limit(adjusted.offset + adjusted.size)
            runCatching {
                activeMuxer.writeSampleData(videoTrackIndex, buffer, adjusted)
                hasVideoSample = true
            }.onFailure { err ->
                Log.w(LOG_TAG, "Gagal menulis sampel video: ${err.message}", err)
            }
        }
    }

    fun writeAudioSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (info.size <= 0 || (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) return
        synchronized(lock) {
            if (!muxerStarted || closed || audioTrackIndex < 0) return
            val activeMuxer = muxer ?: return
            val safePts = if (info.presentationTimeUs <= lastAudioPtsUs) {
                lastAudioPtsUs + 1L
            } else {
                info.presentationTimeUs
            }
            lastAudioPtsUs = safePts
            val adjusted = MediaCodec.BufferInfo().apply {
                set(info.offset, info.size, safePts, info.flags)
            }
            buffer.position(adjusted.offset)
            buffer.limit(adjusted.offset + adjusted.size)
            runCatching {
                activeMuxer.writeSampleData(audioTrackIndex, buffer, adjusted)
            }.onFailure { err ->
                Log.w(LOG_TAG, "Gagal menulis sampel audio: ${err.message}", err)
            }
        }
    }

    private fun maybeStartMuxerLocked() {
        if (muxerStarted || closed) return
        val addedCount = (if (videoTrackIndex >= 0) 1 else 0) + (if (audioTrackIndex >= 0) 1 else 0)
        if (addedCount >= expectedTrackCount) {
            muxer?.start()
            muxerStarted = true
        }
    }

    fun finishAndPublish(): Result<SavedVideoOutput> {
        var uriToHandle: Uri?
        var nameSnapshot: String
        var pfdToClose: ParcelFileDescriptor?
        var muxerToRelease: MediaMuxer?
        var validOutput: Boolean

        synchronized(lock) {
            if (closed) {
                val existing = videoUri
                return if (existing != null && hasVideoSample) {
                    Result.success(SavedVideoOutput(existing, displayName))
                } else {
                    Result.failure(IllegalStateException("Muxer sudah ditutup tanpa hasil."))
                }
            }
            closed = true
            uriToHandle = videoUri
            nameSnapshot = displayName
            pfdToClose = fileDescriptor
            muxerToRelease = muxer
            validOutput = muxerStarted && hasVideoSample
            fileDescriptor = null
            muxer = null
        }

        if (muxerToRelease != null) {
            if (muxerStarted) {
                runCatching { muxerToRelease.stop() }
                    .onFailure {
                        Log.w(LOG_TAG, "Gagal stop MediaMuxer: ${it.message}", it)
                        validOutput = false
                    }
            }
            runCatching { muxerToRelease.release() }
        }
        runCatching { pfdToClose?.close() }

        val targetUri = uriToHandle
            ?: return Result.failure(IllegalStateException("URI video tidak tersedia."))

        val resolver = context.contentResolver
        return if (validOutput) {
            val publishValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            runCatching {
                resolver.update(targetUri, publishValues, null, null)
                SavedVideoOutput(targetUri, nameSnapshot)
            }
        } else {
            runCatching { resolver.delete(targetUri, null, null) }
            Result.failure(IllegalStateException("Tidak ada frame video yang berhasil direkam."))
        }
    }

    companion object {
        private const val FOLDER_NAME = "TangkapArea"
        private const val LOG_TAG = "TangkapAreaRecord"
    }
}

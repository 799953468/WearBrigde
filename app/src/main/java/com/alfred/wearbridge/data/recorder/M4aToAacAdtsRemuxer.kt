package com.alfred.wearbridge.data.recorder

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.alfred.wearbridge.core.camera.AdtsHeaderCodec
import com.alfred.wearbridge.core.contract.PackageNames
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Lossless `.m4a` (MP4/3GP AAC-LC) -> `.aac` (ADTS) stream remuxer using Android's built-in
 * [MediaExtractor] and [AdtsHeaderCodec].
 *
 * Performs zero audio decoding or re-encoding: raw AAC access units are copied verbatim with a
 * 7-byte ADTS header prepended to each frame, writing atomically via a temporary sibling file.
 */
object M4aToAacAdtsRemuxer {

    private const val MIN_SAMPLE_BUFFER_BYTES = 64 * 1024
    private const val MAX_SAMPLE_BUFFER_BYTES = 256 * 1024
    private const val OUTPUT_STREAM_BUFFER_BYTES = 64 * 1024

    fun remux(sourceFile: File, destFile: File): Boolean {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) return false
        val parent = destFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false

        val tempFile = File(parent, ".wearbridge_tmp_${destFile.name}")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackIndex = findAacTrackIndex(extractor)
            if (trackIndex < 0) {
                Log.w(PackageNames.LOG_TAG, "M4aToAacAdtsRemuxer: no AAC track in ${sourceFile.name}")
                return false
            }

            val format = extractor.getTrackFormat(trackIndex)
            val aacConfig = resolveAacConfig(format) ?: run {
                Log.w(PackageNames.LOG_TAG, "M4aToAacAdtsRemuxer: unsupported AAC config in ${sourceFile.name}")
                return false
            }

            extractor.selectTrack(trackIndex)
            val maxInputSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                0
            }
            val bufferCapacity = maxInputSize.coerceIn(MIN_SAMPLE_BUFFER_BYTES, MAX_SAMPLE_BUFFER_BYTES)
            val sampleBuffer = ByteBuffer.allocate(bufferCapacity)
            val adtsHeader = ByteArray(AdtsHeaderCodec.ADTS_HEADER_SIZE)
            var frameCount = 0
            var invalidFrame = false

            BufferedOutputStream(FileOutputStream(tempFile), OUTPUT_STREAM_BUFFER_BYTES).use { out ->
                while (true) {
                    sampleBuffer.clear()
                    val sampleSize = extractor.readSampleData(sampleBuffer, 0)
                    if (sampleSize < 0) break
                    if (sampleSize == 0) {
                        if (!extractor.advance()) break
                        continue
                    }
                    if (!AdtsHeaderCodec.writeAdtsHeader(adtsHeader, sampleSize, aacConfig)) {
                        Log.w(
                            PackageNames.LOG_TAG,
                            "M4aToAacAdtsRemuxer: frame size $sampleSize exceeds ADTS limit",
                        )
                        invalidFrame = true
                        break
                    }
                    out.write(adtsHeader, 0, AdtsHeaderCodec.ADTS_HEADER_SIZE)
                    out.write(sampleBuffer.array(), sampleBuffer.arrayOffset(), sampleSize)
                    frameCount++
                    if (!extractor.advance()) break
                }
                if (!invalidFrame) {
                    out.flush()
                }
            }

            if (invalidFrame || frameCount <= 0 || tempFile.length() <= 0L) {
                tempFile.delete()
                return false
            }
            if (!tempFile.renameTo(destFile)) {
                if (destFile.exists()) {
                    destFile.delete()
                }
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
            }
            return destFile.exists() && destFile.length() > 0L
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "M4aToAacAdtsRemuxer: remux failed for ${sourceFile.name}", t)
            tempFile.delete()
            return false
        } finally {
            try {
                extractor.release()
            } catch (_: Throwable) {
                // Ignore extractor teardown errors.
            }
        }
    }

    private fun findAacTrackIndex(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
            if (mime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)) {
                return i
            }
        }
        return -1
    }

    private fun resolveAacConfig(format: MediaFormat): AdtsHeaderCodec.AacConfig? {
        val csd0 = format.getByteBuffer("csd-0")
        if (csd0 != null && csd0.remaining() >= 2) {
            val bytes = ByteArray(csd0.remaining())
            csd0.duplicate().get(bytes)
            AdtsHeaderCodec.parseAudioSpecificConfig(bytes)?.let { return it }
        }
        val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            return null
        }
        val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            return null
        }
        val profile = if (format.containsKey(MediaFormat.KEY_AAC_PROFILE)) {
            format.getInteger(MediaFormat.KEY_AAC_PROFILE)
        } else {
            AdtsHeaderCodec.AAC_OBJECT_TYPE_LC
        }
        return AdtsHeaderCodec.fromTrackParameters(
            sampleRateHz = sampleRate,
            channelCount = channels,
            aacProfile = profile,
        )
    }
}

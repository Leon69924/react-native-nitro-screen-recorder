package com.margelo.nitro.nitroscreenrecorder.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Build
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

private const val TAG = "RecorderUtils"

/**
 * A data class to hold screen dimension properties.
 */
data class ScreenMetrics(val width: Int, val height: Int, val density: Int)

/**
 * A singleton object containing utility functions for screen recording.
 */
object RecorderUtils {

  /**
   * Initializes and returns the screen metrics (width, height, density).
   */
  fun initializeScreenMetrics(context: Context): ScreenMetrics {
    Log.d(TAG, "📐 Initializing screen metrics...")
    val windowManager =
      context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val displayMetrics = DisplayMetrics()

    val width: Int
    val height: Int
    val density: Int

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val bounds = windowManager.currentWindowMetrics.bounds
      width = bounds.width()
      height = bounds.height()
      density = context.resources.displayMetrics.densityDpi
    } else {
      @Suppress("DEPRECATION")
      windowManager.defaultDisplay.getMetrics(displayMetrics)
      width = displayMetrics.widthPixels
      height = displayMetrics.heightPixels
      density = displayMetrics.densityDpi
    }

    Log.d(TAG, "📐 Screen metrics: ${width}x${height}, density: $density")
    return ScreenMetrics(width, height, density)
  }

  /**
   * Creates a notification channel for the recording service (required for Android O+).
   */
  fun createNotificationChannel(
    context: Context,
    channelId: String,
    channelName: String,
    channelDescription: String
  ) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Log.d(TAG, "🔔 Creating notification channel: $channelId")
      val channel = NotificationChannel(
        channelId,
        channelName,
        NotificationManager.IMPORTANCE_LOW
      ).apply {
        description = channelDescription
        setSound(null, null)
      }

      val notificationManager =
        context.getSystemService(NotificationManager::class.java)
      notificationManager.createNotificationChannel(channel)
      Log.d(TAG, "✅ Notification channel '$channelId' created")
    }
  }

  /**
   * Creates a new video file in the specified directory.
   */
  fun createOutputFile(directory: File, prefix: String): File {
    Log.d(TAG, "📁 Creating output file with prefix '$prefix'...")
    if (!directory.exists()) {
      Log.d(TAG, "📁 Creating directory: ${directory.absolutePath}")
      directory.mkdirs()
    }

    val timestamp =
      SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val fileName = "${prefix}_$timestamp.mp4"
    val file = File(directory, fileName)
    Log.d(TAG, "📁 Created output file: ${file.absolutePath}")
    return file
  }

  /**
  * Retrieves the duration of a video file in **seconds**.
  */
  fun getVideoDuration(file: File): Double {
    if (!file.exists()) return 0.0
    return try {
      val retriever = MediaMetadataRetriever().apply {
        setDataSource(file.absolutePath)
      }
      // extract as ms, convert to Double, divide by 1000
      val seconds = retriever
        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
        ?.toDouble()
        ?.div(1_000.0) ?: 0.0
      retriever.release()
      seconds
    } catch (e: Exception) {
      Log.w(TAG, "Could not get video duration: ${e.message}")
      0.0
    }
  }

  /**
   * Clamps the requested capture size to what the device's hardware video
   * encoder for [mime] actually supports, **preserving aspect ratio**
   * (downscale, never crop) and honoring the encoder's width/height alignment.
   *
   * Some devices report a screen larger than their encoder ceiling — e.g. the
   * Zebra ET40 screen is 1920x1200 but its Qualcomm AVC/HEVC encoder maxes at
   * 1920x1088. Feeding the full size makes the encoder fail right after start
   * ("Component returned error: 0xffffffff"), which then surfaces as
   * MediaRecorder.stop() -1007 and a missing file. Clamping keeps the whole
   * screen visible (scaled) and works across devices: phones/tablets within the
   * encoder limits are unaffected.
   */
  fun computeEncoderSize(
    width: Int,
    height: Int,
    mime: String = MediaFormat.MIMETYPE_VIDEO_AVC
  ): Pair<Int, Int> {
    return try {
      val caps = findEncoderVideoCapabilities(mime)
        ?: return Pair(makeEven(width), makeEven(height))

      val wAlign = maxOf(caps.widthAlignment, 2)
      val hAlign = maxOf(caps.heightAlignment, 2)
      val maxW = caps.supportedWidths.upper
      val maxH = caps.supportedHeights.upper

      var w = width
      var h = height
      // Uniform scale so both sides fit the encoder ceiling — aspect preserved.
      if (w > maxW || h > maxH) {
        val scale = minOf(maxW.toDouble() / w, maxH.toDouble() / h)
        w = (w * scale).toInt()
        h = (h * scale).toInt()
      }
      // Align down to the encoder's required alignment.
      w = (w / wAlign) * wAlign
      h = (h / hAlign) * hAlign
      // Guard against any rounding pushing us back over the ceiling.
      while (w > maxW) w -= wAlign
      while (h > maxH) h -= hAlign
      // Final capability check; step the height down if the exact size is unsupported.
      var guard = 0
      while (w >= wAlign && h >= hAlign && !caps.isSizeSupported(w, h) && guard < 128) {
        h -= hAlign
        guard++
      }
      if (w < wAlign || h < hAlign) {
        Log.w(TAG, "⚠️ Encoder size clamp produced invalid size, falling back to even screen size")
        return Pair(makeEven(width), makeEven(height))
      }
      Log.d(
        TAG,
        "📐 Encoder size clamp: ${width}x$height -> ${w}x$h (max ${maxW}x$maxH, align ${wAlign}x$hAlign)"
      )
      Pair(w, h)
    } catch (e: Exception) {
      Log.w(TAG, "Encoder size clamp failed (${e.message}); using even screen size")
      Pair(makeEven(width), makeEven(height))
    }
  }

  private fun makeEven(value: Int): Int = value and 1.inv()

  /**
   * Returns the [MediaCodecInfo.VideoCapabilities] of the encoder MediaRecorder
   * will most likely pick for [mime]: the hardware encoder is preferred (that's
   * the one that actually has the low ceiling), falling back to any encoder.
   */
  private fun findEncoderVideoCapabilities(mime: String): MediaCodecInfo.VideoCapabilities? {
    val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    var fallback: MediaCodecInfo.VideoCapabilities? = null
    for (info in list.codecInfos) {
      if (!info.isEncoder) continue
      val type = info.supportedTypes.firstOrNull { it.equals(mime, ignoreCase = true) }
        ?: continue
      val caps = info.getCapabilitiesForType(type).videoCapabilities ?: continue
      val name = info.name.lowercase()
      val isSoftware =
        name.contains("c2.android.") || name.contains("omx.google.") || name.contains(".sw.")
      if (!isSoftware) return caps
      if (fallback == null) fallback = caps
    }
    return fallback
  }

  /**
   * Configures and returns a MediaRecorder instance.
   */
  fun setupMediaRecorder(
    context: Context,
    enableMicrophone: Boolean,
    outputFile: File,
    screenWidth: Int,
    screenHeight: Int,
    videoBitrate: Int
  ): MediaRecorder {
    Log.d(TAG, "🎬 Setting up MediaRecorder: enableMic=$enableMicrophone")

    val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      MediaRecorder(context)
    } else {
      @Suppress("DEPRECATION")
      MediaRecorder()
    }

    try {
      recorder.apply {
        setVideoSource(MediaRecorder.VideoSource.SURFACE)
        if (enableMicrophone) {
          setAudioSource(MediaRecorder.AudioSource.MIC)
        }

        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (enableMicrophone) {
          setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        }

        setOutputFile(outputFile.absolutePath)
        setVideoSize(screenWidth, screenHeight)
        setVideoFrameRate(30)
        setVideoEncodingBitRate(videoBitrate) // e.g., 2 * 1024 * 1024 for 2 Mbps

        if (enableMicrophone) {
          setAudioEncodingBitRate(128000)
          setAudioSamplingRate(44100)
        }
      }
      Log.d(TAG, "✅ MediaRecorder setup complete")
    } catch (e: Exception) {
      Log.e(TAG, "❌ Error setting up MediaRecorder: ${e.message}")
      recorder.release()
      throw e
    }

    return recorder
  }

  /**
   * Deletes all .mp4 files in a given directory.
   */
  fun clearDirectory(directory: File) {
    Log.d(TAG, "🧹 Clearing directory: ${directory.absolutePath}")
    if (directory.exists() && directory.isDirectory) {
      directory.listFiles()?.forEach { file ->
        if (file.isFile && file.name.endsWith(".mp4")) {
          if (file.delete()) {
            Log.d(TAG, "🗑️ Deleted file: ${file.name}")
          } else {
            Log.w(TAG, "⚠️ Failed to delete file: ${file.name}")
          }
        }
      }
    } else {
      Log.d(TAG, "ℹ️ Directory does not exist, nothing to clear.")
    }
  }

  /**
   * Optimizes an MP4 file for streaming by moving the moov atom to the beginning.
   * This enables progressive playback and faster video startup.
   *
   * Uses embedded QtFastStart implementation for efficient moov atom relocation.
   */
  fun optimizeForStreaming(inputFile: File): File {
    if (!inputFile.exists()) {
      Log.e(TAG, "❌ Input file does not exist: ${inputFile.absolutePath}")
      return inputFile
    }

    val tempFile = File(inputFile.parent, "${inputFile.nameWithoutExtension}_optimized.mp4")

    try {
      Log.d(TAG, "🎬 Optimizing MP4 for streaming: ${inputFile.name}")

      FileInputStream(inputFile).use { fis ->
        FileOutputStream(tempFile).use { fos ->
          val success = com.margelo.nitro.nitroscreenrecorder.QtFastStart.fastStart(fis.channel, fos.channel)

          if (success) {
            Log.d(TAG, "✅ Moov atom successfully moved to beginning")
          } else {
            Log.i(TAG, "ℹ️ Moov atom already at beginning, no optimization needed")
            // File is already optimized, clean up temp file and return original
            tempFile.delete()
            return inputFile
          }
        }
      }

      // Replace original with optimized version
      if (inputFile.delete()) {
        if (tempFile.renameTo(inputFile)) {
          Log.d(TAG, "✅ MP4 optimization complete: ${inputFile.absolutePath}")
          return inputFile
        } else {
          Log.e(TAG, "❌ Failed to rename optimized file")
          tempFile.delete()
          return inputFile
        }
      } else {
        Log.e(TAG, "❌ Failed to delete original file")
        tempFile.delete()
        return inputFile
      }

    } catch (e: com.margelo.nitro.nitroscreenrecorder.QtFastStart.QtFastStartException) {
      Log.e(TAG, "❌ QtFastStart error: ${e.message}", e)
      tempFile.delete()
      return inputFile
    } catch (e: Exception) {
      Log.e(TAG, "❌ Failed to optimize MP4 for streaming: ${e.message}", e)
      tempFile.delete()
      return inputFile
    }
  }
}

package com.mahaesuvidha.upitracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OCR feasibility prototype only. It does not save transactions.
 * Frames are held in memory; recognized text is not persisted or logged.
 * Credential-screen OCR results are immediately discarded.
 */
class PhonePeOcrCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var worker: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastProcessedAt = 0L
    private var lastScreenKey = ""
    private var lastScreenAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        startForeground(NOTIFICATION_ID, notification("PhonePe OCR prototype is active"))
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (resultCode == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, Handler(mainLooper))
            startCapture()
        } catch (_: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startCapture() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        worker = HandlerThread("MahaPhonePeOcr").also { it.start() }
        handler = Handler(worker!!.looper)
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection?.createVirtualDisplay(
            "MahaUPIPhonePeOCR",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
        reader?.setOnImageAvailableListener({ imageReader ->
            val now = System.currentTimeMillis()
            // Process on screen changes/events, with at most one retry per second.
            if (now - lastProcessedAt < 900L || !processing.compareAndSet(false, true)) {
                imageReader.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            val image = imageReader.acquireLatestImage() ?: run {
                processing.set(false); return@setOnImageAvailableListener
            }
            lastProcessedAt = now
            val bitmap = try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val padded = Bitmap.createBitmap(
                    width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888
                )
                padded.copyPixelsFromBuffer(buffer)
                Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
            } catch (_: Exception) {
                null
            } finally {
                image.close()
            }
            if (bitmap == null) {
                processing.set(false); return@setOnImageAvailableListener
            }
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val text = result.text
                    val lower = text.lowercase(Locale.ROOT)
                    val credential = listOf(
                        "upi pin", "enter pin", "enter your pin", "enter otp",
                        "one time password", "verification code"
                    ).any { lower.contains(it) }
                    if (!credential) {
                        val screen = classify(text)
                        if (screen != "OTHER") {
                            val key = "$screen:${text.hashCode()}"
                            if (key != lastScreenKey || System.currentTimeMillis() - lastScreenAt >= 1000L) {
                                lastScreenKey = key
                                lastScreenAt = System.currentTimeMillis()
                                val count = text.lines().count { it.isNotBlank() }
                                getSharedPreferences("phonepe_ocr_diagnostics", MODE_PRIVATE)
                                    .edit()
                                    .putString("last_screen", screen)
                                    .putInt("last_line_count", count)
                                    .putLong("last_seen", System.currentTimeMillis())
                                    .apply()
                                sendBroadcast(Intent(ACTION_OCR_STATUS).setPackage(packageName).apply {
                                    putExtra("screen", screen)
                                    putExtra("line_count", count)
                                })
                            }
                        }
                    }
                    bitmap.recycle()
                    processing.set(false)
                }
                .addOnFailureListener {
                    bitmap.recycle()
                    processing.set(false)
                }
        }, handler)
    }

    private fun classify(raw: String): String {
        val t = raw.lowercase(Locale.ROOT)
        return when {
            listOf("payment successful", "paid successfully", "transaction successful",
                "successfully paid", "sent successfully").any { t.contains(it) } -> "SUCCESS_RECEIPT"
            t.contains("banking name") || t.contains("enter amount") || t.contains("transfer money") -> "TRANSFER_COMPOSER"
            Regex("(?<!\\d)[6-9]\\d{9}(?!\\d)").containsMatchIn(t) &&
                (t.contains("pay") || t.contains("contact") || t.contains("mobile")) -> "RECIPIENT"
            else -> "OTHER"
        }
    }

    private fun notification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Maha UPI Tracker")
            .setContentText(message)
            .setOngoing(true)
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "PhonePe OCR Capture", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        reader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        reader?.close()
        projection?.stop()
        worker?.quitSafely()
        recognizer.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "projection_data"
        const val ACTION_OCR_STATUS = "com.mahaesuvidha.upitracker.OCR_STATUS"
        private const val CHANNEL_ID = "phonepe_ocr_capture"
        private const val NOTIFICATION_ID = 7321
    }
}

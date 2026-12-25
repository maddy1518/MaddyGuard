package com.maddyguard.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FrontCameraCapturer(private val context: Context) {

    fun captureToMaddyFolder(isAlert: Boolean, onDone: (String?) -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            onDone(null)
            return
        }

        val thread = HandlerThread("MaddyCamThread").apply { start() }
        val handler = Handler(thread.looper)
        var finished = false
        var cameraDevice: CameraDevice? = null
        var reader: ImageReader? = null

        fun finish(result: String?) {
            if (finished) return
            finished = true
            try { cameraDevice?.close() } catch (_: Exception) {}
            try { reader?.close() } catch (_: Exception) {}
            try { thread.quitSafely() } catch (_: Exception) {}
            onDone(result)
        }

        // Safety timeout so camera never hangs
        handler.postDelayed({ finish(null) }, 6500L)

        try {
            val mgr = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var frontId: String? = null
            var sensorOrientation = 270
            for (id in mgr.cameraIdList) {
                val chars = mgr.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT) {
                    frontId = id
                    sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
                    break
                }
            }
            if (frontId == null) {
                finish(null)
                return
            }

            reader = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 2)
            reader.setOnImageAvailableListener({ r ->
                val img = try { r.acquireLatestImage() } catch (_: Exception) { null }
                if (img == null) {
                    finish(null)
                    return@setOnImageAvailableListener
                }
                try {
                    val buf = img.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    img.close()
                    val rotated = fixFrontOrientation(bytes, sensorOrientation)
                    val savedUri = saveIntoMaddyGuardFolder(rotated, isAlert)
                    finish(savedUri)
                } catch (_: Exception) {
                    try { img.close() } catch (_: Exception) {}
                    finish(null)
                }
            }, handler)

            mgr.openCamera(frontId, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    cameraDevice = cam
                    try {
                        val surface = reader!!.surface
                        @Suppress("DEPRECATION")
                        cam.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(session: CameraCaptureSession) {
                                try {
                                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                        addTarget(surface)
                                        set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                                        set(CaptureRequest.JPEG_QUALITY, 86.toByte())
                                    }
                                    // Brief delay lets auto-exposure settle so selfie isn't black
                                    handler.postDelayed({
                                        try {
                                            session.capture(req.build(), null, handler)
                                        } catch (_: Exception) {
                                            finish(null)
                                        }
                                    }, 350L)
                                } catch (_: Exception) {
                                    finish(null)
                                }
                            }
                            override fun onConfigureFailed(session: CameraCaptureSession) = finish(null)
                        }, handler)
                    } catch (_: Exception) {
                        finish(null)
                    }
                }
                override fun onDisconnected(cam: CameraDevice) = finish(null)
                override fun onError(cam: CameraDevice, error: Int) = finish(null)
            }, handler)
        } catch (_: Exception) {
            finish(null)
        }
    }

    private fun fixFrontOrientation(jpeg: ByteArray, sensorOrientation: Int): ByteArray {
        return try {
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return jpeg
            val m = Matrix()
            // Rotate upright & mirror front camera naturally
            m.postRotate(sensorOrientation.toFloat())
            m.postScale(-1f, 1f)
            val fixed = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            bmp.recycle()
            val out = ByteArrayOutputStream()
            fixed.compress(Bitmap.CompressFormat.JPEG, 88, out)
            fixed.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            jpeg
        }
    }

    private fun saveIntoMaddyGuardFolder(jpegBytes: ByteArray, isAlert: Boolean): String? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = if (isAlert) "ALERT" else "UNLOCK"
        val fileName = "MaddyGuard_${prefix}_$stamp.jpg"

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Maddy Guard")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { it.write(jpegBytes) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri.toString()
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Maddy Guard")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { it.write(jpegBytes) }
                file.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }
}

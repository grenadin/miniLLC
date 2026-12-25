package org.microg.locationtest

import android.content.ContentValues
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Camera that saves the given location, with its own accuracy and time, into each photo. */
class PhotoCamera(private val activity: AppCompatActivity, private val previewView: PreviewView) {
    private val executor = ContextCompat.getMainExecutor(activity)
    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var camera: Camera? = null
    private var wanted = false

    var front = false
    var flash = false
        set(value) {
            field = value
            imageCapture?.flashMode = flashMode
        }
    private val flashMode get() = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF

    val hasFlash: Boolean get() = camera?.cameraInfo?.hasFlashUnit() == true
    val minZoom: Float get() = camera?.cameraInfo?.zoomState?.value?.minZoomRatio ?: 1f
    val maxZoom: Float get() = camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f

    fun open(onReady: () -> Unit, onError: (Exception) -> Unit) {
        wanted = true
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                if (!wanted) return@addListener
                val shape = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
                val preview = Preview.Builder().setResolutionSelector(shape).build()
                    .apply { setSurfaceProvider(previewView.surfaceProvider) }
                val capture = ImageCapture.Builder().setResolutionSelector(shape).setFlashMode(flashMode)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(activity, selector, preview, capture)
                imageCapture = capture
                onReady()
            } catch (e: Exception) {
                onError(e)
            }
        }, executor)
    }

    fun close() {
        wanted = false
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    /** Returns false if this camera cannot reach [ratio]. */
    fun zoomTo(ratio: Float): Boolean {
        val control = camera?.cameraControl ?: return false
        if (ratio !in minZoom..maxZoom) return false
        control.setZoomRatio(ratio)
        return true
    }

    fun takePhoto(location: Location?, rotation: Int, onSaved: (Uri) -> Unit, onError: (Exception) -> Unit) {
        val capture = imageCapture ?: return onError(IllegalStateException("Camera is not ready"))
        capture.targetRotation = rotation
        val name = "miniLLC_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
        var file: File? = null
        val target = if (Build.VERSION.SDK_INT >= 29) {
            ImageCapture.OutputFileOptions.Builder(
                activity.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/miniLLC")
                }
            )
        } else {
            file = File(activity.getExternalFilesDir(null), name)
            ImageCapture.OutputFileOptions.Builder(file)
        }
        val options = target.setMetadata(ImageCapture.Metadata().apply { this.location = location }).build()
        capture.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                try {
                    val uri = output.savedUri ?: Uri.fromFile(file)
                    if (location != null && location.hasAccuracy()) writeAccuracy(uri, location.accuracy)
                    onSaved(uri)
                } catch (e: Exception) {
                    onError(e)
                }
            }

            override fun onError(exception: ImageCaptureException) = onError(exception as Exception)
        })
    }

    private fun writeAccuracy(uri: Uri, meters: Float) {
        activity.contentResolver.openFileDescriptor(uri, "rw")?.use {
            ExifInterface(it.fileDescriptor).apply {
                setAttribute(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, "${(meters * 100).toInt()}/100")
                saveAttributes()
            }
        }
    }
}

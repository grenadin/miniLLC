package org.microg.locationtest

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.location.Location
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import java.util.Locale

/** Full-screen camera, laid out like a phone's own camera app, that records the location fixes of each shot. */
class CameraPage(
    private val activity: AppCompatActivity,
    private val gps: () -> Location?,
    private val network: () -> Location?,
    private val onPhoto: (uri: Uri, fixes: String) -> Unit,
    private val onShowPhoto: (uri: Uri, fixes: String) -> Unit
) {
    private val page: View = activity.findViewById(R.id.pageCamera)
    private val hiddenBars = listOf<View>(activity.findViewById(R.id.barTabs), activity.findViewById(R.id.barStatus))
    private val viewfinder: ViewfinderLayout = activity.findViewById(R.id.viewfinder)
    private val tvGps: TextView = activity.findViewById(R.id.tvCameraGps)
    private val tvNetwork: TextView = activity.findViewById(R.id.tvCameraNetwork)
    private val btnShutter: View = activity.findViewById(R.id.btnShutter)
    private val btnFlash: ImageView = activity.findViewById(R.id.btnCameraFlash)
    private val btnLast: ImageView = activity.findViewById(R.id.btnLastPhoto)
    private val btnWide: TextView = activity.findViewById(R.id.btnZoomWide)
    private val zoomButtons: Map<TextView, Float> = mapOf(
        activity.findViewById<TextView>(R.id.btnZoom1) to 1f, activity.findViewById<TextView>(R.id.btnZoom2) to 2f,
        activity.findViewById<TextView>(R.id.btnZoom4) to 4f, activity.findViewById<TextView>(R.id.btnZoom10) to 10f
    )
    private val camera = PhotoCamera(activity, activity.findViewById(R.id.cameraPreview))
    private var lastPhoto: Pair<Uri, String>? = null
    private var statusBarColor = 0
    private var photoRotation = Surface.ROTATION_0

    val isOpen get() = page.visibility == View.VISIBLE

    private val closeOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = close()
    }

    // The page stays upright, so the phone's tilt decides which way up the photo is saved.
    private val tiltListener = object : OrientationEventListener(activity) {
        override fun onOrientationChanged(degrees: Int) {
            photoRotation = when (degrees) {
                ORIENTATION_UNKNOWN -> return
                in 45 until 135 -> Surface.ROTATION_270
                in 135 until 225 -> Surface.ROTATION_180
                in 225 until 315 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
        }
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity, closeOnBack)
        activity.findViewById<View>(R.id.btnCameraClose).setOnClickListener { close() }
        activity.findViewById<View>(R.id.btnCameraGrid).setOnClickListener {
            viewfinder.showGrid = !viewfinder.showGrid
            it.alpha = if (viewfinder.showGrid) 1f else DIMMED
        }
        btnFlash.setOnClickListener {
            camera.flash = !camera.flash
            showFlash()
        }
        activity.findViewById<View>(R.id.btnFlipCamera).setOnClickListener {
            camera.front = !camera.front
            start()
        }
        btnShutter.setOnClickListener { takePhoto() }
        btnWide.setOnClickListener {
            if (camera.minZoom < 1f) zoom(btnWide, camera.minZoom)
            else toast("This phone doesn't let other apps use the ultra-wide lens")
        }
        zoomButtons.forEach { (button, ratio) -> button.setOnClickListener { zoom(button, ratio) } }
        btnLast.clipToOutline = true
        btnLast.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
        btnLast.setOnClickListener {
            lastPhoto?.let { (uri, fixes) ->
                close()
                onShowPhoto(uri, fixes)
            }
        }
    }

    fun open() {
        if (isOpen) return
        page.visibility = View.VISIBLE
        hiddenBars.forEach { it.visibility = View.GONE }
        statusBarColor = activity.window.statusBarColor
        activity.window.statusBarColor = Color.BLACK
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        closeOnBack.isEnabled = true
        tiltListener.enable()
        updateFixes()
        start()
    }

    fun close() {
        if (!isOpen) return
        camera.close()
        tiltListener.disable()
        closeOnBack.isEnabled = false
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity.window.statusBarColor = statusBarColor
        hiddenBars.forEach { it.visibility = View.VISIBLE }
        page.visibility = View.GONE
    }

    fun updateFixes() {
        val gps = gps()
        val network = network()
        val ready = gps != null && gps.accuracy <= 10 && ageSeconds(gps) <= 3
        tvGps.text = "GPS  ${shortFix(gps)}"
        tvGps.setTextColor(Color.parseColor(if (ready) "#66BB6A" else "#FFB74D"))
        tvNetwork.text = "Network  ${shortFix(network)}" +
                if (gps != null && network != null) String.format(Locale.US, "  (%.0f m apart)", gps.distanceTo(network)) else ""
    }

    private fun start() {
        btnShutter.isEnabled = false
        camera.open(onReady = {
            btnShutter.isEnabled = true
            btnWide.alpha = if (camera.minZoom < 1f) 1f else DIMMED
            zoomButtons.forEach { (button, ratio) -> button.alpha = if (ratio <= camera.maxZoom) 1f else DIMMED }
            showFlash()
            zoom(zoomButtons.keys.first(), 1f)
        }, onError = {
            Log.e(MainActivity.TAG, "Failed to open the camera", it)
            toast("Could not open the camera: ${it.message}")
            if (camera.front) {
                camera.front = false
                start()
            } else close()
        })
    }

    private fun showFlash() {
        btnFlash.setImageResource(if (camera.flash) R.drawable.ic_cam_flash_on else R.drawable.ic_cam_flash_off)
        btnFlash.alpha = if (camera.hasFlash) 1f else DIMMED
        btnFlash.isEnabled = camera.hasFlash
    }

    private fun zoom(button: TextView, ratio: Float) {
        if (!camera.zoomTo(ratio)) {
            toast(String.format(Locale.US, "This phone lets other apps zoom up to %.1fx only", camera.maxZoom))
            return
        }
        (zoomButtons.keys + btnWide).forEach { it.isSelected = it === button }
    }

    private fun takePhoto() {
        val gps = gps()?.let { Location(it) }
        val network = network()?.let { Location(it) }
        val fixes = describeFixes(gps, network)
        // Prefer a live GPS fix; otherwise whatever is newest.
        val saved = gps?.takeIf { ageSeconds(it) <= 10 }
            ?: listOfNotNull(gps, network).maxByOrNull { it.elapsedRealtimeNanos }
        btnShutter.isEnabled = false
        camera.takePhoto(saved, photoRotation, onSaved = { uri ->
            btnShutter.isEnabled = true
            lastPhoto = uri to fixes
            btnLast.setImageBitmap(thumbnail(uri))
            onPhoto(uri, fixes)
            toast("Saved. Tap the small picture to see its position")
        }, onError = {
            btnShutter.isEnabled = true
            Log.e(MainActivity.TAG, "Failed to take a photo", it)
            toast("Could not take the photo: ${it.message}")
        })
    }

    private fun thumbnail(uri: Uri): Bitmap? = try {
        val resolver = activity.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / 200) }
        val degrees = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let {
            Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        }
    } catch (e: Exception) {
        Log.w(MainActivity.TAG, "No thumbnail", e)
        null
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    private fun ageSeconds(location: Location) =
        (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1e9

    private fun shortFix(location: Location?) = if (location == null) "none yet" else
        String.format(Locale.US, "±%.0f m, %.1f s ago", location.accuracy, ageSeconds(location))

    private fun describeFixes(gps: Location?, network: Location?): String {
        fun line(label: String, location: Location?) = if (location == null) "$label none yet" else String.format(
            Locale.US, "%s %.6f,%.6f ±%.0fm %.1fs ago",
            label, location.latitude, location.longitude, location.accuracy, ageSeconds(location)
        )
        val lines = mutableListOf(line("GPS:    ", gps), line("Network:", network))
        if (gps != null && network != null) lines += String.format(Locale.US, "Apart:   %.0f m", gps.distanceTo(network))
        return lines.joinToString("\n")
    }

    private companion object {
        const val DIMMED = 0.35f
    }
}

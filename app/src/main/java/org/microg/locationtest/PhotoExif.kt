package org.microg.locationtest

import android.content.ContentResolver
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The location-related EXIF tags of one photo, exactly as stored in the file. */
class PhotoExif private constructor(
    val latitude: Double?,
    val longitude: Double?,
    private val camera: String?,
    private val processingMethod: String?,
    private val horizontalError: Double?,
    private val dop: Double?,
    private val takenRaw: String?,
    private val takenOffset: String?,
    private val takenAt: Date?,
    private val gpsRaw: String?,
    private val gpsAt: Date?
) {
    val hasLocation get() = latitude != null && longitude != null

    val osmUrl: String?
        get() = if (!hasLocation) null else String.format(
            Locale.US, "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=18/%.6f/%.6f",
            latitude, longitude, latitude, longitude
        )

    fun report(fileName: String): String = buildString {
        appendLine("File:      $fileName")
        appendLine("Camera:    ${camera ?: "-"}")
        appendLine(
            if (hasLocation) String.format(Locale.US, "Position:  %.6f, %.6f", latitude, longitude)
            else "Position:  none (not recorded, or removed when the photo was sent)"
        )
        appendLine("Method:    ${processingMethod ?: "- (not recorded)"}")
        appendLine("Error:     ${horizontalError?.let { "$it m" } ?: "- (not recorded)"}")
        appendLine("DOP:       ${dop ?: "-"}")
        appendLine("Taken:     ${takenRaw ?: "-"} ${takenOffset ?: "(no time zone, using this phone's)"}")
        appendLine("GPS time:  ${gpsRaw?.let { "$it UTC" } ?: "- (not recorded)"}")
        append("Fix age:   ${fixAge()}")
    }

    private fun fixAge(): String {
        if (takenAt == null || gpsAt == null) return "unknown"
        val seconds = (takenAt.time - gpsAt.time) / 1000
        return if (seconds >= 0) "$seconds s before the photo" else "${-seconds} s after the photo"
    }

    companion object {
        fun read(resolver: ContentResolver, uri: Uri): PhotoExif {
            val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) }
                ?: throw java.io.IOException("Cannot open $uri")
            val latLong = exif.latLong
            val taken = exif.text(ExifInterface.TAG_DATETIME_ORIGINAL)
            val offset = exif.text(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
            val gpsDate = exif.text(ExifInterface.TAG_GPS_DATESTAMP)
            val gpsTime = exif.text(ExifInterface.TAG_GPS_TIMESTAMP)
            val gps = if (gpsDate != null && gpsTime != null) "$gpsDate $gpsTime" else null
            return PhotoExif(
                latitude = latLong?.get(0),
                longitude = latLong?.get(1),
                camera = cameraName(exif.text(ExifInterface.TAG_MAKE), exif.text(ExifInterface.TAG_MODEL)),
                processingMethod = exif.text(ExifInterface.TAG_GPS_PROCESSING_METHOD),
                horizontalError = exif.number(ExifInterface.TAG_GPS_H_POSITIONING_ERROR),
                dop = exif.number(ExifInterface.TAG_GPS_DOP),
                takenRaw = taken,
                takenOffset = offset,
                takenAt = parse(taken, offset?.let { TimeZone.getTimeZone("GMT$it") } ?: TimeZone.getDefault()),
                gpsRaw = gps,
                gpsAt = parse(gps, TimeZone.getTimeZone("UTC"))
            )
        }

        /** Some phones repeat the maker in the model name, e.g. "HUAWEI" + "HUAWEI Mate X6". */
        private fun cameraName(make: String?, model: String?) = when {
            make == null -> model
            model == null -> make
            model.startsWith(make, ignoreCase = true) -> model
            else -> "$make $model"
        }

        private fun ExifInterface.text(tag: String) =
            getAttribute(tag)?.trim { it <= ' ' }?.ifEmpty { null }

        private fun ExifInterface.number(tag: String) =
            if (getAttribute(tag) == null) null else getAttributeDouble(tag, Double.NaN).takeUnless { it.isNaN() }

        private fun parse(value: String?, zone: TimeZone): Date? {
            value ?: return null
            return try {
                SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { timeZone = zone }.parse(value)
            } catch (e: ParseException) {
                null
            }
        }
    }
}

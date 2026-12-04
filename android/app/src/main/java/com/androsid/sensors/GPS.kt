package com.androsid.sensors

import android.Manifest
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.util.Log
import com.androsid.bridge.header
import com.androsid.bridge.obj
import java.io.File

class GPS(
    context: Context,
    socket: File,
    private val handler: Handler,
) : Sensor<Location>(context, socket, "sensor_msgs/msg/NavSatFix") {

    companion object {
        private const val LOCATION_PERIOD_MS = 1000L

        private const val STATUS_FIX = 0
        private const val SERVICE_UNKNOWN = 0
        private const val SERVICE_GPS = 1
        private const val COVARIANCE_TYPE_APPROXIMATED = 1
    }

    override val permission = Manifest.permission.ACCESS_FINE_LOCATION

    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var loggedFirstFix = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) = emit(loc)

        @Deprecated("required by LocationListener on API < 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onStart() {
        // FUSED blends GNSS with Wi-Fi and cell trilateration for coarse estimation
        val provider = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            locationManager.allProviders.contains(LocationManager.FUSED_PROVIDER)
        ) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER

        try {
            locationManager.requestLocationUpdates(provider, LOCATION_PERIOD_MS, 0f, listener, handler.looper)
            Log.i(tag, "location updates requested from '$provider'")
        } catch (e: Exception) {
            Log.e(tag, "could not start location updates", e)
        }
    }

    override fun onStop() {
        locationManager.removeUpdates(listener)
    }

    override fun read(event: Location): ByteArray {
        if (!loggedFirstFix) {
            loggedFirstFix = true
            Log.i(tag, "first fix from '${event.provider}', accuracy ${event.accuracy} m")
        }

        val horizontal = event.accuracy.toDouble().let { it * it }
        val vertical = event.verticalAccuracyMeters.toDouble().let { it * it }
            .takeIf { it != 0.0 } ?: horizontal

        return message(
            obj(
                "header" to header(event.elapsedRealtimeNanos),
                "status" to obj(
                    "status" to STATUS_FIX,
                    "service" to if (event.provider == LocationManager.GPS_PROVIDER) SERVICE_GPS else SERVICE_UNKNOWN,
                ),
                "latitude" to event.latitude,
                "longitude" to event.longitude,
                "altitude" to event.altitude,
                "position_covariance" to doubleArrayOf(
                    horizontal, 0.0, 0.0,
                    0.0, horizontal, 0.0,
                    0.0, 0.0, vertical,
                ),
                "position_covariance_type" to COVARIANCE_TYPE_APPROXIMATED,
            )
        )
    }
}

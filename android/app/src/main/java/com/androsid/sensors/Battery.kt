package com.androsid.sensors

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.SystemClock
import com.androsid.bridge.header
import com.androsid.bridge.obj
import java.io.File

class Battery(
    context: Context,
    socket: File,
    private val handler: Handler,
) : Sensor<Intent>(context, socket, "sensor_msgs/msg/BatteryState") {

    companion object {
        private const val POWER_SUPPLY_STATUS_UNKNOWN = 0
        private const val POWER_SUPPLY_STATUS_CHARGING = 1
        private const val POWER_SUPPLY_STATUS_DISCHARGING = 2
        private const val POWER_SUPPLY_STATUS_NOT_CHARGING = 3
        private const val POWER_SUPPLY_STATUS_FULL = 4

        private const val POWER_SUPPLY_HEALTH_UNKNOWN = 0
        private const val POWER_SUPPLY_HEALTH_GOOD = 1
        private const val POWER_SUPPLY_HEALTH_OVERHEAT = 2
        private const val POWER_SUPPLY_HEALTH_DEAD = 3
        private const val POWER_SUPPLY_HEALTH_OVERVOLTAGE = 4
        private const val POWER_SUPPLY_HEALTH_UNSPEC_FAILURE = 5
        private const val POWER_SUPPLY_HEALTH_COLD = 6

        private const val POWER_SUPPLY_TECHNOLOGY_UNKNOWN = 0
        private const val POWER_SUPPLY_TECHNOLOGY_NIMH = 1
        private const val POWER_SUPPLY_TECHNOLOGY_LION = 2
        private const val POWER_SUPPLY_TECHNOLOGY_LIPO = 3
        private const val POWER_SUPPLY_TECHNOLOGY_LIFE = 4
        private const val POWER_SUPPLY_TECHNOLOGY_NICD = 5
        private const val POWER_SUPPLY_TECHNOLOGY_LIMN = 6
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = emit(intent)
    }

    override fun onStart() {
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, handler)
    }

    override fun onStop() {
        context.unregisterReceiver(receiver)
    }

    override fun read(event: Intent): ByteArray {
        val level = event.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = event.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percentage = if (level >= 0 && scale > 0) level / scale.toFloat() else Float.NaN

        val voltageMv = event.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val voltage = if (voltageMv != -1) voltageMv * 1e-3f else Float.NaN

        val tempTenths = event.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val temperature = if (tempTenths != -1) tempTenths * 1e-1f else Float.NaN

        val status = when (event.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> POWER_SUPPLY_STATUS_CHARGING
            BatteryManager.BATTERY_STATUS_DISCHARGING -> POWER_SUPPLY_STATUS_DISCHARGING
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> POWER_SUPPLY_STATUS_NOT_CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> POWER_SUPPLY_STATUS_FULL
            else -> POWER_SUPPLY_STATUS_UNKNOWN
        }

        val health = when (event.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> POWER_SUPPLY_HEALTH_GOOD
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> POWER_SUPPLY_HEALTH_OVERHEAT
            BatteryManager.BATTERY_HEALTH_DEAD -> POWER_SUPPLY_HEALTH_DEAD
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> POWER_SUPPLY_HEALTH_OVERVOLTAGE
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> POWER_SUPPLY_HEALTH_UNSPEC_FAILURE
            BatteryManager.BATTERY_HEALTH_COLD -> POWER_SUPPLY_HEALTH_COLD
            else -> POWER_SUPPLY_HEALTH_UNKNOWN
        }

        val technology = when (event.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.lowercase()) {
            "nimh" -> POWER_SUPPLY_TECHNOLOGY_NIMH
            "li-ion" -> POWER_SUPPLY_TECHNOLOGY_LION
            "li-poly" -> POWER_SUPPLY_TECHNOLOGY_LIPO
            "life" -> POWER_SUPPLY_TECHNOLOGY_LIFE
            "nicd" -> POWER_SUPPLY_TECHNOLOGY_NICD
            "limn" -> POWER_SUPPLY_TECHNOLOGY_LIMN
            else -> POWER_SUPPLY_TECHNOLOGY_UNKNOWN
        }

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

        val currentUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        val current = if (currentUa != Int.MIN_VALUE && currentUa != 0) currentUa * 1e-6f else Float.NaN

        return message(
            obj(
                "header" to header(SystemClock.elapsedRealtimeNanos()),
                "voltage" to voltage,
                "temperature" to temperature,
                "current" to current,
                "charge" to Float.NaN,
                "capacity" to Float.NaN,
                "design_capacity" to Float.NaN,
                "percentage" to percentage,
                "power_supply_status" to status,
                "power_supply_health" to health,
                "power_supply_technology" to technology,
                "present" to event.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true),
                "cell_voltage" to FloatArray(0),
                "cell_temperature" to FloatArray(0),
                "location" to "",
                "serial_number" to "",
            )
        )
    }
}

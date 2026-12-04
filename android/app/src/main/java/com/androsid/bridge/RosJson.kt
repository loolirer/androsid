package com.androsid.bridge

import android.os.SystemClock
import android.util.Base64

// Floats go through toString() so NaN/Infinity survive; org.json rejects them
@JvmInline
value class Json(val text: String) {
    fun line(): ByteArray = (text + "\n").toByteArray(Charsets.UTF_8)
}

private val bootToEpochNanos: Long =
    System.currentTimeMillis() * 1_000_000L - SystemClock.elapsedRealtimeNanos()

fun obj(vararg fields: Pair<String, Any>): Json = Json(buildString {
    append('{')
    fields.forEachIndexed { i, (key, value) ->
        if (i > 0) append(',')
        appendString(key)
        append(':')
        appendValue(value)
    }
    append('}')
})

fun header(elapsedRealtimeNanos: Long): Json {
    val epochNanos = elapsedRealtimeNanos + bootToEpochNanos
    return obj(
        "stamp" to obj(
            "sec" to (epochNanos / 1_000_000_000L).toInt(),
            "nanosec" to (epochNanos % 1_000_000_000L).toInt(),
        ),
        "frame_id" to "",
    )
}

fun vector3(x: Number, y: Number, z: Number): Json = obj("x" to x, "y" to y, "z" to z)

fun quaternion(x: Number, y: Number, z: Number, w: Number): Json =
    obj("x" to x, "y" to y, "z" to z, "w" to w)

// Android device frame to ROS REP-103 FLU (landscape orientation)
fun flu(values: FloatArray, scale: Float = 1f): Json =
    vector3(-values[2] * scale, values[1] * scale, values[0] * scale)

fun diagonal(variance: Double): DoubleArray =
    doubleArrayOf(variance, 0.0, 0.0, 0.0, variance, 0.0, 0.0, 0.0, variance)

private fun StringBuilder.appendValue(value: Any) {
    when (value) {
        is Json -> append(value.text)
        is String -> appendString(value)
        is Boolean, is Number -> append(value.toString())
        is ByteArray -> append('"').append(Base64.encodeToString(value, Base64.NO_WRAP)).append('"')
        is DoubleArray -> appendArray(value.asList())
        is FloatArray -> appendArray(value.asList())
        is List<*> -> appendArray(value)
        else -> throw IllegalArgumentException("unsupported JSON value: ${value::class}")
    }
}

private fun StringBuilder.appendArray(values: List<*>) {
    append('[')
    values.forEachIndexed { i, v ->
        if (i > 0) append(',')
        appendValue(requireNotNull(v))
    }
    append(']')
}

private fun StringBuilder.appendString(s: String) {
    append('"')
    for (c in s) {
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }
    append('"')
}

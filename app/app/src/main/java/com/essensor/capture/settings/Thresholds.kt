package com.essensor.capture.settings

fun isOutOfRange(value: Double, min: Int, max: Int, reliable: Boolean): Boolean =
    reliable && (value < min || value > max)

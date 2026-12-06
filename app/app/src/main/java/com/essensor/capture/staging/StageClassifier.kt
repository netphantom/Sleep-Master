package com.essensor.capture.staging

/**
 * The sleep stage model behind an interface, so the sequence building and the
 * engine are tested on the JVM without LiteRT.
 */
interface StageClassifier : AutoCloseable {
    /**
     * One normalized input vector per epoch of a session, in time order ->
     * one 4-probability vector per epoch (WAKE, LIGHT, DEEP, REM). The
     * recurrent state starts from zero on every call: a call is a whole
     * session.
     */
    fun classify(inputs: List<FloatArray>): List<FloatArray>
}

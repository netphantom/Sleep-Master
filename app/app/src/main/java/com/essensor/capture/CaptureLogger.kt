package com.essensor.capture

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaptureLogger(context: Context) {
    private val file: File
    private val writer: OutputStreamWriter

    init {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        file = File(dir, "es_sensor_capture_$name.csv")
        writer = OutputStreamWriter(FileOutputStream(file))
    }

    fun logFrame(timestampMs: Long, data: ByteArray) {
        val hex = StringBuilder(data.size * 2)
        for (b in data) hex.append(String.format(Locale.US, "%02x", b))
        writer.write("$timestampMs,$hex\n")
        writer.flush()
    }

    fun logEvent(name: String, detail: String = "") {
        writer.write("#EVENT,${System.currentTimeMillis()},$name,$detail\n")
        writer.flush()
    }

    fun path(): String = file.absolutePath

    fun close() {
        writer.close()
    }
}

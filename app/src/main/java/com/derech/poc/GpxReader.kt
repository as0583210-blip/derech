package com.derech.poc

import com.derech.poc.logic.Gpx
import com.derech.poc.logic.Sample
import java.io.InputStream

/** קורא קובץ GPX של נסיעה. (הקריאה עצמה ב-logic/Gpx.kt, כדי שתיבדק גם על המחשב.) */
object GpxReader {
    fun read(input: InputStream, startAtMs: Long): List<Sample> =
        Gpx.parse(input.bufferedReader().use { it.readText() }).samplesFrom(startAtMs)
}

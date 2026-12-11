package com.dwip.flux

import com.dwip.flux.data.optTolerantDouble
import com.dwip.flux.data.optTolerantInt
import com.dwip.flux.data.optTolerantLong
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the shared tolerant-number helpers in data/Util.kt: Android org.json's
 * optInt/optLong/optDouble do NOT coerce numeric strings (desktop test json does,
 * which masked on-device parser bugs), so these read fields via the tolerant helpers.
 */
class TolerantNumbersTest {

    @Test
    fun `numeric strings parse for int long and double`() {
        val obj = JSONObject("""{"runtime":"148","rating":"9","season":"0","progress":"42.5"}""")
        assertEquals(148, obj.optTolerantInt("runtime"))
        assertEquals(148L, obj.optTolerantLong("runtime"))
        assertEquals(9.0, obj.optTolerantDouble("rating"), 0.0)
        assertEquals(42.5, obj.optTolerantDouble("progress"), 0.0)
        // "0" is a real parsed value, not the default (1).
        assertEquals(0, obj.optTolerantInt("season", 1))
        assertEquals(0L, obj.optTolerantLong("season", 1L))
        assertEquals(0.0, obj.optTolerantDouble("season", 1.0), 0.0)
    }

    @Test
    fun `numeric strings are trimmed`() {
        val obj = JSONObject("""{"runtime":" 148 ","rating":" 8.7 "}""")
        assertEquals(148, obj.optTolerantInt("runtime"))
        assertEquals(8.7, obj.optTolerantDouble("rating"), 0.0)
    }

    @Test
    fun `genuine JSON numbers are unchanged`() {
        val obj = JSONObject("""{"runtime":148,"rating":8.7,"plays":3,"bytes":10737418240,"progress":42}""")
        assertEquals(148, obj.optTolerantInt("runtime"))
        assertEquals(148L, obj.optTolerantLong("runtime"))
        assertEquals(8.7, obj.optTolerantDouble("rating"), 0.0)
        assertEquals(3, obj.optTolerantInt("plays", 1))
        assertEquals(10_737_418_240L, obj.optTolerantLong("bytes"))
        assertEquals(42.0, obj.optTolerantDouble("progress"), 0.0)
    }

    @Test
    fun `decimal strings and numbers truncate toward zero for long and int`() {
        val fromString = JSONObject("""{"runtime":"148.9","neg":"-148.9"}""")
        assertEquals(148L, fromString.optTolerantLong("runtime"))
        assertEquals(148, fromString.optTolerantInt("runtime"))
        assertEquals(-148L, fromString.optTolerantLong("neg"))

        val fromNumber = JSONObject("""{"runtime":148.9}""")
        assertEquals(148L, fromNumber.optTolerantLong("runtime"))
        assertEquals(148, fromNumber.optTolerantInt("runtime"))
    }

    @Test
    fun `negative numeric strings parse`() {
        val obj = JSONObject("""{"offset":"-5","rating":"-1.5"}""")
        assertEquals(-5, obj.optTolerantInt("offset"))
        assertEquals(-5L, obj.optTolerantLong("offset"))
        assertEquals(-1.5, obj.optTolerantDouble("rating"), 0.0)
    }

    @Test
    fun `missing null and garbage fall back to defaults`() {
        val obj = JSONObject(
            """{"nullVal":null,"word":"abc","blank":"","spaces":"  ","bool":true,"obj":{},"arr":[],"partial":"12x"}""",
        )
        // Missing keys: built-in and explicit defaults.
        assertEquals(0, obj.optTolerantInt("missing"))
        assertEquals(0L, obj.optTolerantLong("missing"))
        assertEquals(0.0, obj.optTolerantDouble("missing"), 0.0)
        assertEquals(7, obj.optTolerantInt("missing", 7))
        assertEquals(7L, obj.optTolerantLong("missing", 7L))
        assertEquals(7.5, obj.optTolerantDouble("missing", 7.5), 0.0)

        for (key in listOf("nullVal", "word", "blank", "spaces", "bool", "obj", "arr", "partial")) {
            assertEquals("$key int", 7, obj.optTolerantInt(key, 7))
            assertEquals("$key long", 7L, obj.optTolerantLong(key, 7L))
            assertEquals("$key double", 7.5, obj.optTolerantDouble(key, 7.5), 0.0)
        }
    }

    @Test
    fun `out-of-range values clamp to Int range`() {
        val obj = JSONObject("""{"big":"9999999999","small":"-9999999999","bigNum":9999999999,"smallNum":-9999999999}""")
        assertEquals(Int.MAX_VALUE, obj.optTolerantInt("big"))
        assertEquals(Int.MIN_VALUE, obj.optTolerantInt("small"))
        assertEquals(Int.MAX_VALUE, obj.optTolerantInt("bigNum"))
        assertEquals(Int.MIN_VALUE, obj.optTolerantInt("smallNum"))
        // Long reads are not clamped.
        assertEquals(9_999_999_999L, obj.optTolerantLong("big"))
        assertEquals(-9_999_999_999L, obj.optTolerantLong("small"))
    }
}

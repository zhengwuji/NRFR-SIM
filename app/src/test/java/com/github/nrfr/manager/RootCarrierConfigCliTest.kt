package com.github.nrfr.manager

import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RootCarrierConfigCliTest {

    @Test
    fun jsonRoundTripPreservesAllTypedEntries() {
        val entries = listOf(
            ConfigEntry("b", ConfigValueType.BOOLEAN, "true"),
            ConfigEntry("i", ConfigValueType.INT, "-7"),
            ConfigEntry("l", ConfigValueType.LONG, "9000000000"),
            ConfigEntry("d", ConfigValueType.DOUBLE, "1.25"),
            ConfigEntry("s", ConfigValueType.STRING, "hello"),
            ConfigEntry("sa", ConfigValueType.STRING_ARRAY, "[\"alpha,beta\",\"gamma\"]"),
            ConfigEntry("ia", ConfigValueType.INT_ARRAY, "[1,2,3]"),
            ConfigEntry("la", ConfigValueType.LONG_ARRAY, "[1,9000000000]"),
            ConfigEntry("da", ConfigValueType.DOUBLE_ARRAY, "[1.5,2.5]"),
            ConfigEntry("nested", ConfigValueType.PERSISTABLE_BUNDLE, "[{\"key\":\"inner\",\"type\":\"INT\",\"value\":\"7\"}]")
        )

        val restored = RootCarrierConfigCli.jsonToEntries(
            RootCarrierConfigCli.entriesToJson(entries)
        )

        assertEquals(entries, restored)
    }

    @Test
    fun putEntryIntoMapKeepsPrimitiveAndArrayTypes() {
        val map = mutableMapOf<String, Any?>()
        val entries = listOf(
            ConfigEntry("bool", ConfigValueType.BOOLEAN, "1"),
            ConfigEntry("int", ConfigValueType.INT, "42"),
            ConfigEntry("long", ConfigValueType.LONG, "9000000000"),
            ConfigEntry("double", ConfigValueType.DOUBLE, "2.75"),
            ConfigEntry("string", ConfigValueType.STRING, "value"),
            ConfigEntry("strings", ConfigValueType.STRING_ARRAY, "[\"a,b\",\"c\"]"),
            ConfigEntry("ints", ConfigValueType.INT_ARRAY, "[1,2]"),
            ConfigEntry("longs", ConfigValueType.LONG_ARRAY, "[3,9000000000]"),
            ConfigEntry("doubles", ConfigValueType.DOUBLE_ARRAY, "[0.5,1.5]"),
            ConfigEntry(
                "nested",
                ConfigValueType.PERSISTABLE_BUNDLE,
                "[{\"key\":\"inner\",\"type\":\"LONG\",\"value\":\"99\"}]"
            )
        )
        entries.forEach { RootCarrierConfigCli.putEntryIntoMap(map, it) }

        assertEquals(true, map["bool"])
        assertEquals(42, map["int"])
        assertEquals(9_000_000_000L, map["long"])
        assertEquals(2.75, map["double"])
        assertEquals("value", map["string"])
        assertArrayEquals(arrayOf("a,b", "c"), map["strings"] as Array<*>)
        assertArrayEquals(intArrayOf(1, 2), map["ints"] as IntArray)
        assertArrayEquals(longArrayOf(3L, 9_000_000_000L), map["longs"] as LongArray)
        assertArrayEquals(doubleArrayOf(0.5, 1.5), map["doubles"] as DoubleArray, 0.0)
        val nested = map["nested"] as List<*>
        assertEquals(1, nested.size)
        assertEquals(ConfigEntry("inner", ConfigValueType.LONG, "99"), nested[0])
    }

    @Test
    fun stringArrayContainingCommasIsNotSplit() {
        assertArrayEquals(
            arrayOf("a,b", "c,d"),
            RootCarrierConfigCli.parseStringArray("[\"a,b\",\"c,d\"]")
        )
        val map = mutableMapOf<String, Any?>()
        RootCarrierConfigCli.putEntryIntoMap(
            map,
            ConfigEntry("with_commas", ConfigValueType.STRING_ARRAY, "[\"a,b\",\"c\"]")
        )
        assertArrayEquals(arrayOf("a,b", "c"), map["with_commas"] as Array<*>)

        // 旧版逗号分隔格式仍可读取。
        assertArrayEquals(arrayOf("legacy", "value"), RootCarrierConfigCli.parseStringArray("legacy, value"))
    }

    @Test
    fun unsupportedOrMalformedTypesFailSafely() {
        val unsupported = assertThrows(IllegalArgumentException::class.java) {
            RootCarrierConfigCli.putEntryIntoMap(
                mutableMapOf(),
                ConfigEntry("weird", ConfigValueType.UNSUPPORTED, "android.os.Parcel")
            )
        }
        assertTrue(unsupported.message.orEmpty().contains("Unsupported"))

        assertThrows(IllegalArgumentException::class.java) {
            RootCarrierConfigCli.putEntryIntoMap(
                mutableMapOf(),
                ConfigEntry("bad_int", ConfigValueType.INT, "not-a-number")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootCarrierConfigCli.putEntryIntoMap(
                mutableMapOf(),
                ConfigEntry("bad_nested", ConfigValueType.PERSISTABLE_BUNDLE, "{not-an-array")
            )
        }
    }

    @Test
    fun splitApkClasspathIncludesUniqueSourceDirs() {
        assertEquals(
            "/data/app/base.apk:/data/app/split_config.apk",
            RootCarrierConfigCli.classpathFor(
                "/data/app/base.apk",
                arrayOf("/data/app/split_config.apk", "/data/app/base.apk", " ")
            )
        )
        assertEquals("/data/app/base.apk", RootCarrierConfigCli.classpathFor("/data/app/base.apk", null))
        assertNotNull(RootCarrierConfigCli.entriesToJson(emptyList()))
    }
}

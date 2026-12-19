package com.github.nrfr.manager

import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarrierConfigDiffTest {

    @Test
    fun diffReportsAddedModifiedAndRemovedInKeyOrder() {
        val baseline = listOf(
            ConfigEntry("a_modified_value", ConfigValueType.STRING, "old"),
            ConfigEntry("b_removed", ConfigValueType.BOOLEAN, "true"),
            ConfigEntry("c_same", ConfigValueType.INT, "5"),
            ConfigEntry("d_modified_type", ConfigValueType.INT, "7")
        )
        val current = listOf(
            ConfigEntry("a_modified_value", ConfigValueType.STRING, "new"),
            ConfigEntry("c_same", ConfigValueType.INT, "5"),
            ConfigEntry("d_modified_type", ConfigValueType.LONG, "7"),
            ConfigEntry("e_added", ConfigValueType.BOOLEAN, "false")
        )

        val diff = CarrierConfigDiff.diff(baseline, current)

        assertEquals(
            listOf(
                ConfigDiffKind.MODIFIED,
                ConfigDiffKind.REMOVED,
                ConfigDiffKind.MODIFIED,
                ConfigDiffKind.ADDED
            ),
            diff.map { it.kind }
        )
        assertEquals(
            listOf("a_modified_value", "b_removed", "d_modified_type", "e_added"),
            diff.map { it.key }
        )

        val added = diff.first { it.kind == ConfigDiffKind.ADDED }
        assertEquals("e_added", added.key)
        assertEquals(null, added.baseline)
        assertEquals("false", added.current?.value)

        val removed = diff.first { it.kind == ConfigDiffKind.REMOVED }
        assertEquals("b_removed", removed.key)
        assertEquals("true", removed.baseline?.value)
        assertEquals(null, removed.current)

        val valueChanged = diff.first { it.key == "a_modified_value" }
        assertEquals("old", valueChanged.baseline?.value)
        assertEquals("new", valueChanged.current?.value)

        val typeChanged = diff.first { it.key == "d_modified_type" }
        assertEquals(ConfigValueType.INT, typeChanged.baseline?.type)
        assertEquals(ConfigValueType.LONG, typeChanged.current?.type)
    }

    @Test
    fun identicalConfigsHaveNoDiff() {
        val entries = listOf(
            ConfigEntry("a", ConfigValueType.STRING, "x"),
            ConfigEntry("b", ConfigValueType.STRING_ARRAY, "[\"1\",\"2\"]")
        )

        assertTrue(CarrierConfigDiff.diff(entries, entries.toList()).isEmpty())
        assertTrue(CarrierConfigDiff.diff(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun mapOverloadMatchesListOverloadAndMergeOverridesBaseline() {
        val baseline = listOf(
            ConfigEntry("a", ConfigValueType.STRING, "base-a"),
            ConfigEntry("b", ConfigValueType.STRING, "base-b")
        )
        val overrides = listOf(
            ConfigEntry("b", ConfigValueType.STRING, "override-b"),
            ConfigEntry("c", ConfigValueType.STRING, "override-c")
        )

        val merged = CarrierConfigDiff.mergeWithBaseline(baseline, overrides)

        assertEquals(listOf("a", "b", "c"), merged.map { it.key })
        assertEquals("base-a", merged[0].value)
        assertEquals("override-b", merged[1].value)
        assertEquals("override-c", merged[2].value)

        val diff = CarrierConfigDiff.diff(
            baseline.associateBy { it.key },
            overrides.associateBy { it.key }
        )
        assertEquals(listOf("a", "b", "c"), diff.map { it.key })
        assertEquals(
            listOf(ConfigDiffKind.REMOVED, ConfigDiffKind.MODIFIED, ConfigDiffKind.ADDED),
            diff.map { it.kind }
        )
    }
}

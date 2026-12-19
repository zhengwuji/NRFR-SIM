package com.github.nrfr.data

import com.github.nrfr.model.CarrierProfile
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProfileStoreTest {

    @Test
    fun generatedProfileIdsAreUnique() {
        val ids = (1..2_000).map { ProfileStore.generateProfileId() }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.startsWith("profile_") })
    }

    @Test
    fun batchImportWithoutIdsNeverCollides() {
        val array = JSONArray()
        repeat(40) { i ->
            array.put(
                JSONObject()
                    .put("name", "profile-$i")
                    .put("countryCode", "jp")
                    .put("customEntries", JSONArray().put(
                        ConfigEntry("carrier_volte_available_bool", ConfigValueType.BOOLEAN, "true").toJson()
                    ))
            )
        }

        val parsed = ProfileStore.parseImportedProfiles(array.toString())

        assertEquals(40, parsed.size)
        assertEquals(40, parsed.map { it.id }.toSet().size)
        assertTrue(parsed.all { it.id.isNotBlank() })
        assertTrue(parsed.all { it.mergeExisting })
    }

    @Test
    fun importRegeneratesOnlyMissingOrDuplicateIds() {
        val payload = JSONArray()
            .put(JSONObject().put("id", "keep-me").put("name", "first"))
            .put(JSONObject().put("id", "keep-me").put("name", "second"))
            .put(JSONObject().put("id", "").put("name", "third"))

        val parsed = ProfileStore.parseImportedProfiles(payload.toString())

        assertEquals(3, parsed.size)
        assertEquals("keep-me", parsed[0].id)
        assertNotEquals("keep-me", parsed[1].id)
        assertEquals("second", parsed[1].name)
        assertTrue(parsed[2].id.isNotBlank())
        assertEquals(3, parsed.map { it.id }.toSet().size)
    }

    @Test
    fun jsonRoundTripKeepsMergeExistingAndSupportsLegacyPayloads() {
        val profiles = listOf(
            CarrierProfile(
                id = "p1",
                name = "replace-all",
                countryCode = "JP",
                mergeExisting = false
            ),
            CarrierProfile(
                id = "p2",
                name = "merge-only",
                countryCode = "US",
                featureIds = setOf("volte", "wifi_calling"),
                customEntries = listOf(
                    ConfigEntry("carrier_volte_available_bool", ConfigValueType.BOOLEAN, "true"),
                    ConfigEntry("carrier_volte_tty_supported_bool", ConfigValueType.BOOLEAN, "false")
                ),
                mergeExisting = true
            )
        )

        val exported = ProfileStore.exportToJson(profiles)
        val imported = ProfileStore.parseImportedProfiles(exported)

        assertEquals(profiles, imported)
        assertFalse(imported[0].mergeExisting)
        assertTrue(imported[1].mergeExisting)
        assertEquals(profiles, ProfileStore.parseProfiles(ProfileStore.encodeProfiles(profiles)))

        val legacy = JSONArray()
            .put(JSONObject().put("id", "legacy").put("name", "old").put("countryCode", "jp"))
            .toString()
        val legacyParsed = ProfileStore.parseImportedProfiles(legacy)
        assertEquals(1, legacyParsed.size)
        assertTrue(legacyParsed[0].mergeExisting)
    }

    @Test
    fun mergeProfilesReplacesSameIdAndKeepsAllIncoming() {
        val existing = listOf(CarrierProfile(id = "a", name = "old"))
        val incoming = listOf(
            CarrierProfile(id = "a", name = "new", mergeExisting = false),
            CarrierProfile(id = "b", name = "added")
        )

        val (_, merged) = ProfileStore.mergeProfiles(existing, incoming)

        assertEquals(2, merged.size)
        assertEquals("new", merged.first { it.id == "a" }.name)
        assertEquals(1, merged.count { it.id == "b" })
        assertFalse(merged.first { it.id == "a" }.mergeExisting)
    }

    @Test
    fun emptyImportIsRejected() {
        try {
            ProfileStore.parseImportedProfiles("[]")
            fail("empty profile import should be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().isNotBlank())
        }
    }
}

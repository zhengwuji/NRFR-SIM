package com.github.nrfr.data

import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import com.github.nrfr.model.PersistenceMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverrideStoreTest {

    @Test
    fun serializeAndDeserializeRoundTrip() {
        val original = OverrideStore.StoredOverride(
            countryCode = "jp",
            carrierName = "Rakuten",
            featureIds = linkedSetOf("volte", "wifi_calling", "nr_5g"),
            customEntries = listOf(
                ConfigEntry("carrier_volte_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_volte_tty_supported_bool", ConfigValueType.BOOLEAN, "false"),
                ConfigEntry("carrier_volte_roaming_available_bool", ConfigValueType.BOOLEAN, "true")
            ),
            persistenceMode = PersistenceMode.PERSISTENT,
            profileId = "profile-1",
            mergeExisting = false
        )

        assertEquals(original, OverrideStore.deserialize(OverrideStore.serialize(original)))
    }

    @Test
    fun legacySerializedDataDefaultsMergeExistingToTrue() {
        val legacy = JSONObject()
            .put("countryCode", "us")
            .put("carrierName", "Legacy")
            .put("featureIds", org.json.JSONArray().put("volte"))
            .put("persistenceMode", PersistenceMode.TEMPORARY.name)
            .put("profileId", "")
            .toString()

        val parsed = OverrideStore.deserialize(legacy)

        assertEquals("US".lowercase(), parsed.countryCode.lowercase())
        assertEquals(PersistenceMode.TEMPORARY, parsed.persistenceMode)
        assertTrue(parsed.mergeExisting)
        assertNull(parsed.profileId)
    }

    @Test
    fun corruptJsonFallsBackToEmptyOverride() {
        assertEquals(OverrideStore.StoredOverride(), OverrideStore.deserialize("{not-json"))
        assertEquals(OverrideStore.StoredOverride(), OverrideStore.deserialize(""))
    }

    @Test
    fun iccidKeyIsStableAcrossSlotsAndDoesNotExposeRawIccid() {
        val iccid = "89860012345678901234"
        val keySlot0 = OverrideStore.cardKey(iccid, 0)
        val keySlot1 = OverrideStore.cardKey("  $iccid  ", 1)

        assertEquals(keySlot0, keySlot1)
        assertTrue(keySlot0.startsWith("iccid_"))
        assertFalse(keySlot0.contains(iccid))
        assertTrue(OverrideStore.bindingKey(iccid, 0).startsWith("binding_iccid_"))
        assertEquals(OverrideStore.bindingKey(iccid, 0), OverrideStore.bindingKey(iccid, 1))
        assertNotEquals(keySlot0, OverrideStore.cardKey("89860012345678901235", 0))
        assertNotEquals(OverrideStore.bindingKey(iccid, 0), OverrideStore.bindingKey("89860012345678901235", 0))
    }

    @Test
    fun legacySlotIccidKeysRemainDistinctForMigration() {
        val iccid = "89860012345678901234"
        val current0 = OverrideStore.cardKey(iccid, 0)
        val old0 = OverrideStore.legacyCardKey(iccid, 0)
        val old1 = OverrideStore.legacyCardKey(iccid, 1)

        assertNotEquals(current0, old0)
        assertNotEquals(old0, old1)
        assertTrue(old0.startsWith("iccid_0_"))
        assertEquals("binding_${old0}", OverrideStore.legacyBindingKey(iccid, 0))
    }

    @Test
    fun missingIccidFallsBackToSlotKeys() {
        assertEquals("slot_1", OverrideStore.cardKey("   ", 1))
        assertEquals("binding_slot_1", OverrideStore.bindingKey("", 1))
        assertNull(OverrideStore.legacyBindingKey("", 1))
        assertNotEquals(OverrideStore.cardKey("", 0), OverrideStore.cardKey("", 1))
    }
}

package com.github.nrfr

import com.github.nrfr.data.CarrierFeatureFlags
import com.github.nrfr.data.CountryPresets
import com.github.nrfr.manager.CarrierConfigManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun countryCodeValidationRejectsNonAscii() {
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("JP"))
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("us"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("中国"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("J1"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("JPN"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode(""))
    }

    @Test
    fun countryFlagAndSearchWork() {
        assertEquals("🇯🇵", CountryPresets.countryCodeToFlag("JP"))
        assertEquals("🇺🇸", CountryPresets.countryCodeToFlag("us"))
        assertEquals("🌐", CountryPresets.countryCodeToFlag("12"))
        val jp = CountryPresets.findByCode("jp")
        assertTrue(jp != null && jp.matches("JP") && jp.matches("Japan"))
    }

    @Test
    fun featureFlagsContainExpectedKeys() {
        assertTrue(CarrierFeatureFlags.byId.containsKey(CarrierFeatureFlags.ID_VOLTE))
        assertTrue(CarrierFeatureFlags.byId.containsKey(CarrierFeatureFlags.ID_VOWIFI))
        assertTrue(CarrierFeatureFlags.byId.containsKey(CarrierFeatureFlags.ID_NR_5G))
        assertTrue(CarrierFeatureFlags.byId.containsKey(CarrierFeatureFlags.ID_HIDE_ROAMING))
        assertTrue(CarrierFeatureFlags.scenarios.isNotEmpty())
    }
}

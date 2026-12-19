package com.github.nrfr.manager

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarrierConfigManagerTest {

    @Test
    fun isoCountryCodeBoundaryValues() {
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("US"))
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("us"))
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("Jp"))
        assertTrue(CarrierConfigManager.isValidIsoCountryCode("zz"))

        assertFalse(CarrierConfigManager.isValidIsoCountryCode(null))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode(""))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("U"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("USA"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("U1"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("1U"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode(" U"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("U "))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("中国"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("１２"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("\u0000A"))
        assertFalse(CarrierConfigManager.isValidIsoCountryCode("U\n"))
    }
}

package com.github.nrfr.manager

import com.github.nrfr.model.PersistenceMode
import com.github.nrfr.model.SimCardInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportTest {

    @Test
    fun maskIccidHandlesBlankShortAndNormalValues() {
        assertEquals("-", DiagnosticReport.maskIccid(""))
        assertEquals("-", DiagnosticReport.maskIccid("   "))
        assertEquals("****", DiagnosticReport.maskIccid("1234"))
        assertEquals("****2345", DiagnosticReport.maskIccid("12345"))
        assertEquals("****1234", DiagnosticReport.maskIccid("89860012345678901234"))
    }

    @Test
    fun reportContainsSafeDiagnosticsWithoutRawIccidOrImsi() {
        val fullIccid = "89860012345678901234"
        val fullImsi = "460001234567890"
        val card = SimCardInfo(
            slot = 0,
            subId = 1,
            carrierName = "Test Carrier",
            simCountryIso = "jp",
            networkCountryIso = "us",
            simOperator = "44010",
            simOperatorName = "Test Operator",
            iccid = fullIccid,
            spn = "TestSPN",
            gid1 = "ABCD",
            voiceRoaming = true,
            dataRoaming = false,
            networkType = 20,
            currentConfig = mapOf(
                "carrier_volte_available_bool" to "true",
                "raw_iccid" to fullIccid,
                "raw_imsi" to fullImsi
            ),
            persistenceMode = PersistenceMode.PERSISTENT,
            hasError = true,
            errorMessage = "read failed for $fullIccid and $fullImsi"
        )

        val report = DiagnosticReport.formatReport(
            cards = listOf(card),
            backendLabel = "Root (su)",
            androidRelease = "15",
            sdkInt = 35,
            appVersion = "1.3.0",
            generatedAtMillis = 0L
        )

        assertTrue(report.contains("App version: 1.3.0"))
        assertTrue(report.contains("Backend: Root (su)"))
        assertTrue(report.contains("Android: 15 (SDK 35)"))
        assertTrue(report.contains("Carrier: Test Carrier"))
        assertTrue(report.contains("SPN: TestSPN"))
        assertTrue(report.contains("GID1: ABCD"))
        assertTrue(report.contains("Voice roaming: true"))
        assertTrue(report.contains("Data roaming: false"))
        assertTrue(report.contains("Network type: NR_5G"))
        assertTrue(report.contains("ICCID (masked): ****1234"))
        assertTrue(report.contains("Persistence: persistent"))
        assertTrue(report.contains("****7890"))

        assertFalse(report.contains(fullIccid))
        assertFalse(report.contains(fullImsi))
        assertFalse(report.contains("460001234567890"))
    }

    @Test
    fun reportHandlesNoSimCards() {
        val report = DiagnosticReport.formatReport(
            cards = emptyList(),
            backendLabel = "Shizuku",
            androidRelease = "16",
            sdkInt = 36,
            appVersion = "1.3.0",
            generatedAtMillis = 0L
        )

        assertTrue(report.contains("SIM count: 0"))
        assertTrue(report.contains("未检测到 SIM 卡"))
        assertFalse(report.contains("898600"))
    }

    @Test
    fun networkTypeLabelsAreReadable() {
        assertEquals("LTE", DiagnosticReport.networkTypeLabel(13))
        assertEquals("NR_5G", DiagnosticReport.networkTypeLabel(20))
        assertEquals("UNKNOWN", DiagnosticReport.networkTypeLabel(0))
    }
}

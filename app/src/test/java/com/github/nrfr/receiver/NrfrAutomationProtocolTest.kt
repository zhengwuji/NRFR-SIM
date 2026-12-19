package com.github.nrfr.receiver

import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_APPLY_COUNTRY
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_APPLY_PROFILE
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_AUTOMATION
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_EXPORT_PROFILES
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_IMPORT_PROFILES
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_RESET
import com.github.nrfr.receiver.NrfrAutomationProtocol.ACTION_SET_COUNTRY
import com.github.nrfr.receiver.NrfrAutomationProtocol.Command
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_COMMAND
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_COUNTRY
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_PATH
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_PROFILE
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_RESTORE
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_SIM
import com.github.nrfr.receiver.NrfrAutomationProtocol.EXTRA_TOKEN
import com.github.nrfr.receiver.NrfrAutomationProtocol.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NrfrAutomationProtocolTest {
    @Test
    fun resultCodesMatchDesktopContract() {
        assertEquals(1, NrfrAutomationProtocol.RESULT_OK)
        assertEquals(2, NrfrAutomationProtocol.RESULT_BAD_PARAMS)
        assertEquals(3, NrfrAutomationProtocol.RESULT_FAILED)
        assertEquals(4, NrfrAutomationProtocol.RESULT_DISABLED)

        assertEquals(1, Result.ok("done").code)
        assertTrue(Result.ok("done").success)
        assertEquals(2, Result.badParams("bad").code)
        assertFalse(Result.badParams("bad").success)
        assertEquals(3, Result.failed("failed").code)
        assertFalse(Result.failed("failed").success)
        assertEquals(4, Result.disabled("disabled").code)
        assertFalse(Result.disabled("disabled").success)
    }

    @Test
    fun applyCountryWithCountryMapsToSetCountry() {
        val outcome = NrfrAutomationProtocol.parse(
            ACTION_APPLY_COUNTRY,
            mapOf(EXTRA_COUNTRY to "jp")
        )
        val cmd = outcome.command
        assertNotNull(cmd)
        assertEquals("set_country", cmd!!.type)
        assertEquals("jp", cmd.country)
        assertFalse(cmd.restore)
        assertNull(NrfrAutomationProtocol.validate(cmd))
    }

    @Test
    fun applyCountryWithRestoreTrueMapsToReset() {
        val outcome = NrfrAutomationProtocol.parse(
            ACTION_APPLY_COUNTRY,
            mapOf(EXTRA_RESTORE to true, EXTRA_COUNTRY to "JP")
        )
        val cmd = outcome.command
        assertNotNull(cmd)
        assertEquals("reset", cmd!!.type)
        assertTrue(cmd.restore)
        assertNull(NrfrAutomationProtocol.validate(cmd))
    }

    @Test
    fun applyCountryWithNoParamsFailsValidationWithBadParams() {
        val outcome = NrfrAutomationProtocol.parse(ACTION_APPLY_COUNTRY, emptyMap())
        val cmd = outcome.command
        assertNotNull(cmd)
        val error = NrfrAutomationProtocol.validate(cmd!!)
        assertNotNull(error)
        assertEquals(NrfrAutomationProtocol.RESULT_BAD_PARAMS, error!!.code)
    }

    @Test
    fun importProfilesReadsPathAndRejectsMissingOrTraversalPath() {
        val ok = NrfrAutomationProtocol.parse(
            ACTION_IMPORT_PROFILES,
            mapOf(EXTRA_PATH to "/data/local/tmp/nrfr-profiles.json")
        ).command
        assertNotNull(ok)
        assertEquals("import_profiles", ok!!.type)
        assertEquals("/data/local/tmp/nrfr-profiles.json", ok.path)
        assertNull(NrfrAutomationProtocol.validate(ok))

        val missing = NrfrAutomationProtocol.parse(ACTION_IMPORT_PROFILES, emptyMap()).command
        assertEquals(
            NrfrAutomationProtocol.RESULT_BAD_PARAMS,
            NrfrAutomationProtocol.validate(missing!!)!!.code
        )

        val traversal = NrfrAutomationProtocol.parse(
            ACTION_IMPORT_PROFILES,
            mapOf(EXTRA_PATH to "/data/local/tmp/../etc/passwd")
        ).command
        assertEquals(
            NrfrAutomationProtocol.RESULT_FAILED,
            NrfrAutomationProtocol.validate(traversal!!)!!.code
        )
    }

    @Test
    fun exportProfilesReadsPathAndRejectsDisallowedRoots() {
        val ok = NrfrAutomationProtocol.parse(
            ACTION_EXPORT_PROFILES,
            mapOf(EXTRA_PATH to "/sdcard/nrfr-profiles.json", EXTRA_TOKEN to "secret")
        ).command
        assertNotNull(ok)
        assertEquals("export_profiles", ok!!.type)
        assertEquals("/sdcard/nrfr-profiles.json", ok.path)
        assertEquals("secret", ok.token)
        assertNull(NrfrAutomationProtocol.validate(ok))

        val relative = NrfrAutomationProtocol.parse(
            ACTION_EXPORT_PROFILES,
            mapOf(EXTRA_PATH to "nrfr-profiles.json")
        ).command
        assertEquals(
            NrfrAutomationProtocol.RESULT_FAILED,
            NrfrAutomationProtocol.validate(relative!!)!!.code
        )

        val outside = NrfrAutomationProtocol.parse(
            ACTION_EXPORT_PROFILES,
            mapOf(EXTRA_PATH to "/etc/nrfr-profiles.json")
        ).command
        assertEquals(
            NrfrAutomationProtocol.RESULT_FAILED,
            NrfrAutomationProtocol.validate(outside!!)!!.code
        )
    }

    @Test
    fun legacyActionsAndAutomationCommandStillParse() {
        val apply = NrfrAutomationProtocol.parse(
            ACTION_APPLY_PROFILE,
            mapOf(EXTRA_PROFILE to "profile-1", EXTRA_SIM to "sim2")
        ).command
        assertEquals("apply_profile", apply!!.type)
        assertEquals("profile-1", apply.profile)
        assertEquals("sim2", apply.sim)

        val set = NrfrAutomationProtocol.parse(
            ACTION_SET_COUNTRY,
            mapOf(EXTRA_COUNTRY to "JP")
        ).command
        assertEquals("set_country", set!!.type)

        val reset = NrfrAutomationProtocol.parse(ACTION_RESET, mapOf(EXTRA_SIM to "1")).command
        assertEquals("reset", reset!!.type)

        val automation = NrfrAutomationProtocol.parse(
            ACTION_AUTOMATION,
            mapOf(EXTRA_COMMAND to "apply_profile", EXTRA_PROFILE to "p")
        ).command
        assertEquals("apply_profile", automation!!.type)
    }

    @Test
    fun unknownCommandAndActionReturnBadParams() {
        val badCommand = NrfrAutomationProtocol.parse(
            ACTION_AUTOMATION,
            mapOf(EXTRA_COMMAND to "self_destruct")
        )
        assertNull(badCommand.command)
        assertEquals(NrfrAutomationProtocol.RESULT_BAD_PARAMS, badCommand.error!!.code)

        val badAction = NrfrAutomationProtocol.parse(
            "com.github.nrfr.action.NOPE",
            emptyMap()
        )
        assertNull(badAction.command)
        assertEquals(NrfrAutomationProtocol.RESULT_BAD_PARAMS, badAction.error!!.code)

        val missingCommand = NrfrAutomationProtocol.parse(ACTION_AUTOMATION, emptyMap())
        assertEquals(NrfrAutomationProtocol.RESULT_BAD_PARAMS, missingCommand.error!!.code)
    }

    @Test
    fun invalidCountryMapsToBadParams() {
        val cmd = Command(type = "set_country", country = "JPN")
        val error = NrfrAutomationProtocol.validate(cmd)
        assertEquals(NrfrAutomationProtocol.RESULT_BAD_PARAMS, error!!.code)
    }

    @Test
    fun pathValidatorRejectsTraversalNullAndRootItself() {
        assertTrue(NrfrAutomationProtocol.isAllowedAutomationPath("/sdcard/nrfr-profiles.json"))
        assertTrue(NrfrAutomationProtocol.isAllowedAutomationPath("/data/local/tmp/a.json"))
        assertFalse(NrfrAutomationProtocol.isAllowedAutomationPath("/sdcard"))
        assertFalse(NrfrAutomationProtocol.isAllowedAutomationPath("/sdcard/../etc/passwd"))
        assertFalse(NrfrAutomationProtocol.isAllowedAutomationPath("/sdcard//a.json"))
        assertFalse(NrfrAutomationProtocol.isAllowedAutomationPath("/sdcard/\u0000a.json"))
        assertFalse(NrfrAutomationProtocol.isAllowedAutomationPath("sdcard/a.json"))
    }
}

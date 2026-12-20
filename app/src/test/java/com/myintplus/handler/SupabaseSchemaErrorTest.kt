package com.myintplus.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SupabaseSchemaErrorTest {

    @Test
    fun countryCodePgrst204Error_mapsToClearTurkishGuidance() {
        val raw = "Could not find the 'country_code' column of 'managed_servers' in the schema cache"
        assertEquals(
            SupabaseMessagingManager.COUNTRY_CODE_SCHEMA_ERROR_TR,
            SupabaseMessagingManager.formatSchemaErrorIfApplicable(raw),
        )
        assertEquals(
            SupabaseMessagingManager.COUNTRY_CODE_SCHEMA_ERROR_TR,
            SupabaseMessagingManager.formatSchemaErrorIfApplicable("PGRST204: column country_code missing"),
        )
        assertEquals(
            "Network timeout",
            SupabaseMessagingManager.formatSchemaErrorIfApplicable("Network timeout"),
        )
    }
}

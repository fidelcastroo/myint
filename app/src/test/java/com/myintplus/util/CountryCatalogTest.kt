package com.myintplus.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CountryCatalogTest {

    @Test
    fun catalog_containsRoughly249Countries_withTurkeyFirst() {
        assertTrue(CountryCatalog.allCountries.size >= 240) {
            "Expected >= 240 ISO countries, got ${CountryCatalog.allCountries.size}"
        }
        assertEquals("TR", CountryCatalog.allCountries.first().code)
    }

    @Test
    fun search_supportsTurkishDiacriticFreeAndIsoQueries() {
        assertTrue(CountryCatalog.search("turkiye").any { it.code == "TR" })
        assertTrue(CountryCatalog.search("almanya").any { it.code == "DE" })
        assertTrue(CountryCatalog.search("nl").any { it.code == "NL" })
        assertTrue(CountryCatalog.search("DE").any { it.code == "DE" })
        assertNotNull(CountryCatalog.findByCode("tr"))
    }
}

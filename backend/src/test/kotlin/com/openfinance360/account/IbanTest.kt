package com.openfinance360.account

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IbanTest {
    @Test
    fun `checks the IBAN's key and format`() {
        assertEquals("FR7630004000031234567890143", Iban.clean(" fr76 3000 4000 0312 3456 7890 143 "))
        assertTrue(Iban.isValid("FR7630004000031234567890143"))
        assertTrue(Iban.isValid("GB82WEST12345698765432"))
        assertFalse(Iban.isValid("FR7630004000031234567890144"))
        assertFalse(Iban.isValid("FR76••••0143"))
        assertNull(Iban.clean("  "))
    }

    @Test
    fun `a BIC has 8 or 11 characters`() {
        assertTrue(Iban.isValidBic("BNPAFRPP"))
        assertTrue(Iban.isValidBic("BNPAFRPPXXX"))
        assertFalse(Iban.isValidBic("BNPAFRPPX"))
    }
}

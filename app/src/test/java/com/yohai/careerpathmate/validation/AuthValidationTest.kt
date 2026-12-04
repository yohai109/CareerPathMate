package com.yohai.careerpathmate.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthValidationTest {

    @Test
    fun signIn_requiresEmailAndPassword() {
        val result = AuthValidation.signIn("", "")

        assertFalse(result.isValid)
        assertEquals(AuthFieldError.Required, result.errors.email)
        assertEquals(AuthFieldError.Required, result.errors.password)
    }

    @Test
    fun signIn_rejectsMalformedEmailWithoutApplyingSignupPolicyToPassword() {
        val result = AuthValidation.signIn("not-an-email", "short")

        assertFalse(result.isValid)
        assertEquals(AuthFieldError.InvalidEmail, result.errors.email)
        assertNull(result.errors.password)
        assertEquals("short", result.password)
    }

    @Test
    fun signIn_normalizesEmailButKeepsPasswordExact() {
        val result = AuthValidation.signIn(" person@example.com ", " pass word ")

        assertTrue(result.isValid)
        assertEquals("person@example.com", result.email)
        assertEquals(" pass word ", result.password)
    }

    @Test
    fun signUp_enforcesMinimumPasswordAndConfirmation() {
        val result = AuthValidation.signUp("person@example.com", "short", "different")

        assertFalse(result.isValid)
        assertEquals(AuthFieldError.TooShort(8), result.errors.password)
        assertEquals(AuthFieldError.Mismatch, result.errors.confirmPassword)
    }

    @Test
    fun signUp_acceptsMatchingStrongPassword() {
        val result = AuthValidation.signUp(
            "person@example.com",
            "correct horse battery",
            "correct horse battery"
        )

        assertTrue(result.isValid)
    }

    @Test
    fun email_rejectsMissingAtOrDot() {
        assertEquals(AuthFieldError.InvalidEmail, AuthValidation.email("person@example").errors.email)
        assertEquals(AuthFieldError.InvalidEmail, AuthValidation.email("person.example.com").errors.email)
        assertEquals(AuthFieldError.Required, AuthValidation.email("   ").errors.email)
    }

    @Test
    fun newPassword_requiresConfirmation() {
        val result = AuthValidation.newPassword("long enough", "")

        assertFalse(result.isValid)
        assertNull(result.errors.password)
        assertEquals(AuthFieldError.Required, result.errors.confirmPassword)
    }

    @Test
    fun overlongEmailAndPasswordAreRejected() {
        val email = "a".repeat(250) + "@example.com"
        val password = "a".repeat(AuthValidation.PASSWORD_MAX_LENGTH + 1)

        val result = AuthValidation.signUp(email, password, password)

        assertEquals(AuthFieldError.TooLong(254), result.errors.email)
        assertEquals(AuthFieldError.TooLong(1024), result.errors.password)
    }
}

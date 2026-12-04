package com.yohai.careerpathmate.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormValidationTest {

    @Test
    fun required_blankValue_returnsRequiredError() {
        val result = FormValidation.validateRequired("", 10)

        assertEquals("", result.value)
        assertEquals(FieldError.Required, result.error)
        assertFalse(result.isValid)
    }

    @Test
    fun required_whitespaceOnly_returnsRequiredError() {
        val result = FormValidation.validateRequired("   \t\n ", 10)

        assertEquals("", result.value)
        assertEquals(FieldError.Required, result.error)
    }

    @Test
    fun required_trimsValueBeforeValidating() {
        val result = FormValidation.validateRequired("  Acme Corp  ", 100)

        assertEquals("Acme Corp", result.value)
        assertNull(result.error)
        assertTrue(result.isValid)
    }

    @Test
    fun required_acceptsValueAtMaxLength() {
        val value = "a".repeat(10)

        val result = FormValidation.validateRequired(value, 10)

        assertEquals(value, result.value)
        assertNull(result.error)
    }

    @Test
    fun required_rejectsValueOverMaxLengthAfterTrimming() {
        val result = FormValidation.validateRequired("  ${"a".repeat(11)}  ", 10)

        assertEquals("a".repeat(11), result.value)
        assertEquals(FieldError.TooLong(10), result.error)
    }

    @Test
    fun optional_blankValue_isValid() {
        val result = FormValidation.validateOptional("   ", 10)

        assertEquals("", result.value)
        assertNull(result.error)
        assertTrue(result.isValid)
    }

    @Test
    fun optional_trimsAndAllowsValueWithinLimit() {
        val result = FormValidation.validateOptional("  notes  ", 10)

        assertEquals("notes", result.value)
        assertNull(result.error)
    }

    @Test
    fun optional_rejectsValueOverMaxLength() {
        val result = FormValidation.validateOptional("a".repeat(11), 10)

        assertEquals(FieldError.TooLong(10), result.error)
    }

    @Test
    fun jobForm_blankCompanyName_isInvalid() {
        val result = FormValidation.validateJobForm(
            companyName = "   ",
            contactName = "",
            description = ""
        )

        assertEquals(FieldError.Required, result.companyName.error)
        assertFalse(result.isValid)
    }

    @Test
    fun jobForm_requiredCompanyWithOptionalFieldsBlank_isValid() {
        val result = FormValidation.validateJobForm(
            companyName = "  Acme  ",
            contactName = "   ",
            description = ""
        )

        assertEquals("Acme", result.companyName.value)
        assertEquals("", result.contactName.value)
        assertEquals("", result.description.value)
        assertTrue(result.isValid)
    }

    @Test
    fun jobForm_tooLongOptionalField_isInvalid() {
        val result = FormValidation.validateJobForm(
            companyName = "Acme",
            contactName = "a".repeat(FormValidation.CONTACT_NAME_MAX_LENGTH + 1),
            description = ""
        )

        assertEquals(
            FieldError.TooLong(FormValidation.CONTACT_NAME_MAX_LENGTH),
            result.contactName.error
        )
        assertFalse(result.isValid)
    }

    @Test
    fun stepForm_blankDescription_isInvalid() {
        val result = FormValidation.validateStepForm("  \n ")

        assertEquals(FieldError.Required, result.description.error)
        assertFalse(result.isValid)
    }

    @Test
    fun stepForm_trimsDescription() {
        val result = FormValidation.validateStepForm("  Sent application  ")

        assertEquals("Sent application", result.description.value)
        assertNull(result.description.error)
        assertTrue(result.isValid)
    }

    @Test
    fun stepForm_rejectsTooLongDescription() {
        val result = FormValidation.validateStepForm(
            "a".repeat(FormValidation.STEP_DESCRIPTION_MAX_LENGTH + 1)
        )

        assertEquals(
            FieldError.TooLong(FormValidation.STEP_DESCRIPTION_MAX_LENGTH),
            result.description.error
        )
    }
}

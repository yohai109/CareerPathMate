package com.yohai.careerpathmate.validation

/**
 * Result of validating a single form field.
 *
 * [value] is always the trimmed input, so callers can persist it directly.
 */
data class FieldValidation(
    val value: String,
    val error: FieldError?
) {
    val isValid: Boolean
        get() = error == null
}

sealed interface FieldError {
    data object Required : FieldError
    data class TooLong(val maxLength: Int) : FieldError
}

data class JobFormValidation(
    val companyName: FieldValidation,
    val contactName: FieldValidation,
    val description: FieldValidation
) {
    val isValid: Boolean
        get() = companyName.isValid && contactName.isValid && description.isValid
}

data class StepFormValidation(
    val description: FieldValidation
) {
    val isValid: Boolean
        get() = description.isValid
}

/**
 * Pure form validation shared by the job and step forms.
 *
 * Keep the limits in sync with the [FormInputText] input filters configured by the
 * form fragments, so typing can never exceed them while pasted/programmatic input
 * is still reported as an error.
 */
object FormValidation {
    const val COMPANY_NAME_MAX_LENGTH = 100
    const val CONTACT_NAME_MAX_LENGTH = 100
    const val JOB_DESCRIPTION_MAX_LENGTH = 500
    const val STEP_DESCRIPTION_MAX_LENGTH = 500

    fun validateRequired(value: String, maxLength: Int): FieldValidation {
        val trimmed = value.trim()
        val error = when {
            trimmed.isEmpty() -> FieldError.Required
            trimmed.length > maxLength -> FieldError.TooLong(maxLength)
            else -> null
        }
        return FieldValidation(trimmed, error)
    }

    fun validateOptional(value: String, maxLength: Int): FieldValidation {
        val trimmed = value.trim()
        val error = if (trimmed.length > maxLength) {
            FieldError.TooLong(maxLength)
        } else {
            null
        }
        return FieldValidation(trimmed, error)
    }

    fun validateJobForm(
        companyName: String,
        contactName: String,
        description: String
    ) = JobFormValidation(
        companyName = validateRequired(companyName, COMPANY_NAME_MAX_LENGTH),
        contactName = validateOptional(contactName, CONTACT_NAME_MAX_LENGTH),
        description = validateOptional(description, JOB_DESCRIPTION_MAX_LENGTH)
    )

    fun validateStepForm(description: String) = StepFormValidation(
        description = validateRequired(description, STEP_DESCRIPTION_MAX_LENGTH)
    )
}

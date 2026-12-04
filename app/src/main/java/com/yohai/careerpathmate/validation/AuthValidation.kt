package com.yohai.careerpathmate.validation

enum class AuthField {
    Email,
    Password,
    ConfirmPassword
}

sealed interface AuthFieldError {
    data object Required : AuthFieldError
    data object InvalidEmail : AuthFieldError
    data class TooShort(val minimum: Int) : AuthFieldError
    data class TooLong(val maximum: Int) : AuthFieldError
    data object Mismatch : AuthFieldError
}

data class AuthFieldErrors(
    val email: AuthFieldError? = null,
    val password: AuthFieldError? = null,
    val confirmPassword: AuthFieldError? = null
) {
    val isValid: Boolean
        get() = email == null && password == null && confirmPassword == null
}

data class AuthValidationResult(
    val email: String,
    val password: String,
    val confirmPassword: String,
    val errors: AuthFieldErrors
) {
    val isValid: Boolean
        get() = errors.isValid
}

/**
 * Pure validation for the Auth forms. Server-side policy remains authoritative; these checks
 * keep obvious mistakes out of the network and make every error available to accessibility
 * services through the same field labels.
 */
object AuthValidation {
    const val PASSWORD_MIN_LENGTH = 8
    const val PASSWORD_MAX_LENGTH = 1024
    const val EMAIL_MAX_LENGTH = 254

    private val emailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

    fun signIn(email: String, password: String): AuthValidationResult {
        val normalizedEmail = email.trim()
        val emailError = validateEmail(normalizedEmail)
        val passwordError = when {
            password.isEmpty() -> AuthFieldError.Required
            password.length > PASSWORD_MAX_LENGTH ->
                AuthFieldError.TooLong(PASSWORD_MAX_LENGTH)

            else -> null
        }
        return AuthValidationResult(
            email = normalizedEmail,
            password = password,
            confirmPassword = "",
            errors = AuthFieldErrors(email = emailError, password = passwordError)
        )
    }

    fun signUp(
        email: String,
        password: String,
        confirmPassword: String
    ): AuthValidationResult {
        val normalizedEmail = email.trim()
        return AuthValidationResult(
            email = normalizedEmail,
            password = password,
            confirmPassword = confirmPassword,
            errors = AuthFieldErrors(
                email = validateEmail(normalizedEmail),
                password = validateNewPassword(password),
                confirmPassword = validateConfirmation(password, confirmPassword)
            )
        )
    }

    fun email(email: String): AuthValidationResult {
        val normalizedEmail = email.trim()
        return AuthValidationResult(
            email = normalizedEmail,
            password = "",
            confirmPassword = "",
            errors = AuthFieldErrors(email = validateEmail(normalizedEmail))
        )
    }

    fun newPassword(password: String, confirmPassword: String): AuthValidationResult =
        AuthValidationResult(
            email = "",
            password = password,
            confirmPassword = confirmPassword,
            errors = AuthFieldErrors(
                password = validateNewPassword(password),
                confirmPassword = validateConfirmation(password, confirmPassword)
            )
        )

    private fun validateEmail(email: String): AuthFieldError? = when {
        email.isEmpty() -> AuthFieldError.Required
        email.length > EMAIL_MAX_LENGTH -> AuthFieldError.TooLong(EMAIL_MAX_LENGTH)
        !emailPattern.matches(email) -> AuthFieldError.InvalidEmail
        else -> null
    }

    private fun validateNewPassword(password: String): AuthFieldError? = when {
        password.isEmpty() -> AuthFieldError.Required
        password.length < PASSWORD_MIN_LENGTH ->
            AuthFieldError.TooShort(PASSWORD_MIN_LENGTH)

        password.length > PASSWORD_MAX_LENGTH ->
            AuthFieldError.TooLong(PASSWORD_MAX_LENGTH)

        else -> null
    }

    private fun validateConfirmation(
        password: String,
        confirmPassword: String
    ): AuthFieldError? = when {
        confirmPassword.isEmpty() -> AuthFieldError.Required
        confirmPassword != password -> AuthFieldError.Mismatch
        else -> null
    }
}

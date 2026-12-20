package com.roadpulse.app

internal data class AccountChecks(val usernameOk: Boolean, val passwordOk: Boolean, val matches: Boolean) {
    val valid get() = usernameOk && passwordOk && matches
}

internal fun validateNewAccount(username: String, password: String, confirm: String) = AccountChecks(
    username.matches(Regex("[\\p{L}\\p{Nd}._-]{3,30}")),
    password.codePointCount(0, password.length) >= 8,
    password == confirm
)

package com.example.vaultkeeper

import java.util.Locale

/** Rules for the "Change master key" screen. Pure Kotlin so it can be tested on a plain JVM. */
object KeyChange {

    /** The security code for a month: year and month as six digits, e.g. December 2026 -> "202612". */
    fun codeFor(year: Int, month: Int): String = String.format(Locale.US, "%04d%02d", year, month)

    /**
     * Checks the form. Returns an error message, or null when everything is acceptable.
     * (The current master key itself is verified separately against the vault.)
     */
    fun check(
        code: String,
        expectedCode: String,
        current: String,
        new: String,
        confirm: String,
        minLength: Int,
    ): String? {
        if (current.isEmpty()) return "Enter your current master key."
        if (code.length != 6 || !code.all { it in '0'..'9' }) return "Enter the six-digit code (YYYYMM)."
        if (code != expectedCode) return "The six-digit code is not correct."
        if (new.length < minLength) return "The new master key must be at least $minLength characters."
        if (new == current) return "The new master key must be different from the current one."
        if (new != confirm) return "The new master key and its confirmation do not match."
        return null
    }
}

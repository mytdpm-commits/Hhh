package com.jarvis.assistant.tools

import java.net.URI
import java.util.Locale

/**
 * Enforces hard safety boundaries for phone automation:
 * 1. Never inspects or automates banking, payment, wallet, authenticator, or password-manager apps.
 * 2. Requires explicit user confirmation for calls and sensitive UI actions (pay/send/delete/etc.).
 * 3. Restricts open_url strictly to http/https schemes.
 */
object SafetyGuard {

    private val BLOCKED_PACKAGE_KEYWORDS = listOf(
        "bank",
        "banking",
        "wallet",
        "paypal",
        "venmo",
        "cashapp",
        "square.cash",
        "zelle",
        "stripe",
        "chase",
        "citi",
        "citibank",
        "wellsfargo",
        "bofa",
        "capitalone",
        "barclays",
        "hsbc",
        "hdfc",
        "icici",
        "sbi",
        "axisbank",
        "kotak",
        "gpay",
        "google.android.apps.nbu.paisa",
        "google.android.apps.walletnfcrel",
        "samsungpay",
        "applepay",
        "paytm",
        "phonepe",
        "bhim",
        "razorpay",
        "revolut",
        "monzo",
        "wise",
        "transferwise",
        "authenticator",
        "authy",
        "totp",
        "okta.android.auth",
        "duosecurity",
        "microsoft.azure.authenticator",
        "onepassword",
        "1password",
        "agilebits",
        "bitwarden",
        "lastpass",
        "keepass",
        "dashlane",
        "nordpass",
        "protonpass",
        "keepersecurity",
        "roboform",
        "enpass",
        "passman",
        "passwordmanager",
        "keyguard",
        "credential",
        "coinbase",
        "binance",
        "kraken",
        "metamask",
        "trustwallet",
        "robinhood",
        "fidelity",
        "schwab",
        "vanguard",
        "etrade"
    )

    private val BLOCKED_APP_LABELS = listOf(
        "bank",
        "wallet",
        "google pay",
        "gpay",
        "paypal",
        "venmo",
        "cash app",
        "phonepe",
        "paytm",
        "authenticator",
        "authy",
        "1password",
        "bitwarden",
        "lastpass",
        "keepass",
        "dashlane",
        "password",
        "passwords",
        "nordpass",
        "coinbase",
        "binance",
        "metamask",
        "trust wallet"
    )

    private val SENSITIVE_TAP_KEYWORDS = listOf(
        "pay",
        "pay now",
        "buy",
        "buy now",
        "purchase",
        "transfer",
        "send money",
        "checkout",
        "place order",
        "confirm order",
        "delete",
        "delete account",
        "uninstall",
        "factory reset",
        "erase all",
        "remove account",
        "send"
    )

    private val BLOCKED_SYSTEM_SETTINGS_SUBSTRINGS = listOf(
        "com.google.android.gms.auth",
        "com.android.vending.billing",
        "com.android.biometric",
        "com.android.keychain"
    )

    fun isPackageBlocked(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        val normalized = packageName.lowercase(Locale.US)
        if (BLOCKED_SYSTEM_SETTINGS_SUBSTRINGS.any { normalized.contains(it) }) return true
        return BLOCKED_PACKAGE_KEYWORDS.any { keyword -> normalized.contains(keyword) }
    }

    fun isAppLabelBlocked(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        val normalized = label.lowercase(Locale.US).trim()
        return BLOCKED_APP_LABELS.any { keyword ->
            normalized == keyword || normalized.contains(" $keyword") || normalized.contains("$keyword ") || normalized.contains(keyword)
        }
    }

    fun isSensitiveTapTarget(targetText: String?): Boolean {
        if (targetText.isNullOrBlank()) return false
        val normalized = targetText.lowercase(Locale.US).trim()
        return SENSITIVE_TAP_KEYWORDS.any { keyword ->
            normalized == keyword || normalized.startsWith("$keyword ") || normalized.endsWith(" $keyword")
        }
    }

    /**
     * Validates URL strictly allowing only http:// and https:// with a non-empty host.
     */
    fun validateSafeWebUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (!trimmed.contains("://")) "https://$trimmed" else trimmed
        val uri = try {
            URI(candidate)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank()) return null
        return uri.toString()
    }
}

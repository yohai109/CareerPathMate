package com.yohai.careerpathmate.privacy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the published policy against drifting back to the pre-account, local-only behavior
 * described in the original issue text.
 */
class PrivacyPolicyPageTest {

    @Test
    fun policyCoversTheShippedAccountAndStorageBehavior() {
        val html = normalizedPolicyHtml()

        listOf(
            "Effective date: December 4, 2026",
            "guest mode",
            "synchronized to Supabase",
            "Google",
            "email and password",
            "Android Keystore",
            "Copy guest data",
            "separate local workspaces",
            "plain, unencrypted JSON",
            "Android Auto Backup is disabled",
            "pending or failed",
            "unresolved conflicts",
            "Delete account permanently",
            "fresh authentication",
            "deletion receipt",
            "stable per-account request ID",
            "Supabase",
            "GitHub",
            "no third-party advertising, analytics, or crash-reporting SDKs",
            "not directed to children under 13",
            "yohai109@gmail.com",
            "Changes to this policy"
        ).forEach { expected ->
            assertTrue("Policy is missing: $expected", html.contains(expected, ignoreCase = true))
        }
    }

    @Test
    fun policyDoesNotRepeatObsoleteLocalOnlyOrNoNetworkClaims() {
        val html = normalizedPolicyHtml()

        listOf(
            "no `INTERNET` permission",
            "no INTERNET permission",
            "no network transmission",
            "never leaves the device",
            "no data sharing",
            "no account system",
            "no accounts",
            "random request ID"
        ).forEach { obsolete ->
            assertFalse(
                "Policy still contains obsolete claim: $obsolete",
                html.contains(obsolete, ignoreCase = true)
            )
        }
    }

    @Test
    fun policyAndInAppLinkUseTheSamePublicHttpsUrl() {
        val html = policyFile().readText()
        val strings = File("src/main/res/values/strings.xml").takeIf { it.isFile }
            ?: File("app/src/main/res/values/strings.xml")

        assertTrue(html.contains("https://yohai109.github.io/CareerPathMate/privacy/"))
        assertTrue(strings.readText().contains("https://yohai109.github.io/CareerPathMate/privacy/"))
    }

    private fun normalizedPolicyHtml(): String =
        policyFile().readText().replace(Regex("\\s+"), " ")

    private fun policyFile(): File {
        val candidates = listOf(
            File("src/../../docs/privacy/index.html"),
            File("../docs/privacy/index.html"),
            File("docs/privacy/index.html")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Missing docs/privacy/index.html from ${File(".").absolutePath}")
    }
}

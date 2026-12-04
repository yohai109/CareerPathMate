#!/usr/bin/env python3
"""Static checks for the repository-side Supabase Auth configuration (#69).

These tests never contact Supabase, Google or SMTP. They validate committed
configuration, templates, environment examples and secret boundaries only.
"""

from __future__ import annotations

import json
import re
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SUPABASE = ROOT / "supabase"
AUTH_DIR = SUPABASE / "auth"
TEMPLATES = AUTH_DIR / "templates"


def strip_jsonc(text: str) -> str:
    """Remove // and /* */ comments without touching quoted strings."""
    result: list[str] = []
    index = 0
    in_string = False
    escaped = False
    line_comment = False
    block_comment = False

    while index < len(text):
        char = text[index]
        next_char = text[index + 1] if index + 1 < len(text) else ""

        if line_comment:
            if char == "\n":
                line_comment = False
                result.append(char)
            index += 1
            continue

        if block_comment:
            if char == "*" and next_char == "/":
                block_comment = False
                index += 2
            else:
                index += 1
            continue

        if in_string:
            result.append(char)
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                in_string = False
            index += 1
            continue

        if char == '"':
            in_string = True
            result.append(char)
            index += 1
            continue

        if char == "/" and next_char == "/":
            line_comment = True
            index += 2
            continue

        if char == "/" and next_char == "*":
            block_comment = True
            index += 2
            continue

        result.append(char)
        index += 1

    return "".join(result)


def load_jsonc(path: Path) -> dict:
    return json.loads(strip_jsonc(path.read_text(encoding="utf-8")))


def read_env_example(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip()
    return values


def git_tracked(*patterns: str) -> list[str]:
    result = subprocess.run(
        ["git", "-C", str(ROOT), "ls-files", *patterns],
        check=True,
        capture_output=True,
        text=True,
    )
    return [line for line in result.stdout.splitlines() if line]


class LocalAuthConfigTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.config = load_jsonc(SUPABASE / "config.jsonc")
        cls.auth = cls.config["auth"]

    def test_signup_and_password_policy(self) -> None:
        self.assertTrue(self.auth["enabled"])
        self.assertTrue(self.auth["enable_signup"])
        self.assertFalse(self.auth["enable_anonymous_sign_ins"])
        self.assertTrue(self.auth["enable_manual_linking"])
        self.assertGreaterEqual(self.auth["minimum_password_length"], 8)

    def test_email_confirmation_and_credential_change_contract(self) -> None:
        email = self.auth["email"]
        self.assertTrue(email["enabled"])
        self.assertTrue(email["enable_confirmations"])
        self.assertTrue(email["double_confirm_changes"])
        self.assertTrue(email["secure_password_change"])
        self.assertTrue(email["require_current_password"])
        self.assertEqual(email["otp_length"], 6)
        self.assertLessEqual(email["otp_expiry"], 3600)
        self.assertGreaterEqual(email["otp_expiry"], 300)
        self.assertRegex(email["max_frequency"], r"^\d+[smh]$")

    def test_redirects_are_exact_local_values(self) -> None:
        redirects = self.auth["additional_redirect_urls"]
        self.assertIn("careerpathmate://auth-callback", redirects)
        self.assertIn("http://127.0.0.1:3000", redirects)
        for url in redirects:
            self.assertNotIn("*", url)
            self.assertFalse(url.startswith("https://"), url)
        self.assertEqual(self.auth["site_url"], "http://127.0.0.1:3000")

    def test_required_templates_exist_and_use_safe_variables(self) -> None:
        templates = self.auth["email"]["template"]
        for name in (
            "invite",
            "confirmation",
            "recovery",
            "magic_link",
            "email_change",
            "reauthentication",
        ):
            self.assertIn(name, templates)
            entry = templates[name]
            self.assertTrue(entry["subject"].strip(), name)
            relative = entry["content_path"]
            self.assertTrue(relative.startswith("./supabase/auth/templates/"), relative)
            path = ROOT / relative[2:]
            self.assertTrue(path.is_file(), relative)
            body = path.read_text(encoding="utf-8")
            expected = "{{ .Token }}" if name == "reauthentication" else "{{ .ConfirmationURL }}"
            self.assertIn(expected, body, name)
            self.assertNotIn("{{ .", body.replace(expected, ""), name)
            self.assertNotIn("<img", body.lower(), name)
            self.assertNotIn("http://", body, name)
            self.assertNotIn("https://", body, name)

    def test_rate_limits_are_bounded(self) -> None:
        limits = self.auth["rate_limit"]
        self.assertGreaterEqual(limits["email_sent"], 1)
        self.assertLessEqual(limits["email_sent"], 500)
        self.assertGreaterEqual(limits["sign_in_sign_ups"], 1)
        self.assertLessEqual(limits["sign_in_sign_ups"], 100)
        self.assertGreaterEqual(limits["token_verifications"], 1)
        self.assertLessEqual(limits["token_verifications"], 100)
        self.assertGreaterEqual(limits["token_refresh"], 1)
        self.assertLessEqual(limits["token_refresh"], 1000)
        for disabled in ("sms_sent", "anonymous_users", "web3"):
            self.assertEqual(limits[disabled], 0, disabled)


class EnvironmentReferenceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.staging = load_jsonc(AUTH_DIR / "config.staging.example.jsonc")["auth"]
        cls.production = load_jsonc(AUTH_DIR / "config.production.example.jsonc")["auth"]

    def assert_common_contract(self, auth: dict) -> None:
        self.assertTrue(auth["enable_signup"])
        self.assertFalse(auth["enable_anonymous_sign_ins"])
        self.assertTrue(auth["enable_manual_linking"])
        self.assertTrue(auth["email"]["enable_confirmations"])
        self.assertTrue(auth["email"]["double_confirm_changes"])
        self.assertTrue(auth["email"]["secure_password_change"])
        self.assertTrue(auth["email"]["require_current_password"])
        self.assertTrue(auth["email"]["smtp"]["enabled"])
        self.assertTrue(auth["email"]["smtp"]["host"].startswith("env("))
        self.assertTrue(auth["email"]["smtp"]["pass"].startswith("env("))
        self.assertTrue(auth["external"]["google"]["enabled"])
        self.assertTrue(auth["external"]["google"]["client_id"].startswith("env("))
        self.assertTrue(auth["external"]["google"]["secret"].startswith("env("))
        self.assertFalse(auth["external"]["google"]["skip_nonce_check"])
        self.assertFalse(auth["external"]["google"]["email_optional"])

        for url in auth["additional_redirect_urls"]:
            self.assertNotIn("*", url)
            self.assertNotIn("replace-with-project-ref", url)

        for entry in auth["email"]["template"].values():
            path = ROOT / entry["content_path"][2:]
            self.assertTrue(path.is_file(), entry["content_path"])

    def test_staging_contract_and_separation(self) -> None:
        self.assert_common_contract(self.staging)
        redirects = self.staging["additional_redirect_urls"]
        self.assertIn("careerpathmate-staging://auth-callback", redirects)
        self.assertNotIn("careerpathmate://auth-callback", redirects)
        self.assertIn(".invalid", self.staging["site_url"])
        self.assertGreaterEqual(self.staging["rate_limit"]["email_sent"], 1)

    def test_production_contract_and_separation(self) -> None:
        self.assert_common_contract(self.production)
        redirects = self.production["additional_redirect_urls"]
        self.assertIn("careerpathmate://auth-callback", redirects)
        self.assertNotIn("careerpathmate-staging://auth-callback", redirects)
        self.assertIn(".invalid", self.production["site_url"])
        self.assertGreaterEqual(
            self.production["rate_limit"]["email_sent"],
            self.staging["rate_limit"]["email_sent"],
        )

    def test_reference_fragments_contain_no_real_secret_shapes(self) -> None:
        for path in (
            AUTH_DIR / "config.staging.example.jsonc",
            AUTH_DIR / "config.production.example.jsonc",
        ):
            text = path.read_text(encoding="utf-8")
            self.assertIsNone(re.search(r"eyJ[A-Za-z0-9_-]{10,}", text), path.name)
            self.assertNotIn("-----BEGIN", text, path.name)
            self.assertNotIn("service_role", text.lower(), path.name)
            self.assertNotIn("replace-with-project-ref", text, path.name)


class EnvironmentTemplateTest(unittest.TestCase):
    def test_required_auth_variables_are_placeholders(self) -> None:
        required = {
            "SUPABASE_AUTH_SITE_URL",
            "SUPABASE_AUTH_ADDITIONAL_REDIRECT_URLS",
            "SUPABASE_AUTH_EXTERNAL_GOOGLE_CLIENT_ID",
            "SUPABASE_AUTH_EXTERNAL_GOOGLE_SECRET",
            "SUPABASE_AUTH_ANDROID_PACKAGE",
            "SUPABASE_AUTH_ANDROID_DEBUG_CERT_SHA1",
            "SUPABASE_AUTH_ANDROID_RELEASE_CERT_SHA1",
            "SUPABASE_AUTH_SMTP_HOST",
            "SUPABASE_AUTH_SMTP_PORT",
            "SUPABASE_AUTH_SMTP_USER",
            "SUPABASE_AUTH_SMTP_PASSWORD",
            "SUPABASE_AUTH_SMTP_ADMIN_EMAIL",
            "SUPABASE_AUTH_SMTP_SENDER_NAME",
        }
        for name in (".env.staging.example", ".env.production.example"):
            values = read_env_example(SUPABASE / name)
            self.assertTrue(required.issubset(values), name)
            self.assertEqual(values["SUPABASE_AUTH_ANDROID_PACKAGE"], "com.yohai.careerpathmate")
            self.assertEqual(values["SUPABASE_AUTH_SMTP_PORT"], "587")
            self.assertTrue(values["SUPABASE_AUTH_SMTP_SENDER_NAME"].startswith("CareerPathMate"))
            for key in required:
                value = values[key]
                if key in {
                    "SUPABASE_AUTH_ANDROID_PACKAGE",
                    "SUPABASE_AUTH_SMTP_PORT",
                    "SUPABASE_AUTH_SMTP_SENDER_NAME",
                }:
                    continue
                self.assertRegex(
                    value,
                    r"replace-with-|\.invalid$|\.invalid/|\.invalid,",
                    f"{name}:{key}",
                )

    def test_env_examples_do_not_contain_real_secret_shapes(self) -> None:
        for name in (".env.staging.example", ".env.production.example"):
            text = (SUPABASE / name).read_text(encoding="utf-8")
            self.assertIsNone(re.search(r"eyJ[A-Za-z0-9_-]{10,}", text), name)
            self.assertNotIn("-----BEGIN", text, name)
            values = read_env_example(SUPABASE / name)
            for key in values:
                self.assertNotIn("SERVICE_ROLE", key, name)


class SecretBoundaryTest(unittest.TestCase):
    def test_only_example_env_files_are_tracked(self) -> None:
        tracked = git_tracked("supabase/.env", "supabase/.env.*")
        for path in tracked:
            self.assertTrue(path.endswith(".example"), path)

    def test_no_keystore_or_private_key_is_tracked(self) -> None:
        tracked = git_tracked("*.jks", "*.keystore", "*.p12", "*.pem", "*.key")
        self.assertEqual(tracked, [])

    def test_no_service_role_reference_in_android_sources(self) -> None:
        app_src = ROOT / "app" / "src"
        pattern = re.compile(r"(SUPABASE_)?SERVICE_ROLE(_KEY)?|service_role", re.IGNORECASE)
        offenders = []
        for path in app_src.rglob("*"):
            if not path.is_file():
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            if pattern.search(text):
                offenders.append(str(path.relative_to(ROOT)))
        self.assertEqual(offenders, [])

    def test_no_auth_secret_is_committed_in_auth_files(self) -> None:
        for path in AUTH_DIR.rglob("*"):
            if not path.is_file():
                continue
            text = path.read_text(encoding="utf-8")
            self.assertIsNone(re.search(r"eyJ[A-Za-z0-9_-]{10,}", text), path.name)
            self.assertNotIn("-----BEGIN", text, path.name)


class DocumentationContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        raw = (SUPABASE / "docs" / "auth.md").read_text(encoding="utf-8").lower()
        cls.doc = " ".join(raw.split())

    def test_documentation_covers_every_required_area(self) -> None:
        required_terms = (
            "email/password",
            "verification",
            "recovery",
            "credential changes",
            "redirect allowlist",
            "debug",
            "release",
            "trusted account linking",
            "automatic",
            "smtp",
            "rate limits",
            "secret",
            "expired",
            "replay",
            "release-signed",
        )
        for term in required_terms:
            self.assertIn(term, self.doc, term)

    def test_documentation_enforces_the_linking_contract(self) -> None:
        self.assertIn("never proof", self.doc)
        self.assertIn("must first authenticate", self.doc)
        self.assertIn("automatic provider linking", self.doc)
        self.assertIn("linkidentity", self.doc)
        self.assertIn("do not", self.doc)

    def test_documentation_does_not_claim_hosted_work_was_done(self) -> None:
        self.assertIn("remain open", self.doc)
        self.assertIn("not configured", self.doc)
        self.assertIn("external", self.doc)


if __name__ == "__main__":
    unittest.main(verbosity=2)

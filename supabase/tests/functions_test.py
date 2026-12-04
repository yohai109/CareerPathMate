#!/usr/bin/env python3
"""Static and unit checks for the trusted account-deletion edge function (#70).

No hosted Supabase project is contacted. The service-role key is read only from
the function's runtime environment; it must never appear in committed sources,
Android code, CI logs or example files.
"""

from __future__ import annotations

import re
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FUNCTION_DIR = ROOT / "supabase" / "functions" / "delete-account"
INDEX = FUNCTION_DIR / "index.ts"
LOGIC = FUNCTION_DIR / "logic.mjs"
NODE_TEST = FUNCTION_DIR / "tests" / "logic.test.mjs"


class DeletionFunctionContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.index = INDEX.read_text(encoding="utf-8")
        cls.logic = LOGIC.read_text(encoding="utf-8")

    def test_function_reads_service_role_only_from_runtime_environment(self) -> None:
        self.assertIn(
            'Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")',
            self.index,
            "the service-role key must come from the function environment",
        )
        self.assertIn('Deno.env.get("SUPABASE_ANON_KEY")', self.index)
        self.assertIn('Deno.env.get("SUPABASE_URL")', self.index)
        for path in (INDEX, LOGIC):
            text = path.read_text(encoding="utf-8")
            self.assertIsNone(
                re.search(r"eyJ[A-Za-z0-9_-]{20,}", text),
                f"{path.name} contains a JWT-shaped secret",
            )
            self.assertNotIn("-----BEGIN", text, path.name)
            self.assertNotIn("SUPABASE_SERVICE_ROLE_KEY=", text, path.name)

    def test_function_marks_closing_before_purging_and_deleting_identity(self) -> None:
        body = self.index[self.index.index("Deno.serve("):]
        begin = body.index('callServiceRpc("service_begin_account_deletion"')
        purge = body.index('callServiceRpc("service_purge_account_data"')
        delete_identity = body.index("deleteAuthIdentity(userId)")
        finish = body.index('callServiceRpc("service_finish_account_deletion"')
        self.assertLess(begin, purge)
        self.assertLess(purge, delete_identity)
        self.assertLess(delete_identity, finish)
        self.assertIn("status: \"completed\"", self.index)
        self.assertIn("auth_deleted", self.index)

    def test_function_is_configured_for_capability_status_retries(self) -> None:
        config = (ROOT / "supabase" / "config.jsonc").read_text(encoding="utf-8")
        self.assertIn('"delete-account"', config)
        self.assertIn('"verify_jwt": false', config)
        self.assertIn("capability-style status", config)

    def test_function_verifies_caller_and_recent_authentication(self) -> None:
        self.assertIn("/auth/v1/user", self.index)
        self.assertIn("isFreshAuthentication", self.index)
        self.assertIn("MAX_FRESH_AUTH_MS", self.index)
        self.assertIn("reauthentication_required", self.index)
        self.assertIn("session_expired", self.index)
        self.assertIn("request.headers.get(\"Authorization\")", self.index)

    def test_status_retry_is_capability_scoped_and_content_free(self) -> None:
        self.assertIn("service_get_account_deletion_status", self.index)
        self.assertIn("requestId", self.index)
        self.assertNotIn("access_token", self.index.lower())
        self.assertNotIn("refresh_token", self.index.lower())
        self.assertNotIn("email", self.index.lower())
        self.assertNotIn("jobs", self.index.lower())
        self.assertNotIn("steps", self.index.lower())

    def test_pure_logic_is_uuid_and_freshness_scoped(self) -> None:
        self.assertIn("isValidRequestId", self.logic)
        self.assertIn("isFreshAuthentication", self.logic)
        self.assertIn("receiptProvesDeletion", self.logic)
        self.assertIn("MAX_FRESH_AUTH_MS = 10 * 60 * 1000", self.logic)
        self.assertIn("purging", self.logic)
        self.assertIn("authDeleted", self.logic)

    def test_node_tests_exist_for_retry_and_freshness_rules(self) -> None:
        self.assertTrue(NODE_TEST.is_file())
        test_text = NODE_TEST.read_text(encoding="utf-8")
        self.assertIn("isFreshAuthentication", test_text)
        self.assertIn("receiptProvesDeletion", test_text)
        self.assertIn("parseRequest", test_text)
        self.assertIn("shouldFinalizeLocalCleanup", test_text)


class SecretBoundaryTest(unittest.TestCase):
    def test_no_service_role_reference_in_android_sources(self) -> None:
        pattern = re.compile(r"(SUPABASE_)?SERVICE_ROLE(_KEY)?|service_role", re.IGNORECASE)
        offenders = []
        for path in (ROOT / "app" / "src").rglob("*"):
            if not path.is_file():
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            if pattern.search(text):
                offenders.append(str(path.relative_to(ROOT)))
        self.assertEqual(offenders, [])

    def test_example_env_files_do_not_assign_service_role_values(self) -> None:
        for name in (".env.staging.example", ".env.production.example"):
            text = (ROOT / "supabase" / name).read_text(encoding="utf-8")
            self.assertNotIn("SUPABASE_SERVICE_ROLE_KEY", text, name)
            for line in text.splitlines():
                stripped = line.strip()
                if stripped.startswith("#") or "=" not in stripped:
                    continue
                self.assertNotIn("SERVICE_ROLE", stripped.split("=", 1)[0], name)

    def test_node_logic_suite_runs_without_a_hosted_project(self) -> None:
        try:
            result = subprocess.run(
                ["node", "--test", str(NODE_TEST)],
                cwd=str(FUNCTION_DIR),
                check=False,
                capture_output=True,
                text=True,
                timeout=60,
            )
        except FileNotFoundError:
            self.skipTest("node is not installed in this environment")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)

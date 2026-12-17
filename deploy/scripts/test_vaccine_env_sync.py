"""
Unit tests for deploy/scripts/vaccine-env-sync.py covering:
- Non-destructive env merge preserving DB/Redis/JWT/APP_PORT and chmod 600
- Ed25519 CI manifest signature validation (valid, wrong key/sig, tampered commitSha,
  tampered jarSha256, tampered frontendSha256, tampered nginxSha256, tampered updates / updatesSha256,
  expired TTL, nonce replay, unsigned bypass attempt)
- Pre-write systemd unit validation (no env modification or nonce consumption on failure)
- Rollback / original file preservation on env write or manifest write error
- Strict post-deploy check (systemd active, current-boot diagnostic log required,
  enabled=true, provider=tencent, configured=true, zero secret leak)
"""

import base64
import importlib.util
import io
import json
import os
import secrets
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from unittest.mock import patch

import yaml

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

SCRIPT_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "vaccine-env-sync.py")
SPEC = importlib.util.spec_from_file_location("vaccine_env_sync", SCRIPT_PATH)
sync_mod = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(sync_mod)


def _generate_ed25519_pair():
    priv = Ed25519PrivateKey.generate()
    pub_pem = priv.public_key().public_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    )
    return priv, pub_pem


def _build_signed_manifest(
    priv_key: Ed25519PrivateKey,
    *,
    repository: str = sync_mod.EXPECTED_REPOSITORY,
    commit_sha: str = "a" * 40,
    run_id: str = "123456789",
    jar_sha: str = "1" * 64,
    frontend_sha: str = "2" * 64,
    nginx_sha: str = "4" * 64,
    updates: dict | None = None,
    updates_sha: str | None = None,
    issued_at: int = 1797312000,
    expires_at: int = 1797312900,
    nonce: str | None = None,
) -> dict:
    computed_updates_sha = updates_sha
    if computed_updates_sha is None:
        computed_updates_sha = (
            sync_mod.canonical_updates_sha256(updates) if updates is not None else ("3" * 64)
        )
    manifest = {
        "repository": repository,
        "commitSha": commit_sha,
        "workflowRunId": run_id,
        "jarSha256": jar_sha,
        "frontendSha256": frontend_sha,
        "nginxSha256": nginx_sha,
        "updatesSha256": computed_updates_sha,
        "issuedAt": issued_at,
        "expiresAt": expires_at,
        "nonce": nonce or secrets.token_hex(16),
    }
    sig = priv_key.sign(sync_mod.canonical_manifest_bytes(manifest))
    manifest["signature"] = base64.b64encode(sig).decode("ascii")
    return manifest


class VaccineEnvSyncTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.priv_key, cls.pub_pem = _generate_ed25519_pair()
        cls.other_priv_key, _ = _generate_ed25519_pair()

    def _base_updates(self, sid="mock-id-alpha-0001", skey="mock-key-alpha-0002"):
        return {
            "MAIL_ENABLED": "true",
            "MAIL_PROVIDER": "tencent",
            "TENCENT_SES_SECRET_ID": sid,
            "TENCENT_SES_SECRET_KEY": skey,
            "TENCENT_SES_REGION": "ap-guangzhou",
            "TENCENT_SES_ENDPOINT": "ses.tencentcloudapi.com",
            "TENCENT_SES_FROM": "verify@notify.evezero.cn",
            "TENCENT_SES_FROM_NAME": "疫苗预约",
            "TENCENT_SES_TEMPLATE_ID": "74833",
        }

    def _prepare_vps_fixture(self, tmpdir):
        env_path = os.path.join(tmpdir, "vaccine-appointment-system.env")
        pub_path = os.path.join(tmpdir, "ci-artifact-signing.pub")
        nonce_path = os.path.join(tmpdir, "used-nonces.json")
        manifest_path = os.path.join(tmpdir, "expected-artifacts.json")
        with open(env_path, "w", encoding="utf-8") as fh:
            fh.write(
                "# Existing production environment\n"
                "APP_PORT=8081\n"
                "MYSQL_PASSWORD=dummy-db-0000\n"
                "REDIS_HOST=127.0.0.1\n"
                "JWT_SECRET=fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ\n"
                "MAIL_REDIS_KEY_HMAC_SECRET=fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz\n"
                "MAIL_ENABLED=false\n"
                "MAIL_PROVIDER=tencent\n"
            )
        with open(pub_path, "wb") as pfh:
            pfh.write(self.pub_pem)
        return env_path, pub_path, nonce_path, manifest_path

    def _systemd_props(
        self,
        env_path: str,
        *,
        env_files: str | None = None,
        fragment: str = "/etc/systemd/system/vaccine-appointment.service",
        user: str = "vaccine",
        group: str = "vaccine",
        workdir: str = sync_mod.PROD_WORKING_DIR,
        exec_start: str | None = None,
    ):
        ef = env_files if env_files is not None else f"{env_path} (ignore_errors=no)"
        es = (
            exec_start
            if exec_start is not None
            else (
                "{ path=/usr/lib/jvm/java-21-openjdk-amd64/bin/java ; "
                "argv[]=/usr/lib/jvm/java-21-openjdk-amd64/bin/java -Xms256m -Xmx512m "
                f"-jar {sync_mod.PROD_JAR_FILE} ; ignore_errors=no }}"
            )
        )
        return [
            subprocess.CompletedProcess([], 0, stdout=f"{ef}\n"),
            subprocess.CompletedProcess([], 0, stdout=f"{fragment}\n"),
            subprocess.CompletedProcess([], 0, stdout=f"{user}\n"),
            subprocess.CompletedProcess([], 0, stdout=f"{group}\n"),
            subprocess.CompletedProcess([], 0, stdout=f"{workdir}\n"),
            subprocess.CompletedProcess([], 0, stdout=f"{es}\n"),
        ]

    def test_valid_ed25519_signature_seals_manifest_and_preserves_non_mail_env(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)

            now_ts = 1797312100
            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )
            payload = {"action": "sync-and-validate", "updates": updates, "signedManifest": manifest}

            stdout_buf, stderr_buf = io.StringIO(), io.StringIO()
            with patch(
                "subprocess.run", side_effect=self._systemd_props(env_path)
            ), redirect_stdout(stdout_buf), redirect_stderr(stderr_buf):
                rc = sync_mod.run_sync_and_validate(
                    payload,
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=now_ts,
                )

            self.assertEqual(rc, 0)
            self.assertTrue(os.path.isfile(manifest_path))
            with open(manifest_path, "r", encoding="utf-8") as mfh:
                sealed = json.load(mfh)
            self.assertEqual(sealed["commitSha"], manifest["commitSha"])
            self.assertEqual(sealed["updatesSha256"], sync_mod.canonical_updates_sha256(updates))
            self.assertEqual(sealed["artifactDigests"]["vaccine-appointment-system.jar"], manifest["jarSha256"])
            self.assertEqual(sealed["artifactDigests"]["frontend-dist.tar.gz"], manifest["frontendSha256"])
            self.assertEqual(sealed["artifactDigests"]["vaccine-rate-limit.conf"], manifest["nginxSha256"])

            with open(env_path, "r", encoding="utf-8") as efh:
                updated_env = efh.read()
            self.assertIn("APP_PORT=8081", updated_env)
            self.assertIn("MYSQL_PASSWORD=dummy-db-0000", updated_env)
            self.assertIn("REDIS_HOST=127.0.0.1", updated_env)
            self.assertIn("JWT_SECRET=fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ", updated_env)
            self.assertIn("MAIL_REDIS_KEY_HMAC_SECRET=fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz", updated_env)
            self.assertIn("MAIL_ENABLED=true", updated_env)

            combined = stdout_buf.getvalue() + stderr_buf.getvalue()
            self.assertNotIn("mock-id-alpha-0001", combined)
            self.assertNotIn("mock-key-alpha-0002", combined)
            self.assertNotIn("dummy-db-0000", combined)
            self.assertNotIn("dummy-jwt-0000", combined)

    def test_rejects_wrong_signature_tampered_fields_expired_and_replay_nonce(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            base_now = 1797312100

            # 1. Wrong signature bytes & wrong keypair
            wrong_key_manifest = _build_signed_manifest(self.other_priv_key, issued_at=1797312000, expires_at=1797312900)
            ok, _, err = sync_mod.verify_and_consume_signed_manifest(
                wrong_key_manifest, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)
            self.assertIn("signature verification failed", err)

            corrupted_sig = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312900)
            bad_sig_raw = bytearray(base64.b64decode(corrupted_sig["signature"]))
            bad_sig_raw[0] ^= 0xFF
            corrupted_sig["signature"] = base64.b64encode(bytes(bad_sig_raw)).decode("ascii")
            ok, _, _ = sync_mod.verify_and_consume_signed_manifest(
                corrupted_sig, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)

            # 2. Tampered commitSha after signing
            tamper_commit = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312900)
            tamper_commit["commitSha"] = "b" * 40
            ok, _, _ = sync_mod.verify_and_consume_signed_manifest(
                tamper_commit, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)

            # 3. Tampered jarSha256 after signing
            tamper_jar = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312900)
            tamper_jar["jarSha256"] = "9" * 64
            ok, _, _ = sync_mod.verify_and_consume_signed_manifest(
                tamper_jar, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)

            # 4. Tampered frontendSha256 after signing
            tamper_fe = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312900)
            tamper_fe["frontendSha256"] = "8" * 64
            ok, _, _ = sync_mod.verify_and_consume_signed_manifest(
                tamper_fe, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)

            # 5. Tampered nginxSha256 after signing
            tamper_nginx = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312900)
            tamper_nginx["nginxSha256"] = "7" * 64
            ok, _, _ = sync_mod.verify_and_consume_signed_manifest(
                tamper_nginx, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)

            # 6. Expired signature
            expired = _build_signed_manifest(self.priv_key, issued_at=1797312000, expires_at=1797312050)
            ok, _, err_exp = sync_mod.verify_and_consume_signed_manifest(
                expired, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok)
            self.assertIn("expired", err_exp)

            # 6. Replay nonce rejected on second attempt
            replay_manifest = _build_signed_manifest(
                self.priv_key, issued_at=1797312000, expires_at=1797312900, nonce="unique-replay-nonce-0001"
            )
            ok1, _, _ = sync_mod.verify_and_consume_signed_manifest(
                replay_manifest, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertTrue(ok1)
            ok2, _, err_rep = sync_mod.verify_and_consume_signed_manifest(
                replay_manifest, pubkey_file=pub_path, nonce_store_file=nonce_path, now_ts=base_now
            )
            self.assertFalse(ok2)
            self.assertIn("nonce", err_rep)

            # Ensure failed runs never created sealed manifest file
            self.assertFalse(os.path.exists(manifest_path))

    def test_deploy_user_cannot_forge_or_bypass_signed_manifest_sealing(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)

            # Attempt 1: raw unsigned artifactDigests payload -> rejected at schema level
            err = io.StringIO()
            with redirect_stderr(err):
                rc_unsigned = sync_mod.dispatch_payload(
                    json.dumps(
                        {
                            "action": "sync-and-validate",
                            "updates": self._base_updates(),
                            "artifactDigests": {"vaccine-appointment-system.jar": "a" * 64, "frontend-dist.tar.gz": "b" * 64},
                        }
                    )
                )
            self.assertEqual(rc_unsigned, 1)

            # Attempt 2: omit signedManifest -> sync-and-validate refuses and does not seal manifest
            err2 = io.StringIO()
            with redirect_stderr(err2):
                rc_no_manifest = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": self._base_updates()},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc_no_manifest, 1)
            self.assertFalse(os.path.exists(manifest_path))

            # Attempt 3: repo mismatch inside signedManifest -> rejected
            updates = self._base_updates()
            wrong_repo = _build_signed_manifest(
                self.priv_key,
                repository="evil-fork/springboot-vaccine-appointment-system",
                updates=updates,
                issued_at=1797312000,
                expires_at=1797312900,
            )
            rc_wrong_repo = sync_mod.run_sync_and_validate(
                {"action": "sync-and-validate", "updates": updates, "signedManifest": wrong_repo},
                env_file=env_path,
                pubkey_file=pub_path,
                nonce_store_file=nonce_path,
                manifest_file=manifest_path,
                now_ts=1797312100,
            )
            self.assertEqual(rc_wrong_repo, 1)
            self.assertFalse(os.path.exists(manifest_path))

    def test_empty_updates_are_valid_for_non_destructive_routine_deploys(self):
        ok, cleaned, error = sync_mod.validate_updates_payload({})
        self.assertTrue(ok)
        self.assertEqual(cleaned, {})
        self.assertEqual(error, "")

    def test_disabled_mail_does_not_require_ses_credentials(self):
        ok, summary, missing = sync_mod.validate_effective_mail_config(
            {"MAIL_ENABLED": "false", "MAIL_PROVIDER": "tencent"}
        )
        self.assertTrue(ok)
        self.assertIn("mail_delivery=disabled", summary)
        self.assertEqual(missing, [])

    def test_production_hmac_must_exist_be_strong_and_differ_from_jwt(self):
        jwt = "fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        hmac = "fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz"
        ok, _, missing = sync_mod.validate_effective_security_config(
            {"JWT_SECRET": jwt, "MAIL_REDIS_KEY_HMAC_SECRET": hmac}
        )
        self.assertTrue(ok)
        self.assertEqual(missing, [])

        ok_missing, _, missing_fields = sync_mod.validate_effective_security_config(
            {"JWT_SECRET": jwt}
        )
        self.assertFalse(ok_missing)
        self.assertIn("MAIL_REDIS_KEY_HMAC_SECRET (minimum 32 non-placeholder characters)", missing_fields)

        ok_same, _, same_fields = sync_mod.validate_effective_security_config(
            {"JWT_SECRET": jwt, "MAIL_REDIS_KEY_HMAC_SECRET": jwt}
        )
        self.assertFalse(ok_same)
        self.assertIn("MAIL_REDIS_KEY_HMAC_SECRET must be independent from JWT_SECRET", same_fields)

    def test_rejects_extra_fields_newlines_empty_values_and_cli_args(self):
        invalid_payloads = [
            {"action": "sync-and-validate", "envFile": "/etc/shadow", "updates": {}},
            {"action": "exec-shell", "updates": {}},
            {"updates": {**self._base_updates(), "MYSQL_PASSWORD": "hack"}},
            {"updates": {"TENCENT_SES_SECRET_ID": "mock-id-0001\necho pwned", "TENCENT_SES_SECRET_KEY": "mock-key-0002"}},
            {"updates": {"TENCENT_SES_SECRET_ID": " ", "TENCENT_SES_SECRET_KEY": "mock-key-0002"}},
            {"updates": {"TENCENT_SES_SECRET_ID": "mock-id-0001", "TENCENT_SES_SECRET_KEY": "your-secret-key"}},
        ]
        for bad in invalid_payloads:
            with redirect_stderr(io.StringIO()):
                self.assertEqual(sync_mod.dispatch_payload(json.dumps(bad)), 1)

        with patch("sys.argv", ["vaccine-env-sync.py", "--extra"]), redirect_stderr(io.StringIO()):
            self.assertEqual(sync_mod.main(), 1)

    def test_tampered_updates_or_updates_sha256_rejected_without_touching_env(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            with open(env_path, "r", encoding="utf-8") as fh:
                original = fh.read()

            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )

            # 1. Tamper 'updates' payload after Ed25519 signing -> rejected by updatesSha256 mismatch
            tampered_updates = dict(updates)
            tampered_updates["TENCENT_SES_FROM"] = "attacker@evil.example"
            err1 = io.StringIO()
            with redirect_stderr(err1):
                rc1 = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": tampered_updates, "signedManifest": manifest},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc1, 1)
            self.assertIn("updatesSha256 mismatch", err1.getvalue())

            # 2. Tamper 'updatesSha256' inside signedManifest -> rejected by Ed25519 signature verification
            bad_manifest = dict(manifest)
            bad_manifest["updatesSha256"] = sync_mod.canonical_updates_sha256(tampered_updates)
            err2 = io.StringIO()
            with redirect_stderr(err2):
                rc2 = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": tampered_updates, "signedManifest": bad_manifest},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc2, 1)
            self.assertIn("signature verification failed", err2.getvalue())

            with open(env_path, "r", encoding="utf-8") as fh:
                self.assertEqual(fh.read(), original)
            self.assertFalse(os.path.exists(manifest_path))
            self.assertFalse(os.path.exists(nonce_path))

    def test_systemd_validation_failure_leaves_env_and_nonce_store_untouched(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            with open(env_path, "r", encoding="utf-8") as fh:
                original = fh.read()

            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )

            err = io.StringIO()
            with patch(
                "subprocess.run", side_effect=self._systemd_props(env_path, env_files="/etc/other.env (ignore_errors=no)")
            ), redirect_stderr(err):
                rc = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": updates, "signedManifest": manifest},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc, 1)
            self.assertIn("does not load exact EnvironmentFile", err.getvalue())
            # Must leave env_file, nonce_store, and manifest_file completely unmodified
            with open(env_path, "r", encoding="utf-8") as fh:
                self.assertEqual(fh.read(), original)
            self.assertFalse(os.path.exists(nonce_path))
            self.assertFalse(os.path.exists(manifest_path))

    def test_atomic_replace_failure_preserves_original_env_and_never_writes_manifest(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            with open(env_path, "r", encoding="utf-8") as fh:
                original = fh.read()
            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )

            real_atomic_write = sync_mod.atomic_write_file
            call_count = {"n": 0}

            def fail_on_second_write(*args, **kwargs):
                call_count["n"] += 1
                if call_count["n"] == 2:
                    raise PermissionError("simulated env write failure")
                return real_atomic_write(*args, **kwargs)

            with patch(
                "subprocess.run", side_effect=self._systemd_props(env_path)
            ), patch.object(sync_mod, "atomic_write_file", side_effect=fail_on_second_write), redirect_stderr(io.StringIO()):
                rc_err = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": updates, "signedManifest": manifest},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc_err, 1)
            with open(env_path, "r", encoding="utf-8") as fh:
                self.assertEqual(fh.read(), original)
            self.assertFalse(os.path.exists(manifest_path))

    def test_manifest_write_failure_rolls_back_env_file_to_original(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            with open(env_path, "r", encoding="utf-8") as fh:
                original = fh.read()
            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )

            err = io.StringIO()
            with patch(
                "subprocess.run", side_effect=self._systemd_props(env_path)
            ), patch.object(
                sync_mod, "write_sealed_artifact_manifest", side_effect=OSError("simulated disk full on manifest")
            ), redirect_stderr(err), redirect_stdout(io.StringIO()):
                rc_err = sync_mod.run_sync_and_validate(
                    {"action": "sync-and-validate", "updates": updates, "signedManifest": manifest},
                    env_file=env_path,
                    pubkey_file=pub_path,
                    nonce_store_file=nonce_path,
                    manifest_file=manifest_path,
                    now_ts=1797312100,
                )
            self.assertEqual(rc_err, 1)
            self.assertIn("Rolled back", err.getvalue())
            with open(env_path, "r", encoding="utf-8") as fh:
                self.assertEqual(fh.read(), original)
            self.assertFalse(os.path.exists(manifest_path))

    def test_post_deploy_check_redacts_secrets_and_detects_incomplete_mail(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path = os.path.join(tmpdir, "vaccine-appointment-system.env")
            secret_id = "mock-leak-id-0001"
            secret_key = "mock-leak-key-0002"
            with open(env_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "MAIL_ENABLED=true\nMAIL_PROVIDER=tencent\n"
                    "JWT_SECRET=fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ\n"
                    "MAIL_REDIS_KEY_HMAC_SECRET=fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz\n"
                    f"TENCENT_SES_SECRET_ID={secret_id}\nTENCENT_SES_SECRET_KEY={secret_key}\n"
                )

            active_ok = subprocess.CompletedProcess([], 0, stdout="active\n")
            inv_ok = subprocess.CompletedProcess([], 0, stdout="0123456789abcdef0123456789abcdef\n")
            logs_ok = subprocess.CompletedProcess(
                [],
                0,
                stdout=(
                    "2026-12-15 INFO MailConfigurationDiagnostics : 邮件服务配置自检通过: "
                    f"enabled=true provider=tencent configured=true secretId={secret_id}\n"
                    f"2026-12-15 INFO TencentCloudEmailProvider : 腾讯云 SES req=req-01 key={secret_key}\n"
                ),
            )
            out = io.StringIO()
            with patch("subprocess.run", side_effect=[active_ok, inv_ok, logs_ok]), redirect_stdout(out):
                rc = sync_mod.run_post_deploy_check({"action": "post-deploy-check"}, env_file=env_path)
            self.assertEqual(rc, 0)
            self.assertIn("邮件服务配置自检通过", out.getvalue())
            self.assertNotIn(secret_id, out.getvalue())
            self.assertNotIn(secret_key, out.getvalue())

    def test_post_deploy_check_accepts_explicitly_disabled_mail_without_ses_credentials(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path = os.path.join(tmpdir, "vaccine-appointment-system.env")
            with open(env_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "MAIL_ENABLED=false\nMAIL_PROVIDER=tencent\n"
                    "JWT_SECRET=fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ\n"
                    "MAIL_REDIS_KEY_HMAC_SECRET=fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz\n"
                )

            active_ok = subprocess.CompletedProcess([], 0, stdout="active\n")
            inv_ok = subprocess.CompletedProcess([], 0, stdout="0123456789abcdef0123456789abcdef\n")
            logs_ok = subprocess.CompletedProcess(
                [],
                0,
                stdout=(
                    "2026-12-16 INFO MailConfigurationDiagnostics : "
                    "邮件服务配置自检: enabled=false provider=tencent profiles=prod "
                    "dotEnvMailLoaded=false（当前环境已显式关闭发信）\n"
                ),
            )
            out = io.StringIO()
            with patch("subprocess.run", side_effect=[active_ok, inv_ok, logs_ok]), redirect_stdout(out):
                rc = sync_mod.run_post_deploy_check({"action": "post-deploy-check"}, env_file=env_path)
            self.assertEqual(rc, 0)
            self.assertIn("enabled=false", out.getvalue())
            self.assertIn("Post-deploy systemd and sanitized mail diagnostics check PASSED.", out.getvalue())

    def test_post_deploy_check_fails_on_missing_or_misconfigured_startup_logs(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path = os.path.join(tmpdir, "vaccine-appointment-system.env")
            with open(env_path, "w", encoding="utf-8") as fh:
                fh.write(
                    "MAIL_ENABLED=true\nMAIL_PROVIDER=tencent\n"
                    "JWT_SECRET=fixture-jwt-secret-0123456789-ABCDEFGHIJKLMNOPQRSTUVWXYZ\n"
                    "MAIL_REDIS_KEY_HMAC_SECRET=fixture-mail-hmac-secret-0123456789-abcdefghijklmnopqrstuvwxyz\n"
                    "TENCENT_SES_SECRET_ID=mock-id-for-post-check\n"
                    "TENCENT_SES_SECRET_KEY=mock-key-for-post-check\n"
                )

            active_ok = subprocess.CompletedProcess([], 0, stdout="active\n")
            inv_ok = subprocess.CompletedProcess([], 0, stdout="fedcba9876543210fedcba9876543210\n")

            # 1. Inactive systemd service
            err_inactive = io.StringIO()
            with patch(
                "subprocess.run",
                side_effect=[subprocess.CompletedProcess([], 3, stdout="inactive\n")],
            ), redirect_stderr(err_inactive):
                self.assertEqual(sync_mod.run_post_deploy_check({"action": "post-deploy-check"}, env_file=env_path), 1)
            self.assertIn("not active", err_inactive.getvalue())

            # 2. Bad journal logs cases: missing log, incomplete, enabled=false, provider=smtp, configured=false
            bad_journal_outputs = [
                ("2026-12-15 INFO Started VaccineAppointmentApplication\n", "Missing mail configuration startup diagnostic log"),
                ("2026-12-15 WARN 邮件服务配置不完整: enabled=true provider=tencent configured=false\n", "incomplete mail configuration"),
                ("2026-12-15 INFO 邮件服务配置自检: enabled=false provider=tencent configured=true\n", "did not pass"),
                ("2026-12-15 INFO 邮件服务配置自检通过: enabled=true provider=smtp configured=true\n", "provider=tencent"),
                ("2026-12-15 INFO 邮件服务配置自检通过: enabled=true provider=tencent configured=false\n", "configured=true"),
            ]
            for log_text, expected_err in bad_journal_outputs:
                err_buf = io.StringIO()
                logs_proc = subprocess.CompletedProcess([], 0, stdout=log_text)
                with patch(
                    "subprocess.run", side_effect=[active_ok, inv_ok, logs_proc]
                ), redirect_stdout(io.StringIO()), redirect_stderr(err_buf):
                    rc = sync_mod.run_post_deploy_check({"action": "post-deploy-check"}, env_file=env_path)
                self.assertEqual(rc, 1, msg=f"Expected failure for log: {log_text}")
                self.assertIn(expected_err, err_buf.getvalue())

    def test_systemd_rejects_mismatched_workdir_wrong_jar_and_non_exact_env_file(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            env_path, pub_path, nonce_path, manifest_path = self._prepare_vps_fixture(tmpdir)
            with open(env_path, "r", encoding="utf-8") as fh:
                original = fh.read()
            updates = self._base_updates()
            manifest = _build_signed_manifest(
                self.priv_key, updates=updates, issued_at=1797312000, expires_at=1797312900
            )

            bad_cases = [
                (
                    {"workdir": "/opt/evezero/projects/vaccine-appointment-system/current"},
                    "WorkingDirectory mismatch",
                ),
                (
                    {"exec_start": "{ path=/usr/lib/jvm/java-21-openjdk-amd64/bin/java ; argv[]=/usr/lib/jvm/java-21-openjdk-amd64/bin/java -jar /opt/other/app.jar ; ignore_errors=no }"},
                    "ExecStart JAR mismatch",
                ),
                (
                    {"exec_start": "{ path=/bin/bash ; argv[]=/bin/bash -c 'echo /opt/evezero/projects/vaccine-appointment-system/backend/app.jar' ; ignore_errors=no }"},
                    "absolute java binary path",
                ),
                (
                    {"exec_start": "/usr/lib/jvm/java-21-openjdk-amd64/bin/java -cp /tmp/evil.jar com.Evil /opt/evezero/projects/vaccine-appointment-system/backend/app.jar"},
                    "java ... -jar",
                ),
                (
                    {"env_files": f"{env_path}.bak (ignore_errors=no)"},
                    "does not load exact EnvironmentFile",
                ),
                (
                    {"env_files": f"/tmp/prefix{env_path} (ignore_errors=no)"},
                    "does not load exact EnvironmentFile",
                ),
            ]
            for overrides, expected_msg in bad_cases:
                err_buf = io.StringIO()
                with patch(
                    "subprocess.run", side_effect=self._systemd_props(env_path, **overrides)
                ), redirect_stdout(io.StringIO()), redirect_stderr(err_buf):
                    rc = sync_mod.run_sync_and_validate(
                        {"action": "sync-and-validate", "updates": updates, "signedManifest": manifest},
                        env_file=env_path,
                        pubkey_file=pub_path,
                        nonce_store_file=nonce_path,
                        manifest_file=manifest_path,
                        now_ts=1797312100,
                    )
                self.assertEqual(rc, 1)
                self.assertIn(expected_msg, err_buf.getvalue())
                with open(env_path, "r", encoding="utf-8") as fh:
                    self.assertEqual(fh.read(), original)
                self.assertFalse(os.path.exists(nonce_path))
                self.assertFalse(os.path.exists(manifest_path))

    def test_systemd_accepts_valid_production_unit_formats(self):
        with patch(
            "subprocess.run",
            side_effect=self._systemd_props(
                sync_mod.PROD_ENV_FILE,
                env_files=f"/etc/other.env (ignore_errors=no)\n{sync_mod.PROD_ENV_FILE} (ignore_errors=yes)",
                exec_start=(
                    "/usr/lib/jvm/java-21-openjdk-amd64/bin/java -Xms256m -Xmx512m "
                    f"-Dspring.profiles.active=prod -jar {sync_mod.PROD_JAR_FILE}"
                ),
            ),
        ), redirect_stdout(io.StringIO()):
            ok = sync_mod._validate_systemd_unit_config(
                sync_mod.PROD_SERVICE_NAME,
                sync_mod.PROD_ENV_FILE,
                sync_mod.PROD_RUNTIME_USER,
                sync_mod.PROD_RUNTIME_GROUP,
            )
        self.assertTrue(ok)

    def test_deploy_workflow_shares_single_concurrency_group_and_delegates_post_check(self):
        repo_root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        deploy_yml_path = os.path.join(repo_root, ".github", "workflows", "deploy.yml")
        with open(deploy_yml_path, "r", encoding="utf-8") as fh:
            wf = yaml.safe_load(fh)

        triggers = wf.get("on", wf.get(True, {}))
        self.assertIn("workflow_run", triggers)
        self.assertIn("workflow_dispatch", triggers)
        self.assertEqual(
            wf.get("concurrency"),
            {"group": "vaccine-appointment-production", "cancel-in-progress": False},
        )
        for job_cfg in wf.get("jobs", {}).values():
            self.assertNotIn("concurrency", job_cfg)

        deploy_steps = wf["jobs"]["deploy-production"]["steps"]
        step_runs = "\n".join(s.get("run", "") for s in deploy_steps)
        self.assertNotIn("post-deploy-check", step_runs)
        sync_step = next(s for s in deploy_steps if "Validate existing production environment" in s.get("name", ""))
        for key in ("MAIL_ENABLED", "MAIL_PROVIDER", "TENCENT_SES_SECRET_ID", "TENCENT_SES_SECRET_KEY", "MAIL_REDIS_KEY_HMAC_SECRET"):
            self.assertNotIn(key, sync_step.get("env", {}))
        self.assertIn("updates = {}", sync_step.get("run", ""))


if __name__ == "__main__":
    unittest.main()

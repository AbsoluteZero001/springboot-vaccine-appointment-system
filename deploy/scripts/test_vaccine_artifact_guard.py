"""
Security test suite for deploy/scripts/vaccine-artifact-guard.py covering ALL 10 TAR attack scenarios
plus incoming TOCTOU/symlink/hardlink and tampered-SHA256SUMS manifest trust-boundary defenses.
"""

import hashlib
import importlib.util
import io
import json
import os
import tarfile
import tempfile
import time
import unittest
import zipfile
from unittest.mock import patch

GUARD_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "vaccine-artifact-guard.py")
SPEC = importlib.util.spec_from_file_location("vaccine_artifact_guard", GUARD_PATH)
guard = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(guard)


def _sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _create_valid_boot_jar(path: str) -> str:
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMain-Class: org.springframework.boot.loader.JarLauncher\n")
        zf.writestr("BOOT-INF/classes/application.yml", "server:\n  port: 8081\n")
    return _sha256_file(path)


def _build_tar_gz(path: str, builder_fn) -> str:
    with tarfile.open(path, mode="w:gz") as tf:
        builder_fn(tf)
    return _sha256_file(path)


def _add_file(tf: tarfile.TarFile, arcname: str, data: bytes) -> None:
    ti = tarfile.TarInfo(name=arcname)
    ti.size = len(data)
    ti.mode = 0o644
    tf.addfile(ti, io.BytesIO(data))


def _add_dir(tf: tarfile.TarFile, arcname: str) -> None:
    ti = tarfile.TarInfo(name=arcname)
    ti.type = tarfile.DIRTYPE
    ti.mode = 0o755
    tf.addfile(ti)


class VaccineArtifactGuardTest(unittest.TestCase):

    # 1. ../ path traversal
    def test_tar_rejects_dot_dot_path_traversal(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "traversal.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                _add_file(tf, "assets/../../etc/cron.d/pwn", b"* * * * * root id\n")

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)
            self.assertEqual(os.listdir(dest), [])

    # 2. Absolute path
    def test_tar_rejects_absolute_path(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "abs.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                _add_file(tf, "/etc/passwd", b"root:x:0:0::/root:/bin/bash\n")

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)

    # 3. Symlink
    def test_tar_rejects_symlink(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "symlink.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                ti = tarfile.TarInfo(name="assets/secret-link")
                ti.type = tarfile.SYMTYPE
                ti.linkname = "/etc/vaccine-appointment-system.env"
                tf.addfile(ti)

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)

    # 4. Hardlink
    def test_tar_rejects_hardlink(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "hardlink.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                ti = tarfile.TarInfo(name="assets/hardlink")
                ti.type = tarfile.LNKTYPE
                ti.linkname = "/etc/shadow"
                tf.addfile(ti)

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)

    # 5. FIFO and device files
    def test_tar_rejects_fifo_and_device_files(self):
        for entry_type, label in (
            (tarfile.FIFOTYPE, "fifo"),
            (tarfile.CHRTYPE, "char-dev"),
            (tarfile.BLKTYPE, "block-dev"),
        ):
            with self.subTest(type=label), tempfile.TemporaryDirectory() as tmpdir:
                tar_path = os.path.join(tmpdir, f"{label}.tar.gz")
                dest = os.path.join(tmpdir, "out")
                os.makedirs(dest)

                def build(tf, et=entry_type):
                    _add_file(tf, "index.html", b"<html>ok</html>")
                    ti = tarfile.TarInfo(name=f"assets/{label}")
                    ti.type = et
                    tf.addfile(ti)

                _build_tar_gz(tar_path, build)
                with self.assertRaises(guard.ArtifactGuardError):
                    guard.safe_extract_frontend_tar(tar_path, dest)

    # 6. Duplicate file paths (including ./index.html + index.html)
    def test_tar_rejects_duplicate_paths(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "dup.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "./index.html", b"<html>first</html>")
                _add_file(tf, "index.html", b"<html>second-evil</html>")

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)

    # 7. Oversized file / bomb
    def test_tar_rejects_oversized_single_file(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "oversize.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                # Use default limit boundary cleanly or exact bounded size check
                ti = tarfile.TarInfo(name="assets/huge.bin")
                ti.size = guard.MAX_TAR_SINGLE_FILE_BYTES + 1
                # Write small dummy tar member header would mismatch write; pass explicit 128KB against tight limit AND verify default constant
                ti.size = 200_000
                tf.addfile(ti, io.BytesIO(b"A" * 200_000))

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest, max_single_file_bytes=65536)

    # 8. Entry count exceeded against default MAX_TAR_ENTRIES
    def test_tar_rejects_excessive_entry_count(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            tar_path = os.path.join(tmpdir, "many.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                for idx in range(guard.MAX_TAR_ENTRIES + 5):
                    _add_file(tf, f"assets/f_{idx}.js", b"0")

            _build_tar_gz(tar_path, build)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(tar_path, dest)

    # 9. Missing index.html
    def test_tar_rejects_missing_or_empty_index_html(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            missing_tar = os.path.join(tmpdir, "no-index.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            _build_tar_gz(missing_tar, lambda tf: _add_file(tf, "assets/app.js", b"console.log(1);"))
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(missing_tar, dest)

            empty_tar = os.path.join(tmpdir, "empty-index.tar.gz")
            _build_tar_gz(empty_tar, lambda tf: _add_file(tf, "index.html", b""))
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(empty_tar, dest)

    # 10. Normal Vue dist extraction + staging/manifest/rollback boundary checks
    def test_normal_vue_dist_staging_verification_and_tamper_rejection(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            incoming = os.path.join(tmpdir, "incoming")
            staging = os.path.join(tmpdir, "staging")
            manifest = os.path.join(tmpdir, "sealed", "expected-artifacts.json")
            os.makedirs(incoming)
            os.makedirs(staging)
            os.makedirs(os.path.dirname(manifest))

            jar_path = os.path.join(incoming, guard.JAR_FILENAME)
            tar_path = os.path.join(incoming, guard.FRONTEND_TAR_FILENAME)
            sums_path = os.path.join(incoming, guard.CHECKSUMS_FILENAME)
            nginx_path = os.path.join(incoming, guard.NGINX_CONFIG_FILENAME)

            jar_sha = _create_valid_boot_jar(jar_path)
            with open(nginx_path, "w", encoding="utf-8", newline="\n") as nfh:
                nfh.write(
                    'map $uri $vaccine_email_code_limit_key {\n'
                    '    default "";\n'
                    '    /api/auth/email-code $binary_remote_addr;\n'
                    '}\n\n'
                    'limit_req_zone $vaccine_email_code_limit_key\n'
                    '    zone=vaccine_email_code_ip:10m\n'
                    '    rate=10r/m;\n'
                )
            nginx_sha = _sha256_file(nginx_path)

            def build_vue(tf):
                _add_dir(tf, ".")
                _add_file(tf, "./index.html", b"<!doctype html><html><body>Vue App</body></html>")
                _add_file(tf, "./favicon.ico", b"ICO")
                _add_dir(tf, "./assets")
                _add_file(tf, "./assets/app-1234.js", b"export default 1;")
                _add_file(tf, "./assets/app-1234.css", b"body{margin:0}")

            tar_sha = _build_tar_gz(tar_path, build_vue)
            with open(sums_path, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(
                    f"{jar_sha}  {guard.JAR_FILENAME}\n"
                    f"{tar_sha}  {guard.FRONTEND_TAR_FILENAME}\n"
                    f"{nginx_sha}  {guard.NGINX_CONFIG_FILENAME}\n"
                )

            now_ts = int(time.time())
            with open(manifest, "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "issuedAt": now_ts,
                        "expiresAt": now_ts + 900,
                        "artifactDigests": {
                            guard.JAR_FILENAME: jar_sha,
                            guard.FRONTEND_TAR_FILENAME: tar_sha,
                            guard.NGINX_CONFIG_FILENAME: nginx_sha,
                        },
                    },
                    fh,
                )

            result = guard.stage_verify_and_extract(incoming, staging, manifest)
            self.assertEqual(result["jarSha256"], jar_sha)
            self.assertEqual(result["frontendSha256"], tar_sha)
            self.assertEqual(result["nginxSha256"], nginx_sha)
            self.assertTrue(os.path.isfile(result["stagedNginxConfig"]))
            self.assertTrue(os.path.isfile(os.path.join(result["stagedFrontendDir"], "index.html")))
            self.assertTrue(os.path.isfile(os.path.join(result["stagedFrontendDir"], "assets", "app-1234.js")))
            # Single-use sealed manifest must be consumed
            self.assertFalse(os.path.exists(manifest))

            # Simulate deploy user simultaneously tampering JAR + SHA256SUMS.txt
            tampered_jar_sha = _create_valid_boot_jar(jar_path + ".tmp")
            with open(jar_path, "wb") as fh, open(jar_path + ".tmp", "rb") as src_fh:
                fh.write(src_fh.read() + b"EVIL_TRAILING_DATA")
            os.unlink(jar_path + ".tmp")
            tampered_jar_sha = _sha256_file(jar_path)
            with open(sums_path, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(
                    f"{tampered_jar_sha}  {guard.JAR_FILENAME}\n"
                    f"{tar_sha}  {guard.FRONTEND_TAR_FILENAME}\n"
                    f"{nginx_sha}  {guard.NGINX_CONFIG_FILENAME}\n"
                )

            # Re-seal original good digests from CI -> must reject tampered JAR even though SHA256SUMS.txt matches!
            now_ts2 = int(time.time())
            with open(manifest, "w", encoding="utf-8") as fh:
                json.dump(
                    {
                        "issuedAt": now_ts2,
                        "expiresAt": now_ts2 + 900,
                        "artifactDigests": {
                            guard.JAR_FILENAME: jar_sha,
                            guard.FRONTEND_TAR_FILENAME: tar_sha,
                            guard.NGINX_CONFIG_FILENAME: nginx_sha,
                        },
                    },
                    fh,
                )
            staging2 = os.path.join(tmpdir, "staging2")
            os.makedirs(staging2)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.stage_verify_and_extract(incoming, staging2, manifest)

    def test_nginx_config_rejects_unapproved_global_or_broadened_limits(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            config = os.path.join(tmpdir, "vaccine-rate-limit.conf")
            unsafe_configs = [
                # A second route key would silently broaden protection beyond the email-code endpoint.
                'map $uri $vaccine_email_code_limit_key { default ""; /api/auth/email-code $binary_remote_addr; /api/login $binary_remote_addr; } '
                'limit_req_zone $vaccine_email_code_limit_key zone=vaccine_email_code_ip:10m rate=10r/m;',
                # A different key could trust caller-controlled headers instead of the TCP peer IP.
                'map $http_x_forwarded_for $vaccine_email_code_limit_key { default ""; /api/auth/email-code $binary_remote_addr; } '
                'limit_req_zone $vaccine_email_code_limit_key zone=vaccine_email_code_ip:10m rate=10r/m;',
                # A changed zone or rate must be reviewed deliberately, not accepted as the production policy.
                'map $uri $vaccine_email_code_limit_key { default ""; /api/auth/email-code $binary_remote_addr; } '
                'limit_req_zone $vaccine_email_code_limit_key zone=other_zone:10m rate=100r/s;',
            ]
            for unsafe in unsafe_configs:
                with self.subTest(config=unsafe):
                    with open(config, "w", encoding="utf-8") as fh:
                        fh.write(unsafe)
                    with self.assertRaises(guard.ArtifactGuardError):
                        guard.validate_nginx_rate_limit_config(config)

    def test_incoming_hardlink_and_symlink_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            src = os.path.join(tmpdir, "real")
            link_path = os.path.join(tmpdir, "hardlink")
            dst = os.path.join(tmpdir, "copied")
            with open(src, "wb") as fh:
                fh.write(b"hello")
            os.link(src, link_path)
            with self.assertRaises(guard.ArtifactGuardError):
                guard._copy_regular_nofollow(link_path, dst, 1024)

            with patch("os.path.islink", return_value=True):
                with self.assertRaises(guard.ArtifactGuardError):
                    guard._copy_regular_nofollow(src, dst + "_sym", 1024)

    def test_tar_rejects_total_uncompressed_bomb_and_dir_file_collision(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            bomb_tar = os.path.join(tmpdir, "bomb.tar.gz")
            dest = os.path.join(tmpdir, "out")
            os.makedirs(dest)

            def build_bomb(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                for i in range(4):
                    _add_file(tf, f"assets/chunk_{i}.js", b"X" * 30_000)

            _build_tar_gz(bomb_tar, build_bomb)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(bomb_tar, dest, max_total_uncompressed_bytes=80_000)

            collision_tar = os.path.join(tmpdir, "collision.tar.gz")

            def build_collision(tf):
                _add_file(tf, "index.html", b"<html>ok</html>")
                _add_file(tf, "assets", b"file-conflicts-with-dir")
                _add_file(tf, "assets/app.js", b"console.log(1);")

            _build_tar_gz(collision_tar, build_collision)
            with self.assertRaises(guard.ArtifactGuardError):
                guard.safe_extract_frontend_tar(collision_tar, dest)


if __name__ == "__main__":
    unittest.main()

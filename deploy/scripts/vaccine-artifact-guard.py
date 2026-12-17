#!/usr/bin/env python3
"""
Root-only deployment artifact guard & strict TAR archive extractor.

Install on VPS once by root administrator:
  sudo install -o root -g root -m 0700 deploy/scripts/vaccine-artifact-guard.py /usr/local/sbin/vaccine-artifact-guard.py

Security guarantees against deploy-writable incoming/ trust boundary risks:
1. Snapshot-copies incoming artifacts into a root-exclusive staging directory using
   O_RDONLY | O_NOFOLLOW + fstat (regular file only, st_nlink == 1, bounded size), preventing
   TOCTOU replacement races, symlink reads, hardlink abuse, and sparse-file disk exhaustion.
2. Parses SHA256SUMS.txt strictly (allowing only the two expected release filenames) and
   verifies digests against BOTH SHA256SUMS.txt AND the root-sealed expected manifest written
   by /usr/local/sbin/vaccine-env-sync.py via GitHub Actions SSH STDIN, preventing a compromised
   deploy user from forging JAR + TAR + SHA256SUMS.txt simultaneously.
3. Validates JAR zip integrity & absence of ../ zip-slip paths before installation.
4. Validates & extracts frontend-dist.tar.gz purely in Python with bounded streaming reads — never
   relying on GNU tar flags alone — blocking ../ traversal, absolute paths, symlinks, hardlinks,
   FIFOs/devices, duplicate paths, oversized files/bombs, excessive entry counts, and missing
   index.html.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import posixpath
import re
import stat
import sys
import tarfile
import time
import zipfile
from typing import Dict, List, Optional, Set, Tuple

DEFAULT_INCOMING_DIR = "/opt/evezero/projects/vaccine-appointment-system/incoming"
DEFAULT_MANIFEST_FILE = "/var/lib/vaccine-deploy/expected-artifacts.json"
MANIFEST_MAX_AGE_SECONDS = 1800

JAR_FILENAME = "vaccine-appointment-system.jar"
FRONTEND_TAR_FILENAME = "frontend-dist.tar.gz"
NGINX_CONFIG_FILENAME = "vaccine-rate-limit.conf"
CHECKSUMS_FILENAME = "SHA256SUMS.txt"

MAX_JAR_BYTES = 256 * 1024 * 1024        # 256 MiB
MAX_TAR_COMPRESSED_BYTES = 32 * 1024 * 1024  # 32 MiB
MAX_CHECKSUMS_BYTES = 4096
MAX_NGINX_CONFIG_BYTES = 16 * 1024

MAX_TAR_ENTRIES = 500
MAX_TAR_SINGLE_FILE_BYTES = 16 * 1024 * 1024  # 16 MiB
MAX_TAR_TOTAL_UNCOMPRESSED_BYTES = 64 * 1024 * 1024  # 64 MiB
MAX_PATH_DEPTH = 10

HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
NGINX_RATE_LIMIT_CONFIG_RE = re.compile(
    r'\s*map\s+\$uri\s+\$vaccine_email_code_limit_key\s*\{\s*'
    r'default\s+"";\s*/api/auth/email-code\s+\$binary_remote_addr;\s*\}\s*'
    r'limit_req_zone\s+\$vaccine_email_code_limit_key\s+'
    r'zone=vaccine_email_code_ip:10m\s+rate=10r/m;\s*',
    re.DOTALL,
)
CHECKSUM_LINE_RE = re.compile(r"^([0-9a-f]{64})  ([^\s/\\]+)$")


class ArtifactGuardError(Exception):
    """Raised when an incoming artifact, manifest, JAR, or TAR archive fails security checks."""


def _copy_regular_nofollow(
    src_path: str,
    dst_path: str,
    max_bytes: int,
) -> str:
    """Safely open source with O_NOFOLLOW, verify regular nlink==1 inode, copy bounded bytes, return SHA256."""
    open_flags = os.O_RDONLY
    if hasattr(os, "O_NOFOLLOW"):
        open_flags |= os.O_NOFOLLOW

    # Double-check symlink before open (important on platforms without O_NOFOLLOW)
    if os.path.islink(src_path):
        raise ArtifactGuardError(f"Refusing symlink in incoming directory: {os.path.basename(src_path)}")

    try:
        src_fd = os.open(src_path, open_flags)
    except OSError as exc:
        raise ArtifactGuardError(f"Cannot safely open {src_path}: {exc}") from exc

    hasher = hashlib.sha256()
    total = 0
    try:
        st = os.fstat(src_fd)
        if not stat.S_ISREG(st.st_mode):
            raise ArtifactGuardError(f"Incoming artifact is not a regular file: {os.path.basename(src_path)}")
        if st.st_nlink != 1:
            raise ArtifactGuardError(
                f"Refusing hard-linked incoming artifact (nlink={st.st_nlink}): {os.path.basename(src_path)}"
            )
        if st.st_size > max_bytes:
            raise ArtifactGuardError(
                f"Incoming file {os.path.basename(src_path)} size {st.st_size} exceeds limit {max_bytes}."
            )

        dst_flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
        if hasattr(os, "O_NOFOLLOW"):
            dst_flags |= os.O_NOFOLLOW
        dst_fd = os.open(dst_path, dst_flags, 0o600)
        try:
            with os.fdopen(src_fd, "rb", closefd=False) as src_fh, os.fdopen(dst_fd, "wb") as dst_fh:
                while True:
                    chunk = src_fh.read(65536)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > max_bytes:
                        raise ArtifactGuardError(
                            f"Incoming file {os.path.basename(src_path)} exceeded max allowed bytes {max_bytes}."
                        )
                    hasher.update(chunk)
                    dst_fh.write(chunk)
                dst_fh.flush()
                os.fsync(dst_fh.fileno())
        except Exception:
            if os.path.exists(dst_path):
                os.unlink(dst_path)
            raise
    finally:
        os.close(src_fd)

    return hasher.hexdigest()


def parse_strict_checksums_file(checksums_text: str) -> Dict[str, str]:
    """Parse SHA256SUMS.txt allowing strictly the expected three release artifacts."""
    parsed: Dict[str, str] = {}
    for raw_line in checksums_text.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        match = CHECKSUM_LINE_RE.fullmatch(line)
        if not match:
            raise ArtifactGuardError(f"Malformed or unsafe line in {CHECKSUMS_FILENAME}: {line!r}")
        digest, filename = match.group(1), match.group(2)
        if filename not in (JAR_FILENAME, FRONTEND_TAR_FILENAME, NGINX_CONFIG_FILENAME):
            raise ArtifactGuardError(f"Unexpected artifact entry in {CHECKSUMS_FILENAME}: {filename}")
        if filename in parsed:
            raise ArtifactGuardError(f"Duplicate entry in {CHECKSUMS_FILENAME}: {filename}")
        parsed[filename] = digest

    expected = {JAR_FILENAME, FRONTEND_TAR_FILENAME, NGINX_CONFIG_FILENAME}
    if set(parsed.keys()) != expected:
        missing = sorted(expected - set(parsed.keys()))
        raise ArtifactGuardError(f"Missing required entries in {CHECKSUMS_FILENAME}: {', '.join(missing)}")
    return parsed


def load_and_verify_sealed_manifest(
    manifest_file: str,
    actual_digests: Dict[str, str],
    *,
    now_ts: Optional[float] = None,
    max_age_seconds: int = MANIFEST_MAX_AGE_SECONDS,
    consume: bool = True,
) -> None:
    """Verify staged artifact SHA256 values against the root-sealed manifest from CI STDIN."""
    if os.path.islink(manifest_file):
        raise ArtifactGuardError(f"Refusing symlink manifest file: {manifest_file}")
    if not os.path.isfile(manifest_file):
        raise ArtifactGuardError(
            f"Root-sealed manifest {manifest_file} not found. "
            "Incoming artifacts must match digests sealed via GitHub Actions STDIN before deploy."
        )

    with open(manifest_file, "r", encoding="utf-8") as fh:
        data = json.load(fh)

    if not isinstance(data, dict):
        raise ArtifactGuardError("Sealed manifest must be a JSON object.")

    digests = data.get("artifactDigests")
    if not isinstance(digests, dict):
        raise ArtifactGuardError("Sealed manifest missing 'artifactDigests'.")

    issued_at = data.get("issuedAt")
    expires_at = data.get("expiresAt")
    current_time = time.time() if now_ts is None else now_ts
    if not isinstance(issued_at, int) or isinstance(issued_at, bool):
        raise ArtifactGuardError("Sealed manifest missing integer 'issuedAt'.")
    if not isinstance(expires_at, int) or isinstance(expires_at, bool):
        raise ArtifactGuardError("Sealed manifest missing integer 'expiresAt'.")
    if expires_at <= issued_at or (expires_at - issued_at) > max_age_seconds:
        raise ArtifactGuardError("Sealed manifest TTL exceeds maximum allowed window.")
    if current_time - float(issued_at) > max_age_seconds or current_time > float(expires_at):
        raise ArtifactGuardError("Sealed manifest expired; trigger a fresh CI/CD deployment run.")
    if float(issued_at) > current_time + 300:
        raise ArtifactGuardError("Sealed manifest timestamp is invalid (future timestamp).")

    for name in (JAR_FILENAME, FRONTEND_TAR_FILENAME, NGINX_CONFIG_FILENAME):
        expected_hex = digests.get(name)
        if not isinstance(expected_hex, str) or not HEX64_RE.fullmatch(expected_hex):
            raise ArtifactGuardError(f"Invalid digest format for {name} in sealed manifest.")
        if actual_digests.get(name) != expected_hex:
            raise ArtifactGuardError(
                f"SHA256 mismatch against root-sealed CI manifest for {name}: incoming artifact may have been tampered!"
            )

    if consume:
        os.unlink(manifest_file)


def validate_nginx_rate_limit_config(config_path: str) -> None:
    """Accept only the narrowly scoped, reviewed email-code IP rate-limit http{} snippet."""
    try:
        with open(config_path, "r", encoding="utf-8") as fh:
            content = fh.read(MAX_NGINX_CONFIG_BYTES + 1)
    except (OSError, UnicodeError) as exc:
        raise ArtifactGuardError(f"Unable to read staged Nginx rate-limit config: {exc}") from exc

    if len(content.encode("utf-8")) > MAX_NGINX_CONFIG_BYTES:
        raise ArtifactGuardError("Nginx rate-limit config exceeds the maximum allowed size.")

    # Ignore comments and blank lines, but reject all directives outside this exact allowlisted shape.
    uncommented = "\n".join(line.split("#", 1)[0] for line in content.splitlines())
    if not NGINX_RATE_LIMIT_CONFIG_RE.fullmatch(uncommented):
        raise ArtifactGuardError(
            "Nginx config does not match the approved email-code-only map/limit_req_zone policy."
        )


def validate_jar_archive(jar_path: str) -> None:
    """Basic structural & zip-slip safety validation for the staged Spring Boot JAR."""
    try:
        with zipfile.ZipFile(jar_path, "r") as zf:
            names = zf.namelist()
    except zipfile.BadZipFile as exc:
        raise ArtifactGuardError(f"Staged JAR is not a valid ZIP/JAR archive: {exc}") from exc

    if not names:
        raise ArtifactGuardError("Staged JAR archive is empty.")

    has_manifest = False
    has_boot_inf = False
    for name in names:
        if "\x00" in name or name.startswith("/") or name.startswith("\\"):
            raise ArtifactGuardError(f"Unsafe entry path in JAR: {name!r}")
        parts = name.replace("\\", "/").split("/")
        if ".." in parts:
            raise ArtifactGuardError(f"Path traversal entry in JAR: {name!r}")
        if name == "META-INF/MANIFEST.MF":
            has_manifest = True
        if name.startswith("BOOT-INF/"):
            has_boot_inf = True

    if not has_manifest or not has_boot_inf:
        raise ArtifactGuardError("Staged JAR does not look like an executable Spring Boot archive.")


def _normalize_tar_member_path(raw_name: str, is_dir: bool) -> Optional[str]:
    """Validate and normalize a TAR member path, returning None only for archive root './' dir."""
    if not isinstance(raw_name, str) or not raw_name:
        raise ArtifactGuardError("Empty member name in TAR archive.")
    if "\x00" in raw_name or "\\" in raw_name:
        raise ArtifactGuardError(f"Illegal character in TAR path: {raw_name!r}")
    if raw_name.startswith("/"):
        raise ArtifactGuardError(f"Absolute path forbidden in TAR archive: {raw_name!r}")

    stripped = raw_name
    while stripped.startswith("./"):
        stripped = stripped[2:]
    if stripped == "." or (is_dir and stripped in ("", "./")):
        return None
    if not stripped:
        raise ArtifactGuardError(f"Empty normalized TAR path from {raw_name!r}")

    if is_dir:
        stripped = stripped.rstrip("/")
        if not stripped:
            return None
    elif stripped.endswith("/"):
        raise ArtifactGuardError(f"Regular file entry ends with '/': {raw_name!r}")

    segments = stripped.split("/")
    if len(segments) > MAX_PATH_DEPTH:
        raise ArtifactGuardError(f"TAR path exceeds max depth {MAX_PATH_DEPTH}: {raw_name!r}")

    for seg in segments:
        if not seg or seg == "." or seg == "..":
            raise ArtifactGuardError(f"Path traversal or unsafe segment in TAR path: {raw_name!r}")
        if seg in (".git", ".svn", ".hg") or seg == ".env" or seg.startswith(".env."):
            raise ArtifactGuardError(f"Disallowed hidden secret/repo segment in TAR path: {raw_name!r}")

    normalized = posixpath.normpath(stripped)
    if normalized.startswith("/") or normalized == ".." or normalized.startswith("../"):
        raise ArtifactGuardError(f"Unsafe normalized TAR path: {raw_name!r}")
    return normalized


def safe_extract_frontend_tar(
    tar_gz_path: str,
    dest_dir: str,
    *,
    max_entries: int = MAX_TAR_ENTRIES,
    max_single_file_bytes: int = MAX_TAR_SINGLE_FILE_BYTES,
    max_total_uncompressed_bytes: int = MAX_TAR_TOTAL_UNCOMPRESSED_BYTES,
) -> Dict[str, int]:
    """
    Validate ALL members of frontend-dist.tar.gz first, then safely stream regular files & dirs.
    Never uses GNU tar or TarFile.extractall().
    """
    if not os.path.isdir(dest_dir):
        raise ArtifactGuardError(f"Destination extraction directory does not exist: {dest_dir}")
    if os.path.islink(dest_dir):
        raise ArtifactGuardError(f"Refusing symlink extraction destination: {dest_dir}")

    if os.path.getsize(tar_gz_path) > MAX_TAR_COMPRESSED_BYTES:
        raise ArtifactGuardError(
            f"Compressed TAR size exceeds limit {MAX_TAR_COMPRESSED_BYTES} bytes."
        )

    validated_dirs: Set[str] = set()
    validated_files: Dict[str, tarfile.TarInfo] = {}
    seen_all_paths: Set[str] = set()
    declared_total_bytes = 0
    entry_count = 0

    try:
        with tarfile.open(tar_gz_path, mode="r:gz") as tf:
            for member in tf.getmembers():
                entry_count += 1
                if entry_count > max_entries:
                    raise ArtifactGuardError(
                        f"TAR entry count exceeds limit {max_entries} (potential archive bomb)."
                    )

                # Reject ANY link or special file type strictly
                if member.issym() or member.islnk():
                    raise ArtifactGuardError(
                        f"Symlinks and hardlinks are forbidden in TAR archive: {member.name!r} -> {member.linkname!r}"
                    )
                if member.isfifo() or member.ischr() or member.isblk() or member.isdev():
                    raise ArtifactGuardError(
                        f"Special device/FIFO entry forbidden in TAR archive: {member.name!r}"
                    )
                if member.type not in (tarfile.REGTYPE, tarfile.AREGTYPE, tarfile.DIRTYPE):
                    raise ArtifactGuardError(
                        f"Unsupported TAR entry type ({member.type!r}) for {member.name!r}"
                    )

                is_dir = member.isdir()
                norm_path = _normalize_tar_member_path(member.name, is_dir=is_dir)
                if norm_path is None:
                    continue

                if norm_path in seen_all_paths:
                    raise ArtifactGuardError(f"Duplicate path detected in TAR archive: {norm_path!r}")
                seen_all_paths.add(norm_path)

                if is_dir:
                    if member.size != 0:
                        raise ArtifactGuardError(f"Directory entry has non-zero size: {norm_path!r}")
                    validated_dirs.add(norm_path)
                else:
                    if member.size < 0 or member.size > max_single_file_bytes:
                        raise ArtifactGuardError(
                            f"TAR file {norm_path!r} size {member.size} exceeds max single file limit {max_single_file_bytes}."
                        )
                    declared_total_bytes += member.size
                    if declared_total_bytes > max_total_uncompressed_bytes:
                        raise ArtifactGuardError(
                            f"Total TAR uncompressed size exceeds limit {max_total_uncompressed_bytes}."
                        )
                    validated_files[norm_path] = member

            if "index.html" not in validated_files:
                raise ArtifactGuardError("Frontend TAR archive is missing required root 'index.html'.")
            if validated_files["index.html"].size <= 0:
                raise ArtifactGuardError("Frontend 'index.html' must not be empty.")

            # Check directory vs file conflicts across parent prefixes
            for file_rel in validated_files:
                parent = posixpath.dirname(file_rel)
                while parent:
                    if parent in validated_files:
                        raise ArtifactGuardError(
                            f"Path conflict in TAR: parent {parent!r} is both a file and directory."
                        )
                    validated_dirs.add(parent)
                    parent = posixpath.dirname(parent)

            dest_real = os.path.realpath(dest_dir)

            # Create all validated directories safely first
            for dir_rel in sorted(validated_dirs, key=lambda p: (p.count("/"), p)):
                dir_abs = os.path.join(dest_real, *dir_rel.split("/"))
                os.makedirs(dir_abs, mode=0o755, exist_ok=True)
                os.chmod(dir_abs, 0o755)
                if os.path.islink(dir_abs) or not os.path.realpath(dir_abs).startswith(dest_real + os.sep):
                    raise ArtifactGuardError(f"Directory escape detected during extraction: {dir_rel!r}")

            # Stream regular files with strict cumulative uncompressed byte cap
            actual_total_bytes = 0
            for file_rel, member in validated_files.items():
                target_abs = os.path.join(dest_real, *file_rel.split("/"))
                if os.path.exists(target_abs) or os.path.islink(target_abs):
                    raise ArtifactGuardError(f"Target collision during TAR extraction: {file_rel!r}")

                src_stream = tf.extractfile(member)
                if src_stream is None:
                    raise ArtifactGuardError(f"Unable to read regular TAR member stream: {file_rel!r}")

                out_flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
                if hasattr(os, "O_NOFOLLOW"):
                    out_flags |= os.O_NOFOLLOW
                out_fd = os.open(target_abs, out_flags, 0o644)
                written_for_member = 0
                try:
                    with src_stream, os.fdopen(out_fd, "wb") as out_fh:
                        while True:
                            chunk = src_stream.read(65536)
                            if not chunk:
                                break
                            written_for_member += len(chunk)
                            actual_total_bytes += len(chunk)
                            if written_for_member > max_single_file_bytes:
                                raise ArtifactGuardError(
                                    f"Streamed size exceeded single-file cap for {file_rel!r}."
                                )
                            if actual_total_bytes > max_total_uncompressed_bytes:
                                raise ArtifactGuardError(
                                    f"Streamed total uncompressed size exceeded {max_total_uncompressed_bytes}."
                                )
                            out_fh.write(chunk)
                finally:
                    if os.path.exists(target_abs):
                        os.chmod(target_abs, 0o644)

            return {
                "entryCount": entry_count,
                "fileCount": len(validated_files),
                "dirCount": len(validated_dirs),
                "totalBytes": actual_total_bytes,
            }
    except tarfile.TarError as exc:
        raise ArtifactGuardError(f"Invalid or corrupted gzip TAR archive: {exc}") from exc


def stage_verify_and_extract(
    incoming_dir: str,
    staging_dir: str,
    manifest_file: Optional[str],
    *,
    require_sealed_manifest: bool = True,
    consume_manifest: bool = True,
) -> Dict[str, object]:
    """
    Copy incoming artifacts safely into root-exclusive staging_dir, verify checksums + sealed
    manifest, validate JAR, and safely extract frontend-dist.tar.gz into staging_dir/frontend.
    """
    if os.path.islink(staging_dir) or not os.path.isdir(staging_dir):
        raise ArtifactGuardError(f"Staging directory invalid or is symlink: {staging_dir}")

    artifacts_dir = os.path.join(staging_dir, "artifacts")
    frontend_out_dir = os.path.join(staging_dir, "frontend")
    os.makedirs(artifacts_dir, mode=0o700, exist_ok=False)
    os.makedirs(frontend_out_dir, mode=0o755, exist_ok=False)

    staged_checksums = os.path.join(artifacts_dir, CHECKSUMS_FILENAME)
    staged_jar = os.path.join(artifacts_dir, JAR_FILENAME)
    staged_tar = os.path.join(artifacts_dir, FRONTEND_TAR_FILENAME)
    staged_nginx = os.path.join(artifacts_dir, NGINX_CONFIG_FILENAME)

    # 1. Safe non-symlink copy into root-private staging (closes TOCTOU races with deploy user)
    _copy_regular_nofollow(os.path.join(incoming_dir, CHECKSUMS_FILENAME), staged_checksums, MAX_CHECKSUMS_BYTES)
    jar_sha256 = _copy_regular_nofollow(os.path.join(incoming_dir, JAR_FILENAME), staged_jar, MAX_JAR_BYTES)
    tar_sha256 = _copy_regular_nofollow(
        os.path.join(incoming_dir, FRONTEND_TAR_FILENAME), staged_tar, MAX_TAR_COMPRESSED_BYTES
    )
    nginx_sha256 = _copy_regular_nofollow(
        os.path.join(incoming_dir, NGINX_CONFIG_FILENAME), staged_nginx, MAX_NGINX_CONFIG_BYTES
    )
    validate_nginx_rate_limit_config(staged_nginx)

    with open(staged_checksums, "r", encoding="utf-8") as fh:
        checksum_map = parse_strict_checksums_file(fh.read())

    actual_digests = {
        JAR_FILENAME: jar_sha256,
        FRONTEND_TAR_FILENAME: tar_sha256,
        NGINX_CONFIG_FILENAME: nginx_sha256,
    }
    for name, actual in actual_digests.items():
        if checksum_map[name] != actual:
            raise ArtifactGuardError(f"SHA256 mismatch against {CHECKSUMS_FILENAME} for {name}.")

    # 2. Verify against CI-sealed root manifest (prevents deploy tampering with JAR + TAR + SHA256SUMS.txt)
    if require_sealed_manifest:
        if not manifest_file:
            raise ArtifactGuardError("Sealed manifest path is required.")
        load_and_verify_sealed_manifest(manifest_file, actual_digests, consume=consume_manifest)

    # 3. Validate staged JAR and safely extract staged TAR
    validate_jar_archive(staged_jar)
    tar_stats = safe_extract_frontend_tar(staged_tar, frontend_out_dir)

    return {
        "stagedJar": staged_jar,
        "stagedFrontendDir": frontend_out_dir,
        "jarSha256": jar_sha256,
        "frontendSha256": tar_sha256,
        "nginxSha256": nginx_sha256,
        "stagedNginxConfig": staged_nginx,
        "tarStats": tar_stats,
    }


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Root-only deployment artifact verifier and TAR extractor.")
    parser.add_argument("--incoming-dir", default=DEFAULT_INCOMING_DIR)
    parser.add_argument("--staging-dir", required=True)
    parser.add_argument("--manifest-file", default=DEFAULT_MANIFEST_FILE)
    parser.add_argument(
        "--skip-manifest",
        action="store_true",
        help="Allowed ONLY for interactive root manual deploy (never under SUDO_USER).",
    )
    args = parser.parse_args(argv)

    if args.skip_manifest and os.environ.get("SUDO_USER"):
        print("ERROR: --skip-manifest is forbidden when invoked via sudo.", file=sys.stderr)
        return 1

    try:
        result = stage_verify_and_extract(
            incoming_dir=args.incoming_dir,
            staging_dir=args.staging_dir,
            manifest_file=args.manifest_file,
            require_sealed_manifest=not args.skip_manifest,
            consume_manifest=not args.skip_manifest,
        )
    except ArtifactGuardError as exc:
        print(f"ERROR: Artifact security validation failed: {exc}", file=sys.stderr)
        return 1
    except Exception as exc:
        print(f"ERROR: Unexpected artifact validation failure: {exc}", file=sys.stderr)
        return 1

    tar_stats = result["tarStats"]
    print(
        f"[OK] Verified artifacts & safe TAR extract "
        f"(files={tar_stats['fileCount']}, dirs={tar_stats['dirCount']}, bytes={tar_stats['totalBytes']})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

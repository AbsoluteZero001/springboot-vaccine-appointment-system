#!/usr/bin/env python3
"""
Fixed root-owned production environment synchronization & Ed25519-authenticated CI manifest sealer.

Install on VPS once by root administrator:
  sudo install -o root -g root -m 0700 deploy/scripts/vaccine-env-sync.py /usr/local/sbin/vaccine-env-sync.py

Security invariants:
1. Accepts ONLY strict JSON from STDIN; no Python code is ever read or executed from STDIN.
2. Target paths (/etc/vaccine-appointment-system.env, vaccine-appointment.service,
   expected user/group vaccine:vaccine, public key /etc/vaccine-deploy/ci-artifact-signing.pub,
   manifest /var/lib/vaccine-deploy/expected-artifacts.json, nonce store /var/lib/vaccine-deploy/used-nonces.json)
   are hardcoded constants inside this root-owned script and cannot be overridden via STDIN.
3. Rejects unauthenticated digest sealing: artifact digests are accepted ONLY via 'signedManifest'
   authenticated with an Ed25519 signature verified against /etc/vaccine-deploy/ci-artifact-signing.pub,
   bound to repository, commitSha, workflowRunId, jarSha256, frontendSha256, issuedAt, expiresAt, and nonce.
4. Enforces expiration (expiresAt) and single-use nonce anti-replay store under root lock.
5. Rejects unknown top-level keys, unknown mail update keys, empty secrets, whitespace/newlines, and placeholders.
6. Atomically updates /etc/vaccine-appointment-system.env preserving owner/group, chmod 600, and all
   non-mail configs (MySQL, Redis, JWT, APP_PORT); preserves original file on any write failure.
   Plaintext runtime env file is protected by root privileges and chmod 600 (not disk encryption).
"""

from __future__ import annotations

import base64
import contextlib
import hashlib
import json
import os
import posixpath
import re
import shlex
import subprocess
import sys
import tempfile
import time
from typing import Any, Dict, List, Optional, Tuple

try:
    import fcntl
except ImportError:  # Windows local test environment
    fcntl = None  # type: ignore[assignment]

PROD_ENV_FILE = "/etc/vaccine-appointment-system.env"
PROD_SERVICE_NAME = "vaccine-appointment.service"
PROD_RUNTIME_USER = "vaccine"
PROD_RUNTIME_GROUP = "vaccine"
PROD_WORKING_DIR = "/opt/evezero/projects/vaccine-appointment-system/backend"
PROD_JAR_FILE = "/opt/evezero/projects/vaccine-appointment-system/backend/app.jar"
PROD_SIGNING_PUBKEY_FILE = "/etc/vaccine-deploy/ci-artifact-signing.pub"
PROD_MANIFEST_FILE = "/var/lib/vaccine-deploy/expected-artifacts.json"
PROD_NONCE_STORE_FILE = "/var/lib/vaccine-deploy/used-nonces.json"
EXPECTED_REPOSITORY = "AbsoluteZero001/springboot-vaccine-appointment-system"

MAX_STDIN_BYTES = 65536
MAX_MANIFEST_TTL_SECONDS = 1800
MAX_CLOCK_SKEW_SECONDS = 60

PLACEHOLDER_TOKENS = ("dummy-", "your-", "change-me", "替换为", "example")
ALLOWED_ACTIONS = ("sync-and-validate", "post-deploy-check")
ALLOWED_TOP_LEVEL_KEYS = frozenset({"action", "updates", "signedManifest"})
ALLOWED_MANIFEST_KEYS = frozenset(
    {
        "repository",
        "commitSha",
        "workflowRunId",
        "jarSha256",
        "frontendSha256",
        "nginxSha256",
        "updatesSha256",
        "issuedAt",
        "expiresAt",
        "nonce",
        "signature",
    }
)
ALLOWED_UPDATE_KEYS = (
    "MAIL_ENABLED",
    "MAIL_PROVIDER",
    "TENCENT_SES_SECRET_ID",
    "TENCENT_SES_SECRET_KEY",
    "TENCENT_SES_REGION",
    "TENCENT_SES_ENDPOINT",
    "TENCENT_SES_FROM",
    "TENCENT_SES_FROM_NAME",
    "TENCENT_SES_TEMPLATE_ID",
    "TENCENT_SES_SUBJECT",
    "TENCENT_SES_TIMEOUT_SECONDS",
)
ALLOWED_UPDATE_KEY_SET = frozenset(ALLOWED_UPDATE_KEYS)
SECRET_UPDATE_KEYS = frozenset({"TENCENT_SES_SECRET_ID", "TENCENT_SES_SECRET_KEY"})

HEX40_RE = re.compile(r"^[0-9a-f]{40}$")
HEX64_RE = re.compile(r"^[0-9a-f]{64}$")
DIGITS_RE = re.compile(r"^[0-9]{1,24}$")
NONCE_RE = re.compile(r"^[A-Za-z0-9_-]{16,128}$")
REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")


def parse_env_content(text: str) -> Dict[str, str]:
    values: Dict[str, str] = {}
    for raw_line in text.splitlines():
        parsed = _split_env_line(raw_line)
        if parsed is not None:
            key, val = parsed
            values[key] = _unquote_env_value(val)
    return values


def validate_updates_payload(updates: Any) -> Tuple[bool, Dict[str, str], str]:
    # An empty update object is valid: routine app releases must validate and preserve
    # the existing VPS environment without transporting or rewriting mail credentials.
    if not isinstance(updates, dict):
        return False, {}, "Field 'updates' must be a JSON object."

    unknown_keys = sorted(set(updates.keys()) - ALLOWED_UPDATE_KEY_SET)
    if unknown_keys:
        return False, {}, f"Rejected disallowed field(s) in 'updates': {', '.join(unknown_keys)}"

    cleaned: Dict[str, str] = {}
    for key, raw_val in updates.items():
        if not isinstance(raw_val, str):
            return False, {}, f"Field {key} must be a JSON string."
        if "\r" in raw_val or "\n" in raw_val or "\x00" in raw_val:
            return False, {}, f"Field {key} contains illegal control or newline characters."

        val = raw_val.strip()
        if not val:
            return False, {}, f"Field {key} must not be empty or blank."

        if key in SECRET_UPDATE_KEYS:
            if any(ch.isspace() for ch in val):
                return False, {}, f"Secret field {key} must not contain whitespace."
            if not is_non_placeholder_secret(val):
                return False, {}, f"Secret field {key} rejected as placeholder value."

        if key == "MAIL_ENABLED" and val.lower() not in ("true", "false"):
            return False, {}, "MAIL_ENABLED must be either 'true' or 'false'."
        if key == "MAIL_PROVIDER" and val.lower() != "tencent":
            return False, {}, "MAIL_PROVIDER must be 'tencent' for production sync."
        if key == "TENCENT_SES_TEMPLATE_ID" and (not val.isdigit() or int(val) <= 0):
            return False, {}, "TENCENT_SES_TEMPLATE_ID must be a positive integer."
        if key == "TENCENT_SES_TIMEOUT_SECONDS" and (not val.isdigit() or int(val) <= 0):
            return False, {}, "TENCENT_SES_TIMEOUT_SECONDS must be a positive integer."
        if key == "TENCENT_SES_FROM" and "@" not in val:
            return False, {}, "TENCENT_SES_FROM must be a valid sender email address."

        cleaned[key] = val.lower() if key in ("MAIL_ENABLED", "MAIL_PROVIDER") else val

    # If an explicit enable is requested, both SES credentials are mandatory.
    # If mail is explicitly disabled, SES credentials must not be changed in the same
    # payload; the existing VPS values remain untouched.
    mail_enabled = cleaned.get("MAIL_ENABLED")
    has_ses_credentials = any(key in cleaned for key in SECRET_UPDATE_KEYS)
    if mail_enabled == "true" and not SECRET_UPDATE_KEYS.issubset(cleaned.keys()):
        return False, {}, "Both TENCENT_SES_SECRET_ID and TENCENT_SES_SECRET_KEY are required when MAIL_ENABLED=true."
    if mail_enabled == "false" and has_ses_credentials:
        return False, {}, "SES credentials cannot be updated while MAIL_ENABLED=false; existing VPS credentials must be preserved."
    if mail_enabled is None and has_ses_credentials and not SECRET_UPDATE_KEYS.issubset(cleaned.keys()):
        return False, {}, "Both TENCENT_SES_SECRET_ID and TENCENT_SES_SECRET_KEY are required for SES credential updates."

    return True, cleaned, ""


def canonical_updates_sha256(clean_updates: Dict[str, str]) -> str:
    """Deterministic SHA-256 hex digest of normalized mail env updates."""
    canonical_json = json.dumps(
        clean_updates,
        sort_keys=True,
        separators=(",", ":"),
        ensure_ascii=True,
    ).encode("utf-8")
    return hashlib.sha256(canonical_json).hexdigest()


def canonical_manifest_bytes(manifest: Dict[str, Any]) -> bytes:
    """Deterministic UTF-8 canonical representation signed by CI Ed25519 private key."""
    lines = [
        "vaccine-ci-manifest-v2",
        f"repository={manifest['repository']}",
        f"commitSha={manifest['commitSha']}",
        f"workflowRunId={manifest['workflowRunId']}",
        f"jarSha256={manifest['jarSha256']}",
        f"frontendSha256={manifest['frontendSha256']}",
        f"nginxSha256={manifest['nginxSha256']}",
        f"updatesSha256={manifest['updatesSha256']}",
        f"issuedAt={manifest['issuedAt']}",
        f"expiresAt={manifest['expiresAt']}",
        f"nonce={manifest['nonce']}",
    ]
    return ("\n".join(lines) + "\n").encode("utf-8")


def _load_trusted_public_key_bytes(pubkey_file: str) -> bytes:
    if os.path.islink(pubkey_file):
        raise ValueError(f"Refusing symbolic link public key file: {pubkey_file}")
    if not os.path.isfile(pubkey_file):
        raise ValueError(f"Missing CI signing public key file: {pubkey_file}")

    parent_dir = os.path.dirname(pubkey_file)
    if parent_dir and os.path.islink(parent_dir):
        raise ValueError(f"Refusing symbolic link public key directory: {parent_dir}")

    if os.name == "posix" and hasattr(os, "geteuid") and os.geteuid() == 0:
        if parent_dir:
            pstat = os.stat(parent_dir)
            if pstat.st_uid != 0 or (pstat.st_mode & 0o022) != 0:
                raise ValueError(f"Public key directory {parent_dir} must be root-owned and not group/world-writable.")
        kstat = os.stat(pubkey_file)
        if kstat.st_uid != 0 or (kstat.st_mode & 0o022) != 0:
            raise ValueError(f"Public key file {pubkey_file} must be root-owned and not group/world-writable.")

    with open(pubkey_file, "rb") as fh:
        data = fh.read()
    if not data.strip():
        raise ValueError(f"Public key file {pubkey_file} is empty.")
    return data


def verify_ed25519_signature(
    pubkey_pem_bytes: bytes,
    message_bytes: bytes,
    signature_bytes: bytes,
    *,
    scratch_root: str = "/var/lib/vaccine-deploy",
) -> None:
    """Verify Ed25519 signature strictly in-memory via cryptography, or openssl pkeyutl fallback."""
    if len(signature_bytes) != 64:
        raise ValueError("Ed25519 signature must decode to exact 64 bytes.")

    try:
        from cryptography.exceptions import InvalidSignature
        from cryptography.hazmat.primitives import serialization
        from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PublicKey
    except ImportError:
        _verify_ed25519_via_openssl(pubkey_pem_bytes, message_bytes, signature_bytes, scratch_root=scratch_root)
        return

    loaded = serialization.load_pem_public_key(pubkey_pem_bytes)
    if not isinstance(loaded, Ed25519PublicKey):
        raise ValueError("Trusted CI signing key must be an Ed25519 public key.")
    try:
        loaded.verify(signature_bytes, message_bytes)
    except InvalidSignature as exc:
        raise ValueError("Ed25519 manifest signature verification failed.") from exc


def _verify_ed25519_via_openssl(
    pubkey_pem_bytes: bytes,
    message_bytes: bytes,
    signature_bytes: bytes,
    *,
    scratch_root: str,
) -> None:
    os.makedirs(scratch_root, mode=0o700, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=scratch_root) as tmpdir:
        pub_path = os.path.join(tmpdir, "pub.pem")
        msg_path = os.path.join(tmpdir, "msg.bin")
        sig_path = os.path.join(tmpdir, "sig.bin")
        for path, content in ((pub_path, pubkey_pem_bytes), (msg_path, message_bytes), (sig_path, signature_bytes)):
            fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(fd, "wb") as fh:
                fh.write(content)
        res = subprocess.run(
            ["openssl", "pkeyutl", "-verify", "-pubin", "-inkey", pub_path, "-rawin", "-in", msg_path, "-sigfile", sig_path],
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode != 0:
            raise ValueError("Ed25519 manifest signature verification failed via openssl.")


@contextlib.contextmanager
def _nonce_lock(parent_dir: str):
    if fcntl is None:
        yield
        return
    lock_path = os.path.join(parent_dir, ".nonces.lock")
    fd = os.open(lock_path, os.O_WRONLY | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        try:
            fcntl.flock(fd, fcntl.LOCK_UN)
        finally:
            os.close(fd)


def check_and_record_nonce(
    nonce_store_file: str,
    nonce: str,
    expires_at: int,
    now_ts: int,
    *,
    record: bool = True,
) -> None:
    if os.path.islink(nonce_store_file):
        raise ValueError(f"Refusing symlink nonce store: {nonce_store_file}")
    parent_dir = os.path.dirname(nonce_store_file) or "/var/lib/vaccine-deploy"
    if os.path.islink(parent_dir):
        raise ValueError(f"Refusing symlink state directory: {parent_dir}")
    if not record and not os.path.isfile(nonce_store_file):
        return
    os.makedirs(parent_dir, mode=0o700, exist_ok=True)
    os.chmod(parent_dir, 0o700)
    if os.name == "posix" and hasattr(os, "geteuid") and os.geteuid() == 0:
        os.chown(parent_dir, 0, 0)

    with _nonce_lock(parent_dir):
        nonces: Dict[str, int] = {}
        if os.path.isfile(nonce_store_file):
            with open(nonce_store_file, "r", encoding="utf-8") as fh:
                raw_data = json.load(fh)
            if not isinstance(raw_data, dict):
                raise ValueError("Corrupted nonce store file format.")
            for k, v in raw_data.items():
                if isinstance(k, str) and isinstance(v, int):
                    # Keep unexpired entries plus a 1-hour buffer; never discard unexpired nonces
                    if v >= now_ts - 3600:
                        nonces[k] = v

        if nonce in nonces:
            raise ValueError("Rejected manifest replay: nonce has already been used.")

        if record:
            nonces[nonce] = expires_at
            serialized = json.dumps(nonces, sort_keys=True, separators=(",", ":")) + "\n"
            atomic_write_file(nonce_store_file, serialized, 0, 0, 0o600)


def verify_and_consume_signed_manifest(
    raw_manifest: Any,
    *,
    pubkey_file: str = PROD_SIGNING_PUBKEY_FILE,
    nonce_store_file: str = PROD_NONCE_STORE_FILE,
    expected_repository: str = EXPECTED_REPOSITORY,
    expected_updates_sha256: Optional[str] = None,
    now_ts: Optional[int] = None,
    consume_nonce: bool = True,
) -> Tuple[bool, Optional[Dict[str, Any]], str]:
    if not isinstance(raw_manifest, dict):
        return False, None, "Field 'signedManifest' must be a JSON object."

    unknown_fields = sorted(set(raw_manifest.keys()) - ALLOWED_MANIFEST_KEYS)
    if unknown_fields:
        return False, None, f"Rejected unknown field(s) in 'signedManifest': {', '.join(unknown_fields)}"

    missing_fields = sorted(ALLOWED_MANIFEST_KEYS - set(raw_manifest.keys()))
    if missing_fields:
        return False, None, f"Missing required field(s) in 'signedManifest': {', '.join(missing_fields)}"

    repo = raw_manifest["repository"]
    commit_sha = raw_manifest["commitSha"]
    run_id = raw_manifest["workflowRunId"]
    jar_sha = raw_manifest["jarSha256"]
    frontend_sha = raw_manifest["frontendSha256"]
    nginx_sha = raw_manifest["nginxSha256"]
    updates_sha = raw_manifest["updatesSha256"]
    issued_at = raw_manifest["issuedAt"]
    expires_at = raw_manifest["expiresAt"]
    nonce = raw_manifest["nonce"]
    sig_b64 = raw_manifest["signature"]

    if not isinstance(repo, str) or not REPO_RE.fullmatch(repo) or repo != expected_repository:
        return False, None, f"Repository mismatch in signedManifest: {repo!r}"
    if not isinstance(commit_sha, str) or not HEX40_RE.fullmatch(commit_sha):
        return False, None, "Invalid commitSha format in signedManifest."
    if not isinstance(run_id, str) or not DIGITS_RE.fullmatch(run_id) or int(run_id) <= 0:
        return False, None, "Invalid workflowRunId format in signedManifest."
    if not isinstance(jar_sha, str) or not HEX64_RE.fullmatch(jar_sha):
        return False, None, "Invalid jarSha256 format in signedManifest."
    if not isinstance(frontend_sha, str) or not HEX64_RE.fullmatch(frontend_sha):
        return False, None, "Invalid frontendSha256 format in signedManifest."
    if not isinstance(nginx_sha, str) or not HEX64_RE.fullmatch(nginx_sha):
        return False, None, "Invalid nginxSha256 format in signedManifest."
    if not isinstance(updates_sha, str) or not HEX64_RE.fullmatch(updates_sha):
        return False, None, "Invalid updatesSha256 format in signedManifest."
    if expected_updates_sha256 is not None and updates_sha != expected_updates_sha256:
        return False, None, "updatesSha256 mismatch: 'updates' payload is not bound to this signedManifest."
    if isinstance(issued_at, bool) or not isinstance(issued_at, int) or isinstance(expires_at, bool) or not isinstance(expires_at, int):
        return False, None, "issuedAt and expiresAt must be integers."
    if not isinstance(nonce, str) or not NONCE_RE.fullmatch(nonce):
        return False, None, "Invalid nonce format in signedManifest."
    if not isinstance(sig_b64, str) or not sig_b64.strip():
        return False, None, "Missing Ed25519 signature in signedManifest."

    current_ts = int(time.time()) if now_ts is None else int(now_ts)
    if issued_at > current_ts + MAX_CLOCK_SKEW_SECONDS:
        return False, None, "signedManifest issuedAt is too far in the future."
    if expires_at <= issued_at or (expires_at - issued_at) > MAX_MANIFEST_TTL_SECONDS:
        return False, None, f"signedManifest TTL invalid (must be 1..{MAX_MANIFEST_TTL_SECONDS}s)."
    if current_ts > expires_at:
        return False, None, "signedManifest has expired."

    try:
        sig_bytes = base64.b64decode(sig_b64, validate=True)
        pub_bytes = _load_trusted_public_key_bytes(pubkey_file)
        msg_bytes = canonical_manifest_bytes(raw_manifest)
        scratch_root = os.path.dirname(nonce_store_file) or "/var/lib/vaccine-deploy"
        verify_ed25519_signature(pub_bytes, msg_bytes, sig_bytes, scratch_root=scratch_root)
        check_and_record_nonce(nonce_store_file, nonce, expires_at, current_ts, record=consume_nonce)
    except Exception as exc:
        return False, None, str(exc)

    sealed = {
        "repository": repo,
        "commitSha": commit_sha,
        "workflowRunId": run_id,
        "updatesSha256": updates_sha,
        "issuedAt": issued_at,
        "expiresAt": expires_at,
        "nonce": nonce,
        "artifactDigests": {
            "vaccine-appointment-system.jar": jar_sha,
            "frontend-dist.tar.gz": frontend_sha,
            "vaccine-rate-limit.conf": nginx_sha,
        },
    }
    return True, sealed, ""


def merge_env_content(existing_text: str, clean_updates: Dict[str, str]) -> Tuple[str, List[str]]:
    lines = existing_text.splitlines()
    out_lines: List[str] = []
    seen_keys = set()
    applied_keys: List[str] = []

    for raw_line in lines:
        parsed = _split_env_line(raw_line)
        if parsed is not None:
            key, _ = parsed
            if key in clean_updates:
                if key not in seen_keys:
                    out_lines.append(f"{key}={_format_env_value(clean_updates[key])}")
                    seen_keys.add(key)
                    applied_keys.append(key)
                continue
        out_lines.append(raw_line)

    missing_updates = [k for k in ALLOWED_UPDATE_KEYS if k in clean_updates and k not in seen_keys]
    if missing_updates:
        if out_lines and out_lines[-1].strip() != "":
            out_lines.append("")
        out_lines.append("# ---- Mail / Tencent Cloud SES (synced via GitHub production Environment Secrets) ----")
        for key in missing_updates:
            out_lines.append(f"{key}={_format_env_value(clean_updates[key])}")
            applied_keys.append(key)

    merged = "\n".join(out_lines)
    if merged and not merged.endswith("\n"):
        merged += "\n"
    return merged, applied_keys


def validate_effective_mail_config(env_map: Dict[str, str]) -> Tuple[bool, List[str], List[str]]:
    raw_enabled = env_map.get("MAIL_ENABLED", "").strip().lower()
    provider = (env_map.get("MAIL_PROVIDER") or "tencent").strip().lower()
    summary = [f"MAIL_ENABLED={raw_enabled or '<missing>'}", f"MAIL_PROVIDER={provider}"]
    missing: List[str] = []

    if raw_enabled not in ("true", "false"):
        return False, summary, ["MAIL_ENABLED must be explicitly set to true or false"]

    if provider != "tencent":
        return False, summary, [f"MAIL_PROVIDER={provider}"]

    # Disabled mail is an intentional supported production state. No SES credentials
    # are required or rewritten while the mail kill-switch remains false.
    if raw_enabled == "false":
        summary.append("mail_delivery=disabled")
        return True, summary, []

    sid = env_map.get("TENCENT_SES_SECRET_ID", "")
    skey = env_map.get("TENCENT_SES_SECRET_KEY", "")
    sid_ok = is_non_placeholder_secret(sid)
    skey_ok = is_non_placeholder_secret(skey)
    region = env_map.get("TENCENT_SES_REGION", "ap-guangzhou").strip()
    endpoint = env_map.get("TENCENT_SES_ENDPOINT", "ses.tencentcloudapi.com").strip()
    from_addr = env_map.get("TENCENT_SES_FROM", "verify@notify.evezero.cn").strip()
    template_id = env_map.get("TENCENT_SES_TEMPLATE_ID", "74833").strip()

    summary.extend(
        [
            f"TENCENT_SES_SECRET_ID_configured={sid_ok}",
            f"TENCENT_SES_SECRET_KEY_configured={skey_ok}",
            f"TENCENT_SES_REGION={region or '<empty>'}",
            f"TENCENT_SES_ENDPOINT={endpoint or '<empty>'}",
            f"TENCENT_SES_FROM={_mask_email(from_addr) if '@' in from_addr else '<invalid>'}",
            f"TENCENT_SES_TEMPLATE_ID={template_id or '<empty>'}",
        ]
    )

    if not sid_ok:
        missing.append("TENCENT_SES_SECRET_ID")
    if not skey_ok:
        missing.append("TENCENT_SES_SECRET_KEY")
    if not region:
        missing.append("TENCENT_SES_REGION")
    if not endpoint:
        missing.append("TENCENT_SES_ENDPOINT")
    if "@" not in from_addr:
        missing.append("TENCENT_SES_FROM")
    if not template_id.isdigit() or int(template_id) <= 0:
        missing.append("TENCENT_SES_TEMPLATE_ID")

    return len(missing) == 0, summary, missing


def validate_effective_security_config(env_map: Dict[str, str]) -> Tuple[bool, List[str], List[str]]:
    jwt_secret = env_map.get("JWT_SECRET", "").strip()
    hmac_secret = env_map.get("MAIL_REDIS_KEY_HMAC_SECRET", "").strip()
    summary = [
        f"JWT_SECRET_configured={is_non_placeholder_secret(jwt_secret)}",
        f"MAIL_REDIS_KEY_HMAC_SECRET_configured={len(hmac_secret) >= 32 and is_non_placeholder_secret(hmac_secret)}",
    ]
    missing: List[str] = []

    if not is_non_placeholder_secret(jwt_secret):
        missing.append("JWT_SECRET")
    if len(hmac_secret) < 32 or any(ch.isspace() for ch in hmac_secret) or not is_non_placeholder_secret(hmac_secret):
        missing.append("MAIL_REDIS_KEY_HMAC_SECRET (minimum 32 non-placeholder characters)")
    elif hmac_secret == jwt_secret:
        missing.append("MAIL_REDIS_KEY_HMAC_SECRET must be independent from JWT_SECRET")

    return len(missing) == 0, summary, missing


def is_non_placeholder_secret(value: str) -> bool:
    if not isinstance(value, str) or not value.strip():
        return False
    lower = value.strip().lower()
    return not any(token in lower for token in PLACEHOLDER_TOKENS)


def atomic_write_file(target_path: str, content: str, uid: int, gid: int, mode: int) -> None:
    parent_dir = os.path.dirname(target_path) or "/etc"
    base_name = os.path.basename(target_path) or "temp"
    tmp_path = os.path.join(parent_dir, f".{base_name}.tmp.{os.getpid()}")
    flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
    if hasattr(os, "O_NOFOLLOW"):
        flags |= os.O_NOFOLLOW
    fd = os.open(tmp_path, flags, mode)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as fh:
            fh.write(content)
            fh.flush()
            os.fsync(fh.fileno())
        os.chmod(tmp_path, mode)
        if os.name == "posix" and hasattr(os, "chown") and hasattr(os, "geteuid") and os.geteuid() == 0:
            os.chown(tmp_path, uid, gid)
        os.replace(tmp_path, target_path)
    finally:
        if os.path.exists(tmp_path):
            os.unlink(tmp_path)


def write_sealed_artifact_manifest(manifest_file: str, sealed_data: Dict[str, Any]) -> None:
    parent_dir = os.path.dirname(manifest_file) or "/var/lib/vaccine-deploy"
    if os.path.islink(parent_dir):
        raise OSError(f"Refusing symlink manifest directory: {parent_dir}")
    os.makedirs(parent_dir, mode=0o700, exist_ok=True)
    os.chmod(parent_dir, 0o700)
    if os.name == "posix" and hasattr(os, "chown") and hasattr(os, "geteuid") and os.geteuid() == 0:
        os.chown(parent_dir, 0, 0)

    payload_json = json.dumps(sealed_data, sort_keys=True, separators=(",", ":")) + "\n"
    atomic_write_file(manifest_file, payload_json, 0, 0, 0o600)


def _parse_systemd_env_files(raw_val: str) -> List[str]:
    """Extract exact EnvironmentFile path tokens from `systemctl show -p EnvironmentFiles --value`."""
    paths: List[str] = []
    for token in raw_val.split():
        if token.startswith("(ignore_errors=") and token.endswith(")"):
            continue
        paths.append(token)
    return paths


def _parse_systemd_exec_start(raw_val: str) -> Tuple[Optional[str], List[str]]:
    """Parse `systemctl show -p ExecStart --value` struct or CLI string into (exec_path, argv)."""
    text = raw_val.strip()
    if not text:
        return None, []
    if text.startswith("{") and "}" in text:
        if text.count("{") != 1 or not text.endswith("}"):
            return None, []
        inner = text[1:-1].strip()
        exec_path: Optional[str] = None
        argv_tokens: List[str] = []
        for part in inner.split(";"):
            field = part.strip()
            if field.startswith("path="):
                exec_path = field[5:].strip()
            elif field.startswith("argv[]="):
                argv_tokens = shlex.split(field[7:].strip())
        return exec_path, argv_tokens
    tokens = shlex.split(text)
    return (tokens[0] if tokens else None), tokens


def _validate_exec_start_command(raw_exec: str, expected_jar: str) -> Tuple[bool, str]:
    try:
        exec_path, argv_tokens = _parse_systemd_exec_start(raw_exec)
    except ValueError as exc:
        return False, f"Unparseable ExecStart value ({exc})."

    if not argv_tokens:
        return False, "systemd ExecStart is empty or unsupported."

    cmd_bin = exec_path or argv_tokens[0]
    if not cmd_bin or not posixpath.isabs(cmd_bin) or posixpath.basename(cmd_bin) != "java":
        return False, f"ExecStart executable must be an absolute java binary path, got {cmd_bin!r}."
    if posixpath.basename(argv_tokens[0]) != "java":
        return False, f"ExecStart argv[0] must invoke java, got {argv_tokens[0]!r}."

    if "-jar" not in argv_tokens[1:]:
        return False, "ExecStart must run the service via 'java ... -jar <app.jar>'."
    jar_flag_idx = argv_tokens.index("-jar", 1)
    if "-jar" in argv_tokens[jar_flag_idx + 1 :]:
        return False, "ExecStart contains ambiguous duplicate '-jar' flags."
    if jar_flag_idx + 1 >= len(argv_tokens):
        return False, "ExecStart '-jar' flag is missing target JAR path."

    disallowed_pre_flags = {"-cp", "-classpath", "--class-path", "-m", "--module"}
    for opt in argv_tokens[1:jar_flag_idx]:
        if opt in disallowed_pre_flags or any(opt.startswith(p + "=") for p in disallowed_pre_flags):
            return False, f"ExecStart cannot use {opt!r} before '-jar'."
        if not opt.startswith("-"):
            return False, f"ExecStart contains unexpected non-option token {opt!r} before '-jar'."

    actual_jar = argv_tokens[jar_flag_idx + 1]
    if actual_jar != expected_jar:
        return False, f"ExecStart JAR mismatch: got {actual_jar!r}, expected {expected_jar!r}."
    return True, ""


def _validate_systemd_unit_config(
    service_name: str,
    env_file: str,
    expected_user: str,
    expected_group: str,
    expected_workdir: str = PROD_WORKING_DIR,
    expected_jar: str = PROD_JAR_FILE,
) -> bool:
    env_files_val = _systemd_show("EnvironmentFiles", service_name)
    fragment_val = _systemd_show("FragmentPath", service_name)
    unit_user = _systemd_show("User", service_name) or "<default>"
    unit_group = _systemd_show("Group", service_name) or "<default>"
    unit_workdir = _systemd_show("WorkingDirectory", service_name)
    unit_exec_start = _systemd_show("ExecStart", service_name)
    print(
        f"systemd service={service_name} unit={fragment_val or '<unknown>'} "
        f"User={unit_user} Group={unit_group} WorkingDirectory={unit_workdir or '<unset>'} "
        f"EnvironmentFiles={env_files_val or '<none>'}"
    )

    if not fragment_val:
        print(f"ERROR: systemd service {service_name} was not found on VPS.", file=sys.stderr)
        return False
    parsed_env_files = _parse_systemd_env_files(env_files_val)
    if env_file not in parsed_env_files:
        print(
            f"ERROR: systemd service {service_name} does not load exact EnvironmentFile={env_file} "
            f"(found={parsed_env_files}). Please verify {fragment_val} and run systemctl daemon-reload.",
            file=sys.stderr,
        )
        return False
    if unit_user != expected_user or (unit_group not in (expected_group, "<default>")):
        print(
            f"ERROR: systemd service {service_name} User/Group mismatch: got {unit_user}:{unit_group}, "
            f"expected {expected_user}:{expected_group}.",
            file=sys.stderr,
        )
        return False
    if unit_workdir != expected_workdir:
        print(
            f"ERROR: systemd service {service_name} WorkingDirectory mismatch: "
            f"got {unit_workdir!r}, expected {expected_workdir!r}.",
            file=sys.stderr,
        )
        return False
    ok_exec, exec_err = _validate_exec_start_command(unit_exec_start, expected_jar)
    if not ok_exec:
        print(f"ERROR: systemd service {service_name} {exec_err}", file=sys.stderr)
        return False
    return True


def run_sync_and_validate(
    payload: Dict[str, Any],
    *,
    env_file: str = PROD_ENV_FILE,
    service_name: str = PROD_SERVICE_NAME,
    expected_user: str = PROD_RUNTIME_USER,
    expected_group: str = PROD_RUNTIME_GROUP,
    expected_workdir: str = PROD_WORKING_DIR,
    expected_jar: str = PROD_JAR_FILE,
    pubkey_file: str = PROD_SIGNING_PUBKEY_FILE,
    nonce_store_file: str = PROD_NONCE_STORE_FILE,
    manifest_file: str = PROD_MANIFEST_FILE,
    now_ts: Optional[int] = None,
) -> int:
    ok_payload, clean_updates, err = validate_updates_payload(payload.get("updates"))
    if not ok_payload:
        print(f"ERROR: {err}", file=sys.stderr)
        return 1

    expected_updates_sha = canonical_updates_sha256(clean_updates)
    current_ts = int(time.time()) if now_ts is None else int(now_ts)

    # 第一步（只读）：验证 Ed25519 签名、updatesSha256 绑定及有效期，暂不消费 nonce
    ok_sig, sealed_manifest, sig_err = verify_and_consume_signed_manifest(
        payload.get("signedManifest"),
        pubkey_file=pubkey_file,
        nonce_store_file=nonce_store_file,
        expected_updates_sha256=expected_updates_sha,
        now_ts=current_ts,
        consume_nonce=False,
    )
    if not ok_sig or sealed_manifest is None:
        print(f"ERROR: CI artifact signature verification failed: {sig_err}", file=sys.stderr)
        return 1

    if os.path.islink(env_file):
        print(f"ERROR: Refusing symbolic link environment file: {env_file}", file=sys.stderr)
        return 1
    if not os.path.isfile(env_file):
        print(
            f"ERROR: Existing VPS environment file {env_file} was not found. "
            "Refusing to create a partial file without DB/Redis/JWT configuration.",
            file=sys.stderr,
        )
        return 1

    orig_stat = os.stat(env_file)
    with open(env_file, "r", encoding="utf-8") as fh:
        existing_text = fh.read()

    # 第二步（只读）：在内存中预合并并检查邮件配置完整性 + systemd 单元配置，未通过前绝不修改 env_file
    merged_text, applied_keys = merge_env_content(existing_text, clean_updates)
    parsed = parse_env_content(merged_text)
    ok_mail, summary, missing = validate_effective_mail_config(parsed)
    for line in summary:
        print(line)
    if not ok_mail:
        print(
            f"ERROR: Mail configuration incomplete for {env_file}. Missing/invalid: {', '.join(missing)}",
            file=sys.stderr,
        )
        return 1

    ok_security, security_summary, security_missing = validate_effective_security_config(parsed)
    for line in security_summary:
        print(line)
    if not ok_security:
        print(
            f"ERROR: Required production security configuration is incomplete for {env_file}. "
            f"Missing/invalid: {', '.join(security_missing)}",
            file=sys.stderr,
        )
        return 1

    if not _validate_systemd_unit_config(
        service_name,
        env_file,
        expected_user,
        expected_group,
        expected_workdir=expected_workdir,
        expected_jar=expected_jar,
    ):
        return 1

    # 第三步：全部前置校验通过后才消费 nonce，避免校验失败浪费 nonce 或留下部分状态
    try:
        check_and_record_nonce(
            nonce_store_file,
            sealed_manifest["nonce"],
            sealed_manifest["expiresAt"],
            current_ts,
            record=True,
        )
    except Exception as exc:
        print(f"ERROR: CI artifact nonce verification failed: {exc}", file=sys.stderr)
        return 1

    env_written = False
    if applied_keys:
        try:
            atomic_write_file(env_file, merged_text, orig_stat.st_uid, orig_stat.st_gid, 0o600)
            env_written = True
        except Exception as exc:
            print(
                f"ERROR: Atomic update of {env_file} failed ({exc}); original file preserved intact.",
                file=sys.stderr,
            )
            return 1
        print(f"Atomically updated {env_file} (non-mail keys preserved): {', '.join(applied_keys)}")

    try:
        final_stat = os.stat(env_file)
        mode = final_stat.st_mode & 0o777
        if mode != 0o600:
            os.chmod(env_file, 0o600)
            mode = 0o600
        print(f"{env_file} uid={final_stat.st_uid} gid={final_stat.st_gid} mode={oct(mode)}")

        write_sealed_artifact_manifest(manifest_file, sealed_manifest)
    except Exception as exc:
        print(f"ERROR: Failed to finalize sync / write root-sealed manifest: {exc}", file=sys.stderr)
        if env_written:
            try:
                atomic_write_file(env_file, existing_text, orig_stat.st_uid, orig_stat.st_gid, 0o600)
                print(f"Rolled back {env_file} to original content after failure.", file=sys.stderr)
            except Exception as rollback_exc:
                print(f"CRITICAL: Failed to roll back {env_file}: {rollback_exc}", file=sys.stderr)
        return 1

    print(
        f"Verified Ed25519 manifest (commit={sealed_manifest['commitSha'][:12]}, run={sealed_manifest['workflowRunId']}) "
        f"and sealed at {manifest_file}."
    )
    return 0


def run_post_deploy_check(
    payload: Dict[str, Any],
    *,
    env_file: str = PROD_ENV_FILE,
    service_name: str = PROD_SERVICE_NAME,
) -> int:
    if payload.get("updates") or payload.get("signedManifest"):
        print("ERROR: Fields 'updates' / 'signedManifest' are not allowed during post-deploy-check.", file=sys.stderr)
        return 1

    active_res = subprocess.run(
        ["systemctl", "is-active", service_name],
        capture_output=True,
        text=True,
        check=False,
    )
    active_state = active_res.stdout.strip()
    print(f"systemd service={service_name} state={active_state or '<unknown>'}")
    if active_res.returncode != 0 or active_state != "active":
        print(f"ERROR: {service_name} is not active after deployment.", file=sys.stderr)
        return 1

    if os.path.islink(env_file) or not os.path.isfile(env_file):
        print(f"ERROR: Production environment file missing or unsafe: {env_file}", file=sys.stderr)
        return 1
    try:
        with open(env_file, "r", encoding="utf-8") as fh:
            effective_env = parse_env_content(fh.read())
    except OSError:
        print(f"ERROR: Failed to read production environment file: {env_file}", file=sys.stderr)
        return 1

    ok_mail, mail_summary, mail_missing = validate_effective_mail_config(effective_env)
    ok_security, security_summary, security_missing = validate_effective_security_config(effective_env)
    for line in mail_summary + security_summary:
        print(line)
    if not ok_mail:
        print(f"ERROR: Invalid effective mail configuration: {', '.join(mail_missing)}", file=sys.stderr)
        return 1
    if not ok_security:
        print(f"ERROR: Invalid effective security configuration: {', '.join(security_missing)}", file=sys.stderr)
        return 1

    # 严格限定只读取本次 systemd 启动（InvocationID / ActiveEnterTimestamp）对应的日志
    invocation_id = _systemd_show("InvocationID", service_name)
    journal_cmd = ["journalctl", "-u", service_name]
    if invocation_id and re.fullmatch(r"[0-9a-f]{32}", invocation_id) and invocation_id != "0" * 32:
        journal_cmd.append(f"_SYSTEMD_INVOCATION_ID={invocation_id}")
    else:
        active_since = _systemd_show("ActiveEnterTimestamp", service_name)
        if active_since:
            journal_cmd.extend(["--since", active_since])
    journal_cmd.extend(["-n", "200", "--no-pager"])

    logs_res = subprocess.run(
        journal_cmd,
        capture_output=True,
        text=True,
        check=False,
    )
    if logs_res.returncode != 0:
        print(f"ERROR: Failed to read systemd journal logs for {service_name}.", file=sys.stderr)
        return 1

    secrets_to_redact = _load_secrets_for_redaction(env_file)

    diag_lines = [
        _redact_secrets(line, secrets_to_redact)
        for line in logs_res.stdout.splitlines()
        if ("邮件服务配置自检" in line or "邮件服务配置不完整" in line)
    ]
    latest_diag = diag_lines[-1] if diag_lines else ""
    print(f"Latest mail config diagnostic: {latest_diag or '<none in current startup journal>'}")
    if not latest_diag:
        print("ERROR: Missing mail configuration startup diagnostic log for current service startup.", file=sys.stderr)
        return 1
    if "邮件服务配置不完整" in latest_diag:
        print("ERROR: Application reported incomplete mail configuration.", file=sys.stderr)
        return 1
    if not re.search(r"(?:^|\s)provider=tencent(?:\s|$)", latest_diag):
        print("ERROR: Startup diagnostic log missing 'provider=tencent'.", file=sys.stderr)
        return 1

    effective_mail_enabled = effective_env.get("MAIL_ENABLED", "").strip().lower()
    if effective_mail_enabled == "false":
        # The production kill-switch is intentionally OFF. The startup diagnostic
        # must explicitly confirm disabled state; no SES configuration/send is required.
        if not re.search(r"(?:^|\s)enabled=false(?:\s|$)", latest_diag):
            print("ERROR: Startup diagnostic does not confirm 'enabled=false'.", file=sys.stderr)
            return 1
        if "当前环境已显式关闭发信" not in latest_diag:
            print("ERROR: Startup diagnostic does not confirm the explicit mail kill-switch.", file=sys.stderr)
            return 1
    else:
        if "邮件服务配置自检通过" not in latest_diag:
            print("ERROR: Application did not pass mail configuration startup diagnostic check.", file=sys.stderr)
            return 1
        if not re.search(r"(?:^|\s)enabled=true(?:\s|$)", latest_diag):
            print("ERROR: Startup diagnostic log missing 'enabled=true'.", file=sys.stderr)
            return 1
        if not re.search(r"(?:^|\s)configured=true(?:\s|$)", latest_diag):
            print("ERROR: Startup diagnostic log missing 'configured=true'.", file=sys.stderr)
            return 1

    ses_lines = [
        _redact_secrets(line, secrets_to_redact)
        for line in logs_res.stdout.splitlines()
        if ("腾讯云 SES" in line or "errorCode=" in line or "requestId=" in line)
    ][-10:]
    print("Recent SES diagnostic entries (sanitized):")
    if ses_lines:
        for line in ses_lines:
            print(line)
    else:
        print("<none>")

    print("Post-deploy systemd and sanitized mail diagnostics check PASSED.")
    return 0


def dispatch_payload(raw_stdin: str) -> int:
    if len(raw_stdin.encode("utf-8")) > MAX_STDIN_BYTES:
        print("ERROR: STDIN JSON payload exceeds maximum allowed size.", file=sys.stderr)
        return 1

    try:
        payload = json.loads(raw_stdin)
    except json.JSONDecodeError as exc:
        print(f"ERROR: Invalid JSON payload on STDIN: {exc}", file=sys.stderr)
        return 1

    if not isinstance(payload, dict):
        print("ERROR: STDIN payload must be a JSON object.", file=sys.stderr)
        return 1

    unknown_top = sorted(set(payload.keys()) - ALLOWED_TOP_LEVEL_KEYS)
    if unknown_top:
        print(f"ERROR: Rejected unknown top-level field(s): {', '.join(unknown_top)}", file=sys.stderr)
        return 1

    action = payload.get("action", "sync-and-validate")
    if action not in ALLOWED_ACTIONS:
        print(f"ERROR: Unsupported action: {action}", file=sys.stderr)
        return 1

    if action == "post-deploy-check":
        return run_post_deploy_check(payload)
    return run_sync_and_validate(payload)


def main() -> int:
    if len(sys.argv) != 1:
        print("ERROR: This helper accepts no command-line arguments; pass JSON strictly on STDIN.", file=sys.stderr)
        return 1
    raw_stdin = sys.stdin.read(MAX_STDIN_BYTES + 1)
    return dispatch_payload(raw_stdin)


def _load_secrets_for_redaction(env_file: str) -> List[str]:
    secrets: List[str] = []
    if os.path.isfile(env_file) and not os.path.islink(env_file):
        try:
            with open(env_file, "r", encoding="utf-8") as fh:
                parsed = parse_env_content(fh.read())
            for k in ("TENCENT_SES_SECRET_ID", "TENCENT_SES_SECRET_KEY", "MAIL_PASSWORD", "MYSQL_PASSWORD", "JWT_SECRET", "REDIS_PASSWORD", "MAIL_REDIS_KEY_HMAC_SECRET"):
                v = parsed.get(k, "").strip()
                if v:
                    secrets.append(v)
        except OSError:
            pass
    return secrets


def _redact_secrets(line: str, secrets: List[str]) -> str:
    redacted = line
    for sec in secrets:
        redacted = redacted.replace(sec, "***")
    return redacted


def _mask_email(email: str) -> str:
    local, _, domain = email.partition("@")
    if not local or not domain:
        return "***"
    prefix = local[:2] if len(local) > 2 else local[:1]
    return f"{prefix}***@{domain}"


def _systemd_show(prop: str, service_name: str) -> str:
    res = subprocess.run(
        ["systemctl", "show", "-p", prop, "--value", service_name],
        capture_output=True,
        text=True,
        check=False,
    )
    return res.stdout.strip()


def _split_env_line(raw_line: str) -> Optional[Tuple[str, str]]:
    stripped = raw_line.strip()
    if not stripped or stripped.startswith("#") or "=" not in stripped:
        return None
    if stripped.startswith("export "):
        stripped = stripped[7:].lstrip()
    key, val = stripped.split("=", 1)
    key = key.strip()
    if not key or not re.fullmatch(r"[A-Za-z0-9_]+", key):
        return None
    return key, val.strip()


def _unquote_env_value(val: str) -> str:
    if len(val) >= 2 and val[0] == val[-1] and val[0] in ('"', "'"):
        inner = val[1:-1]
        if val[0] == '"':
            inner = inner.replace('\\"', '"').replace("\\\\", "\\")
        return inner
    return val


def _format_env_value(val: str) -> str:
    if any(ch.isspace() or ch in ('"', "'", "#", "$", "\\") for ch in val):
        escaped = val.replace("\\", "\\\\").replace('"', '\\"')
        return f'"{escaped}"'
    return val


if __name__ == "__main__":
    sys.exit(main())

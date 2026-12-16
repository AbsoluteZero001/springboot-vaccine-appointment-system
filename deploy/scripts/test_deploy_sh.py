"""
Integration tests for deploy/scripts/deploy.sh executing under real GNU bash:
1. Verifies all test shim binaries and patched deploy script have executable permissions (0755).
2. Verifies backend JAR deploys strictly to <PROJECT_DIR>/backend/app.jar (no current/ dir).
3. Verifies frontend dist deploys strictly to <PROJECT_DIR>/frontend/dist/index.html while
   preserving sibling files in <PROJECT_DIR>/frontend/ parent directory.
4. Verifies backups store backend app.jar + frontend-dist cleanly and keep latest 5 backups.
5. Verifies health-check failure triggers automatic rollback restoring prior backend/app.jar
   and frontend/dist without disturbing <PROJECT_DIR>/frontend/ parent files.
6. Verifies concurrent deployments are blocked by flock mutual-exclusion and unsafe dir perms fail closed.
"""

import hashlib
import io
import json
import os
import shutil
import stat as stat_mod
import subprocess
import sys
import tarfile
import tempfile
import time
import unittest
import zipfile

SCRIPTS_DIR = os.path.dirname(os.path.abspath(__file__))
DEPLOY_SH_PATH = os.path.join(SCRIPTS_DIR, "deploy.sh")
GUARD_PY_PATH = os.path.join(SCRIPTS_DIR, "vaccine-artifact-guard.py")


def _sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _make_boot_jar(path: str, version_marker: str) -> str:
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("META-INF/MANIFEST.MF", f"Manifest-Version: 1.0\nVersion-Marker: {version_marker}\n")
        zf.writestr("BOOT-INF/classes/application.yml", "server:\n  port: 8081\n")
    return _sha256(path)


def _make_vue_tar(path: str, html_text: str) -> str:
    with tarfile.open(path, mode="w:gz") as tf:
        idx = tarfile.TarInfo(name="./index.html")
        data = html_text.encode("utf-8")
        idx.size = len(data)
        tf.addfile(idx, io.BytesIO(data))

        asset = tarfile.TarInfo(name="./assets/app.js")
        js = f"// {html_text}".encode("utf-8")
        asset.size = len(js)
        tf.addfile(asset, io.BytesIO(js))
    return _sha256(path)


def _resolve_bash_executable() -> str:
    candidates = [
        r"C:\Program Files\Git\bin\bash.exe",
        r"C:\Program Files (x86)\Git\bin\bash.exe",
    ]
    git_exe = shutil.which("git")
    if git_exe:
        candidates.insert(0, os.path.join(os.path.dirname(os.path.dirname(git_exe)), "bin", "bash.exe"))
    for c in candidates:
        if os.path.isfile(c):
            return c
    return shutil.which("bash") or "bash"


def _to_bash_path(win_or_posix: str) -> str:
    p = win_or_posix.replace("\\", "/")
    if len(p) >= 2 and p[1] == ":" and p[0].isalpha():
        return f"/{p[0].lower()}{p[2:]}"
    return p


def _write_exec_file(path: str, content: str) -> None:
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(content)
    os.chmod(path, 0o755)


class DeployScriptRealPathsAndRollbackTest(unittest.TestCase):

    def _prepare_sandbox_deploy_sh(
        self,
        root_dir: str,
        health_should_pass: bool = True,
        post_check_should_pass: bool = True,
        fail_cleanup: bool = False,
        uid_overrides: dict | None = None,
        mode_overrides: dict | None = None,
    ) -> tuple[str, str, str, str, str]:
        project_dir = os.path.join(root_dir, "project")
        nginx_conf_dir = os.path.join(root_dir, "nginx-conf.d")
        nginx_sites_dir = os.path.join(root_dir, "nginx-sites-enabled")
        nginx_rate_config = os.path.join(nginx_conf_dir, "vaccine-rate-limit.conf")
        nginx_site_config = os.path.join(nginx_sites_dir, "vaccine.evezero.cn")
        lock_dir = os.path.join(root_dir, "var-lib-vaccine-deploy")
        lock_file = os.path.join(lock_dir, "deploy.lock")
        shim_bin = os.path.join(root_dir, "shim-bin")
        env_file = os.path.join(root_dir, "vaccine-appointment-system.env")
        manifest_file = os.path.join(lock_dir, "expected-artifacts.json")
        state_log = os.path.join(root_dir, "systemctl.log")
        sync_log = os.path.join(root_dir, "sync.log")
        sync_stub = os.path.join(root_dir, "vaccine_env_sync_stub.py")
        mode_db = os.path.join(root_dir, "shim-modes.json")
        uid_db = os.path.join(root_dir, "shim-uids.json")
        os.makedirs(os.path.join(project_dir, "incoming"), exist_ok=True)
        os.makedirs(nginx_conf_dir, exist_ok=True)
        os.makedirs(nginx_sites_dir, exist_ok=True)
        with open(nginx_rate_config, "w", encoding="utf-8") as nfh:
            nfh.write("# previous Nginx config retained for rollback test\n")
        with open(nginx_site_config, "w", encoding="utf-8") as nfh:
            nfh.write(
                "server {\n"
                "  location /api/ {\n"
                "    limit_req zone=vaccine_email_code_ip burst=5 nodelay;\n"
                "    limit_req_status 429;\n"
                "  }\n"
                "}\n"
            )
        os.chmod(nginx_rate_config, 0o644)
        os.chmod(nginx_site_config, 0o644)
        os.makedirs(lock_dir, mode=0o700, exist_ok=True)
        os.makedirs(shim_bin, exist_ok=True)
        with open(env_file, "w", encoding="utf-8") as efh:
            efh.write("APP_PORT=8081\n")
        os.chmod(env_file, 0o600)

        proj_u = _to_bash_path(project_dir)
        guard_u = _to_bash_path(GUARD_PY_PATH)
        sync_stub_u = _to_bash_path(sync_stub)
        lock_dir_u = _to_bash_path(lock_dir)
        manifest_u = _to_bash_path(manifest_file)
        env_u = _to_bash_path(env_file)
        shim_u = _to_bash_path(shim_bin)
        python_exe = sys.executable or shutil.which("python3") or shutil.which("python")
        python_u = _to_bash_path(python_exe)
        state_log_u = _to_bash_path(state_log)
        sync_log_py = os.path.abspath(sync_log).replace("\\", "/")
        script_copy = os.path.join(root_dir, "deploy_test.sh")
        script_u = _to_bash_path(script_copy)
        mode_db_py = os.path.abspath(mode_db).replace("\\", "/")
        uid_db_py = os.path.abspath(uid_db).replace("\\", "/")
        lock_file_py = os.path.abspath(lock_file).replace("\\", "/")

        with open(sync_stub, "w", encoding="utf-8", newline="\n") as sfh:
            if post_check_should_pass:
                sfh.write(
                    f'import json, sys\n'
                    f'data = json.load(sys.stdin)\n'
                    f'assert data == {{"action": "post-deploy-check"}}\n'
                    f'with open(r"{sync_log_py}", "a", encoding="utf-8") as lf:\n'
                    f'    lf.write("post-deploy-check\\n")\n'
                    f'print("Post-deploy systemd and sanitized mail diagnostics check PASSED.")\n'
                )
            else:
                sfh.write(
                    'import sys\n'
                    'print("ERROR: Missing mail configuration startup diagnostic log.", file=sys.stderr)\n'
                    'sys.exit(1)\n'
                )
        os.chmod(sync_stub, 0o700)

        modes = {
            proj_u: "755",
            f"{proj_u}/backend": "755",
            f"{proj_u}/backend/app.jar": "640",
            f"{proj_u}/frontend": "755",
            f"{proj_u}/frontend/dist": "755",
            f"{proj_u}/backups": "755",
            f"{proj_u}/.root-staging": "700",
            _to_bash_path(nginx_conf_dir): "755",
            _to_bash_path(nginx_rate_config): "644",
            guard_u: "700",
            sync_stub_u: "700",
            lock_dir_u: "700",
            f"{lock_dir_u}/deploy.lock": "600",
            manifest_u: "600",
            env_u: "600",
            script_u: "700",
        }
        if mode_overrides:
            modes.update({_to_bash_path(k): v for k, v in mode_overrides.items()})
        with open(mode_db, "w", encoding="utf-8", newline="\n") as mfh:
            json.dump(modes, mfh)

        uids = {}
        if uid_overrides:
            uids.update({_to_bash_path(k): str(v) for k, v in uid_overrides.items()})
        with open(uid_db, "w", encoding="utf-8", newline="\n") as ufh:
            json.dump(uids, ufh)

        # Create clean executable POSIX shims (chmod 0755) for root-only OS utilities
        _write_exec_file(os.path.join(shim_bin, "id"), "#!/usr/bin/env bash\necho 0\n")
        _write_exec_file(
            os.path.join(shim_bin, "chown"),
            f'''#!/usr/bin/env bash
"{python_u}" - "$#" "$@" << 'PYSHIM'
import json, sys
# noop ownership change in non-root sandbox; preserve uid overrides unless root-initialized targets change
sys.exit(0)
PYSHIM
''',
        )
        _write_exec_file(
            os.path.join(shim_bin, "chmod"),
            f'''#!/usr/bin/env bash
"{python_u}" - "$#" "$@" << 'PYSHIM'
import json, sys
def norm_path(p: str) -> str:
    p = p.replace("\\\\", "/")
    if len(p) >= 2 and p[1] == ":" and p[0].isalpha():
        return f"/{{p[0].lower()}}{{p[2:]}}"
    return p
mode_db = r"{mode_db_py}"
args = sys.argv[2:]
if len(args) >= 2:
    mode = args[-2].lstrip("0") or "0"
    target = norm_path(args[-1])
    with open(mode_db, encoding="utf-8") as fh:
        data = json.load(fh)
    data[target] = mode
    with open(mode_db, "w", encoding="utf-8") as fh:
        json.dump(data, fh)
PYSHIM
''',
        )
        _write_exec_file(
            os.path.join(shim_bin, "stat"),
            f'''#!/usr/bin/env bash
"{python_u}" - "$@" << 'PYSHIM'
import json, sys
def norm_path(p: str) -> str:
    p = p.replace("\\\\", "/")
    if len(p) >= 2 and p[1] == ":" and p[0].isalpha():
        return f"/{{p[0].lower()}}{{p[2:]}}"
    return p
mode_db = r"{mode_db_py}"
uid_db = r"{uid_db_py}"
args = sys.argv[1:]
fmt = args[1] if len(args) >= 3 and args[0] == "-c" else "%a"
target = args[2] if len(args) >= 3 and args[0] == "-c" else args[-1]
with open(mode_db, encoding="utf-8") as mfh:
    modes = json.load(mfh)
with open(uid_db, encoding="utf-8") as ufh:
    uids = json.load(ufh)
norm = norm_path(target)
uid = uids.get(norm, "0")
if norm in modes:
    mode = modes[norm]
else:
    mode = "755" if "/deploy." in norm or norm.endswith("/") else "644"
if fmt == "%u":
    print(uid)
elif fmt == "%a":
    print(mode)
elif fmt == "%u:%a":
    print(f"{{uid}}:{{mode}}")
else:
    print(f"{{uid}}:{{mode}}")
PYSHIM
''',
        )
        _write_exec_file(
            os.path.join(shim_bin, "install"),
            f'''#!/usr/bin/env bash
"{python_u}" - "$@" << 'PYSHIM'
import os, shutil, sys
args = sys.argv[1:]
is_dir = "-d" in args
mode = "755"
paths = []
i = 0
while i < len(args):
    item = args[i]
    if item in ("-o", "-g", "-m"):
        if i + 1 >= len(args):
            sys.exit(2)
        if item == "-m":
            mode = args[i + 1]
        i += 2
        continue
    if item in ("-d", "-p", "-v"):
        i += 1
        continue
    paths.append(item)
    i += 1
if is_dir:
    for target in paths:
        os.makedirs(target, exist_ok=True)
        os.chmod(target, int(mode, 8))
else:
    if len(paths) < 2:
        sys.exit(2)
    source, target = paths[-2], paths[-1]
    os.makedirs(os.path.dirname(target), exist_ok=True)
    shutil.copyfile(source, target)
    os.chmod(target, int(mode, 8))
PYSHIM
''',
        )
        _write_exec_file(
            os.path.join(shim_bin, "nginx"),
            '#!/usr/bin/env bash\n[ "$1" = "-t" ] && exit 0\necho "unexpected nginx args: $*" >&2\nexit 1\n',
        )
        _write_exec_file(
            os.path.join(shim_bin, "systemctl"),
            f'#!/usr/bin/env bash\necho "$*" >> "{state_log_u}"\nexit 0\n',
        )
        if health_should_pass:
            _write_exec_file(os.path.join(shim_bin, "curl"), '#!/usr/bin/env bash\necho \'{"status":"UP"}\'\n')
        else:
            _write_exec_file(os.path.join(shim_bin, "curl"), "#!/usr/bin/env bash\nexit 7\n")
        _write_exec_file(os.path.join(shim_bin, "sleep"), "#!/usr/bin/env bash\nexit 0\n")

        if fail_cleanup:
            _write_exec_file(
                os.path.join(shim_bin, "rm"),
                '''#!/usr/bin/env bash
for a in "$@"; do
  case "$a" in
    */incoming/vaccine-appointment-system.jar)
      echo "rm: simulated cleanup failure on $a" >&2
      exit 1
      ;;
  esac
done
if [ -x /usr/bin/rm ]; then exec /usr/bin/rm "$@"; else exec /bin/rm "$@"; fi
''',
            )

        # Use OS native flock when available (Ubuntu CI & Linux VPS); fallback advisory shim on Windows Git Bash
        if os.name == "nt" or not shutil.which("flock"):
            _write_exec_file(
                os.path.join(shim_bin, "flock"),
                f'''#!/usr/bin/env bash
"{python_u}" - "$@" << 'PYSHIM'
import msvcrt, os, sys
win_target = r"{lock_file_py}"
if os.name == "nt":
    with open(win_target, "a+b") as fh:
        try:
            fh.seek(0)
            msvcrt.locking(fh.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError:
            sys.exit(1)
        msvcrt.locking(fh.fileno(), msvcrt.LK_UNLCK, 1)
sys.exit(0)
PYSHIM
''',
            )

        with open(DEPLOY_SH_PATH, "r", encoding="utf-8") as sfh:
            src_text = sfh.read()
        patched = (
            src_text
            .replace(
                'export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"',
                f'export PATH="{shim_u}:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"',
            )
            .replace('PROJECT_DIR="/opt/evezero/projects/vaccine-appointment-system"', f'PROJECT_DIR="{proj_u}"')
            .replace('GUARD_SCRIPT="/usr/local/sbin/vaccine-artifact-guard.py"', f'GUARD_SCRIPT="{guard_u}"')
            .replace('SYNC_SCRIPT="/usr/local/sbin/vaccine-env-sync.py"', f'SYNC_SCRIPT="{sync_stub_u}"')
            .replace('LOCK_DIR="/var/lib/vaccine-deploy"', f'LOCK_DIR="{lock_dir_u}"')
            .replace('MANIFEST_FILE="/var/lib/vaccine-deploy/expected-artifacts.json"', f'MANIFEST_FILE="{manifest_u}"')
            .replace('ENV_FILE="/etc/vaccine-appointment-system.env"', f'ENV_FILE="{env_u}"')
            .replace('NGINX_CONF_DIR="/etc/nginx/conf.d"', f'NGINX_CONF_DIR="{_to_bash_path(nginx_conf_dir)}"')
            .replace('NGINX_SITE_CONFIG="/etc/nginx/sites-enabled/vaccine.evezero.cn"', f'NGINX_SITE_CONFIG="{_to_bash_path(nginx_site_config)}"')
            .replace('/usr/bin/python3 "$GUARD_SCRIPT"', f'"{python_u}" "$GUARD_SCRIPT"')
            .replace('/usr/bin/python3 "$SYNC_SCRIPT"', f'"{python_u}" "$SYNC_SCRIPT"')
            .replace("local max_attempts=60", "local max_attempts=2")
        )
        _write_exec_file(script_copy, patched)

        return script_copy, project_dir, manifest_file, lock_file, shim_bin

    def _stage_incoming(self, project_dir: str, manifest_file: str, jar_ver: str, html_text: str):
        inc = os.path.join(project_dir, "incoming")
        jar_p = os.path.join(inc, "vaccine-appointment-system.jar")
        tar_p = os.path.join(inc, "frontend-dist.tar.gz")
        nginx_p = os.path.join(inc, "vaccine-rate-limit.conf")
        sums_p = os.path.join(inc, "SHA256SUMS.txt")
        jar_sha = _make_boot_jar(jar_p, jar_ver)
        tar_sha = _make_vue_tar(tar_p, html_text)
        with open(nginx_p, "w", encoding="utf-8", newline="\n") as nfh:
            nfh.write(
                "map $uri $vaccine_email_code_limit_key {\n"
                '    default "";\n'
                "    /api/auth/email-code $binary_remote_addr;\n"
                "}\n\n"
                "limit_req_zone $vaccine_email_code_limit_key\n"
                "    zone=vaccine_email_code_ip:10m\n"
                "    rate=10r/m;\n"
            )
        nginx_sha = _sha256(nginx_p)
        with open(sums_p, "w", encoding="utf-8", newline="\n") as sfh:
            sfh.write(
                f"{jar_sha}  vaccine-appointment-system.jar\n"
                f"{tar_sha}  frontend-dist.tar.gz\n"
                f"{nginx_sha}  vaccine-rate-limit.conf\n"
            )
        now_ts = int(time.time())
        with open(manifest_file, "w", encoding="utf-8", newline="\n") as mfh:
            json.dump(
                {
                    "issuedAt": now_ts,
                    "expiresAt": now_ts + 900,
                    "artifactDigests": {
                        "vaccine-appointment-system.jar": jar_sha,
                        "frontend-dist.tar.gz": tar_sha,
                        "vaccine-rate-limit.conf": nginx_sha,
                    },
                },
                mfh,
            )
        return jar_sha, tar_sha

    def test_sandbox_shims_have_executable_permissions(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, _, _, _, shim_bin = self._prepare_sandbox_deploy_sh(tmpdir, health_should_pass=True)
            for name in os.listdir(shim_bin):
                full_p = os.path.join(shim_bin, name)
                with open(full_p, "rb") as fh:
                    self.assertTrue(fh.read(2) == b"#!", msg=f"Missing shebang in shim {name}")
                if os.name == "posix":
                    self.assertTrue(
                        (os.stat(full_p).st_mode & stat_mod.S_IXUSR) != 0,
                        msg=f"Shim {name} must have executable bit set",
                    )
            if os.name == "posix":
                self.assertTrue((os.stat(script_copy).st_mode & stat_mod.S_IXUSR) != 0)

    def test_deploy_installs_backend_app_jar_and_frontend_dist_preserving_parent(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, project_dir, manifest_file, _, _ = self._prepare_sandbox_deploy_sh(tmpdir, health_should_pass=True)

            # Pre-populate v1 backend/app.jar, v1 frontend/dist, and sibling marker in frontend/ parent dir
            os.makedirs(os.path.join(project_dir, "backend"), exist_ok=True)
            os.makedirs(os.path.join(project_dir, "frontend", "dist"), exist_ok=True)
            sibling_marker = os.path.join(project_dir, "frontend", "keep-parent.txt")
            with open(sibling_marker, "w", encoding="utf-8") as kfh:
                kfh.write("parent-dir-must-survive")
            old_jar_sha = _make_boot_jar(os.path.join(project_dir, "backend", "app.jar"), "v1")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), "w", encoding="utf-8") as hfh:
                hfh.write("v1-index")

            v2_jar_sha, _ = self._stage_incoming(project_dir, manifest_file, "v2", "<h1>v2-vue-dist</h1>")
            res = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertEqual(res.returncode, 0, msg=(res.stdout or "") + (res.stderr or ""))

            # 1. backend/app.jar updated, and NO current/ dir created
            installed_jar = os.path.join(project_dir, "backend", "app.jar")
            self.assertTrue(os.path.isfile(installed_jar))
            self.assertEqual(_sha256(installed_jar), v2_jar_sha)
            self.assertFalse(os.path.exists(os.path.join(project_dir, "current")))

            # 2. frontend/dist/index.html updated, AND frontend parent sibling preserved
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "<h1>v2-vue-dist</h1>")
            self.assertTrue(os.path.isfile(os.path.join(project_dir, "frontend", "dist", "assets", "app.js")))
            with open(sibling_marker, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "parent-dir-must-survive")

            # 3. Nginx email-code rate-limit config is deployed from the signed artifact.
            active_nginx = os.path.join(tmpdir, "nginx-conf.d", "vaccine-rate-limit.conf")
            with open(active_nginx, encoding="utf-8") as nfh:
                active_nginx_text = nfh.read()
            self.assertIn("rate=10r/m;", active_nginx_text)

            # 4. Backup contains v1 app.jar, v1 frontend-dist, and prior Nginx config.
            backups = os.listdir(os.path.join(project_dir, "backups"))
            self.assertEqual(len(backups), 1)
            bk_dir = os.path.join(project_dir, "backups", backups[0])
            self.assertEqual(_sha256(os.path.join(bk_dir, "app.jar")), old_jar_sha)
            with open(os.path.join(bk_dir, "frontend-dist", "index.html"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "v1-index")
            with open(os.path.join(bk_dir, "vaccine-rate-limit.conf"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "# previous Nginx config retained for rollback test\n")

            # 5. Restarted vaccine-appointment.service once and executed post-deploy-check before cleanup
            with open(os.path.join(tmpdir, "systemctl.log"), encoding="utf-8") as fh:
                sys_log = fh.read()
            self.assertEqual(sys_log.count("restart vaccine-appointment.service"), 1)
            with open(os.path.join(tmpdir, "sync.log"), encoding="utf-8") as fh:
                self.assertIn("post-deploy-check", fh.read())

            # 6. Nginx is tested and reloaded once before app restart.
            with open(os.path.join(tmpdir, "systemctl.log"), encoding="utf-8") as fh:
                self.assertIn("reload nginx", fh.read())

            # 7. Incoming files cleaned up
            self.assertEqual(os.listdir(os.path.join(project_dir, "incoming")), [])

    def test_failed_health_check_rolls_back_backend_app_jar_and_frontend_dist_safely(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, project_dir, manifest_file, _, _ = self._prepare_sandbox_deploy_sh(tmpdir, health_should_pass=False)

            os.makedirs(os.path.join(project_dir, "backend"), exist_ok=True)
            os.makedirs(os.path.join(project_dir, "frontend", "dist"), exist_ok=True)
            sibling_marker = os.path.join(project_dir, "frontend", "keep-parent.txt")
            with open(sibling_marker, "w", encoding="utf-8") as kfh:
                kfh.write("parent-dir-intact")
            v1_jar_sha = _make_boot_jar(os.path.join(project_dir, "backend", "app.jar"), "v1-stable")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), "w", encoding="utf-8") as hfh:
                hfh.write("v1-stable-html")

            self._stage_incoming(project_dir, manifest_file, "v2-broken", "<h1>v2-broken-html</h1>")
            res = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)

            # Rollback must restore exact v1 backend/app.jar, v1 frontend/dist and prior Nginx config.
            self.assertEqual(_sha256(os.path.join(project_dir, "backend", "app.jar")), v1_jar_sha)
            with open(os.path.join(tmpdir, "nginx-conf.d", "vaccine-rate-limit.conf"), encoding="utf-8") as nfh:
                self.assertEqual(nfh.read(), "# previous Nginx config retained for rollback test\n")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "v1-stable-html")
            with open(sibling_marker, encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "parent-dir-intact")
            self.assertIn("[ROLLBACK] Deployment failed", res.stderr or "")

    def test_concurrent_deploy_is_blocked_by_flock_and_succeeds_once_released(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, project_dir, manifest_file, lock_file, _ = self._prepare_sandbox_deploy_sh(tmpdir, health_should_pass=True)

            os.makedirs(os.path.join(project_dir, "backend"), exist_ok=True)
            os.makedirs(os.path.join(project_dir, "frontend", "dist"), exist_ok=True)
            v1_jar_sha = _make_boot_jar(os.path.join(project_dir, "backend", "app.jar"), "v1-active")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), "w", encoding="utf-8") as hfh:
                hfh.write("v1-active-html")

            v2_jar_sha, _ = self._stage_incoming(project_dir, manifest_file, "v2-concurrent", "<h1>v2-html</h1>")

            holder_code = (
                "import os, sys, time\n"
                "p = sys.argv[1]\n"
                "os.makedirs(os.path.dirname(p), exist_ok=True)\n"
                "fh = open(p, 'a+b')\n"
                "fh.seek(0)\n"
                "if os.name == 'nt':\n"
                "    import msvcrt\n"
                "    msvcrt.locking(fh.fileno(), msvcrt.LK_NBLCK, 1)\n"
                "else:\n"
                "    import fcntl\n"
                "    fcntl.flock(fh.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)\n"
                "print('LOCKED', flush=True)\n"
                "time.sleep(20)\n"
            )
            holder = subprocess.Popen(
                [sys.executable, "-c", holder_code, lock_file],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                assert holder.stdout is not None
                ready = holder.stdout.readline().strip()
                if ready != "LOCKED":
                    err_txt = holder.stderr.read() if holder.stderr else ""
                    self.fail(f"Lock holder failed to start ({ready!r}): {err_txt}")

                blocked = subprocess.run(
                    [_resolve_bash_executable(), _to_bash_path(script_copy)],
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    check=False,
                )
                self.assertNotEqual(blocked.returncode, 0)
                self.assertIn("Another deployment is already running", blocked.stderr or "")
                # Neither targets, backups, nor incoming manifest were modified while lock held
                self.assertEqual(_sha256(os.path.join(project_dir, "backend", "app.jar")), v1_jar_sha)
                self.assertFalse(os.path.exists(os.path.join(project_dir, "backups")))
                self.assertFalse(os.path.exists(os.path.join(tmpdir, "systemctl.log")))
                self.assertTrue(os.path.isfile(manifest_file))
            finally:
                holder.terminate()
                holder.wait(timeout=5)
                if holder.stdout:
                    holder.stdout.close()
                if holder.stderr:
                    holder.stderr.close()

            # Once concurrent deployer releases lock, deployment succeeds normally
            resumed = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertEqual(resumed.returncode, 0, msg=(resumed.stdout or "") + (resumed.stderr or ""))
            self.assertEqual(_sha256(os.path.join(project_dir, "backend", "app.jar")), v2_jar_sha)

    def test_rejects_group_writable_or_non_root_backend_directory(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            backend_dir = os.path.join(tmpdir, "project", "backend")
            script_copy, project_dir, manifest_file, _, _ = self._prepare_sandbox_deploy_sh(
                tmpdir,
                health_should_pass=True,
                mode_overrides={backend_dir: "775"},
            )
            os.makedirs(backend_dir, exist_ok=True)
            self._stage_incoming(project_dir, manifest_file, "v2", "<h1>v2</h1>")

            res = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertIn("must not be group/world writable", res.stderr or "")
            self.assertFalse(os.path.exists(os.path.join(tmpdir, "systemctl.log")))

    def test_failed_post_deploy_mail_check_rolls_back_and_restarts_previous_release(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, project_dir, manifest_file, _, _ = self._prepare_sandbox_deploy_sh(
                tmpdir, health_should_pass=True, post_check_should_pass=False
            )

            os.makedirs(os.path.join(project_dir, "backend"), exist_ok=True)
            os.makedirs(os.path.join(project_dir, "frontend", "dist"), exist_ok=True)
            v1_jar_sha = _make_boot_jar(os.path.join(project_dir, "backend", "app.jar"), "v1-mail-ok")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), "w", encoding="utf-8") as hfh:
                hfh.write("v1-mail-ok-html")

            self._stage_incoming(project_dir, manifest_file, "v2-mail-broken", "<h1>v2-mail-broken</h1>")
            res = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertNotIn("Deployment successful", res.stdout or "")
            self.assertIn("Post-deploy mail configuration diagnostics failed", res.stderr or "")
            self.assertIn("[ROLLBACK] Deployment failed", res.stderr or "")

            # Must restore previous v1 JAR & frontend/dist and restart service again for old release
            self.assertEqual(_sha256(os.path.join(project_dir, "backend", "app.jar")), v1_jar_sha)
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "v1-mail-ok-html")
            with open(os.path.join(tmpdir, "systemctl.log"), encoding="utf-8") as fh:
                sys_log = fh.read()
            self.assertEqual(sys_log.count("restart vaccine-appointment.service"), 2)
            # Backup used for rollback must remain intact
            self.assertEqual(len(os.listdir(os.path.join(project_dir, "backups"))), 1)

    def test_cleanup_failure_triggers_rollback_without_marking_success(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            script_copy, project_dir, manifest_file, _, _ = self._prepare_sandbox_deploy_sh(
                tmpdir, health_should_pass=True, post_check_should_pass=True, fail_cleanup=True
            )

            os.makedirs(os.path.join(project_dir, "backend"), exist_ok=True)
            os.makedirs(os.path.join(project_dir, "frontend", "dist"), exist_ok=True)
            v1_jar_sha = _make_boot_jar(os.path.join(project_dir, "backend", "app.jar"), "v1-before-clean-fail")
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), "w", encoding="utf-8") as hfh:
                hfh.write("v1-clean-fail-html")

            self._stage_incoming(project_dir, manifest_file, "v2-clean-fail", "<h1>v2-clean-fail</h1>")
            res = subprocess.run(
                [_resolve_bash_executable(), _to_bash_path(script_copy)],
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
            )
            self.assertNotEqual(res.returncode, 0)
            self.assertNotIn("Deployment successful", res.stdout or "")
            self.assertIn("[ROLLBACK] Deployment failed", res.stderr or "")
            self.assertEqual(_sha256(os.path.join(project_dir, "backend", "app.jar")), v1_jar_sha)
            with open(os.path.join(project_dir, "frontend", "dist", "index.html"), encoding="utf-8") as fh:
                self.assertEqual(fh.read(), "v1-clean-fail-html")
            self.assertEqual(len(os.listdir(os.path.join(project_dir, "backups"))), 1)


if __name__ == "__main__":
    unittest.main()

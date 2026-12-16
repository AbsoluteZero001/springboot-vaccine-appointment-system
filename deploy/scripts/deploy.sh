#!/usr/bin/env bash
# ==============================================================================
# 疫苗预约系统 - 生产部署入口（Root 独占暂存边界 + 真实路径对齐版）
# 安装路径：/opt/evezero/projects/vaccine-appointment-system/deploy.sh
# 权限要求：root:root，0700（deploy 用户只可通过固定 sudoers 无参数执行，禁止修改）
#
# 真实生产目录结构：
# - 后端 JAR：/opt/evezero/projects/vaccine-appointment-system/backend/app.jar (root:vaccine, 0640)
# - 前端站点：/opt/evezero/projects/vaccine-appointment-system/frontend/dist/ (Nginx root，保留 frontend 父目录)
# - 环境配置：/etc/vaccine-appointment-system.env
# - Systemd：vaccine-appointment.service (User=vaccine, Group=vaccine)
# - 健康检查：http://127.0.0.1:8081/actuator/health
# ==============================================================================
set -euo pipefail

export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
umask 077

if [ "$#" -ne 0 ]; then
  echo "ERROR: deploy.sh accepts no command-line arguments." >&2
  exit 1
fi

if [ "$(id -u)" -ne 0 ]; then
  echo "ERROR: deploy.sh must execute as root." >&2
  exit 1
fi

PROJECT_DIR="/opt/evezero/projects/vaccine-appointment-system"
INCOMING_DIR="${PROJECT_DIR}/incoming"
BACKEND_DIR="${PROJECT_DIR}/backend"
BACKEND_JAR="${BACKEND_DIR}/app.jar"
FRONTEND_PARENT_DIR="${PROJECT_DIR}/frontend"
FRONTEND_DIST_DIR="${FRONTEND_PARENT_DIR}/dist"
NGINX_CONF_DIR="/etc/nginx/conf.d"
NGINX_RATE_LIMIT_CONFIG="${NGINX_CONF_DIR}/vaccine-rate-limit.conf"
NGINX_SITE_CONFIG="/etc/nginx/sites-enabled/vaccine.evezero.cn"
BACKUP_DIR="${PROJECT_DIR}/backups"
STAGING_BASE="${PROJECT_DIR}/.root-staging"

GUARD_SCRIPT="/usr/local/sbin/vaccine-artifact-guard.py"
SYNC_SCRIPT="/usr/local/sbin/vaccine-env-sync.py"
LOCK_DIR="/var/lib/vaccine-deploy"
LOCK_FILE="${LOCK_DIR}/deploy.lock"
MANIFEST_FILE="/var/lib/vaccine-deploy/expected-artifacts.json"
ENV_FILE="/etc/vaccine-appointment-system.env"
SERVICE_NAME="vaccine-appointment.service"
RUNTIME_USER="vaccine"
RUNTIME_GROUP="vaccine"
HEALTH_URL="http://127.0.0.1:8081/actuator/health"
KEEP_BACKUPS=5

TIMESTAMP="$(date +%Y%m%d-%H%M%S)"
RUN_BACKUP_DIR="${BACKUP_DIR}/${TIMESTAMP}"
STAGING_DIR=""
BACKUP_CREATED=0
APP_RELEASE_UPDATED=0
NGINX_CONFIG_UPDATED=0
NGINX_CONFIG_WAS_PRESENT=0
DEPLOY_SUCCEEDED=0

log_msg() { echo "$1"; }
err_msg() { echo "$1" >&2; }

assert_root_owned_safe_dir() {
  local target="$1"
  local exact_mode="${2:-}"
  if [ -L "$target" ] || [ ! -d "$target" ]; then
    err_msg "ERROR: Directory missing or is a symbolic link: ${target}"
    exit 1
  fi
  local uid mode
  uid="$(stat -c '%u' "$target")"
  mode="$(stat -c '%a' "$target")"
  if [ "$uid" != "0" ]; then
    err_msg "ERROR: ${target} must be owned by root (uid 0), found uid=${uid}."
    exit 1
  fi
  if [ -n "$exact_mode" ]; then
    if [ "$mode" != "$exact_mode" ]; then
      err_msg "ERROR: ${target} must have mode ${exact_mode}, found ${mode}."
      exit 1
    fi
  elif [ $(( 8#${mode} & 8#022 )) -ne 0 ]; then
    err_msg "ERROR: ${target} must not be group/world writable (mode=${mode})."
    exit 1
  fi
}

assert_root_private_file() {
  local target="$1"
  local exact_mode="${2:-}"
  if [ -L "$target" ] || [ ! -f "$target" ]; then
    err_msg "ERROR: Critical file missing or is a symbolic link: ${target}"
    exit 1
  fi
  local uid mode
  uid="$(stat -c '%u' "$target")"
  mode="$(stat -c '%a' "$target")"
  if [ "$uid" != "0" ]; then
    err_msg "ERROR: ${target} must be owned by root (uid 0), found uid=${uid}."
    exit 1
  fi
  if [ -n "$exact_mode" ]; then
    if [ "$mode" != "$exact_mode" ]; then
      err_msg "ERROR: ${target} must have mode ${exact_mode}, found ${mode}."
      exit 1
    fi
  elif [ $(( 8#${mode} & 8#077 )) -ne 0 ]; then
    err_msg "ERROR: ${target} must not grant group/world access (mode=${mode})."
    exit 1
  fi
}

cleanup_staging() {
  if [ -n "$STAGING_DIR" ] && [ -d "$STAGING_DIR" ]; then
    rm -rf -- "$STAGING_DIR"
  fi
}

wait_for_health() {
  local max_attempts=60
  local i=1
  while [ "$i" -le "$max_attempts" ]; do
    if systemctl is-active --quiet "$SERVICE_NAME"; then
      local resp
      resp="$(curl -fsS --connect-timeout 2 --max-time 5 "$HEALTH_URL" 2>/dev/null || true)"
      if printf '%s' "$resp" | grep -Eq '"status"[[:space:]]*:[[:space:]]*"UP"'; then
        return 0
      fi
    fi
    echo "[HEALTH] Waiting... ${i}/${max_attempts}"
    sleep 2
    i=$((i + 1))
  done
  return 1
}

rollback_release() {
  if [ "$BACKUP_CREATED" -ne 1 ] || [ ! -d "$RUN_BACKUP_DIR" ]; then
    err_msg "[ROLLBACK] No backup created yet; skipping file rollback."
    return 1
  fi

  err_msg "[ROLLBACK] Deployment failed; restoring previous release from ${RUN_BACKUP_DIR}..."
  if [ "$NGINX_CONFIG_UPDATED" -eq 1 ]; then
    err_msg "[ROLLBACK] Restoring previous Nginx email-code rate-limit config..."
    if [ "$NGINX_CONFIG_WAS_PRESENT" -eq 1 ] && [ -f "${RUN_BACKUP_DIR}/vaccine-rate-limit.conf" ]; then
      local nginx_rb="${NGINX_CONF_DIR}/.vaccine-rate-limit.conf.rollback.${TIMESTAMP}"
      install -o root -g root -m 0644 "${RUN_BACKUP_DIR}/vaccine-rate-limit.conf" "$nginx_rb"
      mv -f "$nginx_rb" "$NGINX_RATE_LIMIT_CONFIG"
    else
      rm -f -- "$NGINX_RATE_LIMIT_CONFIG"
    fi
    if nginx -t && systemctl reload nginx; then
      err_msg "[ROLLBACK] Previous Nginx config restored and reloaded."
    else
      err_msg "[ROLLBACK] CRITICAL: Nginx config restore/reload failed; inspect nginx -t and service logs."
    fi
    NGINX_CONFIG_UPDATED=0
  fi
  if [ "$APP_RELEASE_UPDATED" -eq 1 ] && [ -f "${RUN_BACKUP_DIR}/app.jar" ]; then
    local rb_jar="${BACKEND_DIR}/.app.jar.rollback.${TIMESTAMP}"
    cp -f "${RUN_BACKUP_DIR}/app.jar" "$rb_jar"
    chown root:"${RUNTIME_GROUP}" "$rb_jar"
    chmod 0640 "$rb_jar"
    mv -f "$rb_jar" "$BACKEND_JAR"
  fi

  if [ "$APP_RELEASE_UPDATED" -eq 1 ] && [ -d "${RUN_BACKUP_DIR}/frontend-dist" ]; then
    local rb_dist="${FRONTEND_PARENT_DIR}/.dist.rollback.${TIMESTAMP}"
    local rb_failed="${FRONTEND_PARENT_DIR}/.dist.failed.${TIMESTAMP}"
    rm -rf -- "$rb_dist" "$rb_failed"
    cp -a "${RUN_BACKUP_DIR}/frontend-dist" "$rb_dist"
    if [ -d "$FRONTEND_DIST_DIR" ]; then
      mv -f "$FRONTEND_DIST_DIR" "$rb_failed"
    fi
    mv -f "$rb_dist" "$FRONTEND_DIST_DIR"
    rm -rf -- "$rb_failed"
  fi

  if [ "$APP_RELEASE_UPDATED" -eq 1 ]; then
    systemctl restart "$SERVICE_NAME" || true
    if wait_for_health; then
      err_msg "[ROLLBACK] Previous release restored and healthy."
    else
      err_msg "[ROLLBACK] CRITICAL: Service still failed health check after rollback; inspect journalctl -u ${SERVICE_NAME}."
    fi
    APP_RELEASE_UPDATED=0
  fi
}

on_exit() {
  local exit_code=$?
  cleanup_staging
  if [ "$exit_code" -ne 0 ] && [ "$DEPLOY_SUCCEEDED" -ne 1 ]; then
    rollback_release || true
  fi
  exit "$exit_code"
}
trap on_exit EXIT

echo "========================================"
echo " Vaccine Appointment System Deploy"
echo " ${TIMESTAMP}"
echo "========================================"
echo ""

# ------------------------------------------------------------------------------
# [0/8] 获取本机部署互斥锁（flock 非阻塞锁，避免手动部署与 CI 部署并发冲突）
# 注：保留 LOCK_FILE 不 unlink，防止并发进程打开不同 inode 导致锁失效
# ------------------------------------------------------------------------------
if [ -L "$LOCK_DIR" ]; then
  err_msg "ERROR: Lock directory must not be a symbolic link: ${LOCK_DIR}"
  exit 1
fi
install -d -o root -g root -m 0700 "$LOCK_DIR"
assert_root_owned_safe_dir "$LOCK_DIR" "700"
if [ -e "$LOCK_FILE" ] && { [ -L "$LOCK_FILE" ] || [ ! -f "$LOCK_FILE" ]; }; then
  err_msg "ERROR: Deployment lock file must be a regular non-symlink file: ${LOCK_FILE}"
  exit 1
fi
exec 9>>"$LOCK_FILE"
chown root:root "$LOCK_FILE"
chmod 0600 "$LOCK_FILE"
if ! flock -n 9; then
  err_msg "ERROR: Another deployment is already running (failed to acquire flock on ${LOCK_FILE})."
  exit 1
fi

# ------------------------------------------------------------------------------
# 前置安全边界确认：目录所有权、权限、符号链接及关键文件校验
# ------------------------------------------------------------------------------
if [ -L "$0" ] || [ ! -f "$0" ]; then
  err_msg "ERROR: deploy.sh path must be a regular non-symlink file: $0"
  exit 1
fi
self_uid="$(stat -c '%u' "$0")"
self_mode="$(stat -c '%a' "$0")"
if [ "$self_uid" != "0" ] || [ $(( 8#${self_mode} & 8#022 )) -ne 0 ]; then
  err_msg "ERROR: $0 must be owned by root and not group/world writable (uid=${self_uid}, mode=${self_mode})."
  exit 1
fi

if [ -L "$PROJECT_DIR" ] || [ -L "$BACKEND_DIR" ] || [ -L "$BACKEND_JAR" ] \
   || [ -L "$FRONTEND_PARENT_DIR" ] || [ -L "$FRONTEND_DIST_DIR" ] \
   || [ -L "$BACKUP_DIR" ] || [ -L "$STAGING_BASE" ]; then
  err_msg "ERROR: Deployment directory hierarchy or targets must not contain symbolic links."
  exit 1
fi
assert_root_owned_safe_dir "$PROJECT_DIR"
assert_root_owned_safe_dir "$NGINX_CONF_DIR"
if [ ! -f "$NGINX_SITE_CONFIG" ]; then
  err_msg "ERROR: Expected vaccine Nginx site config is missing: ${NGINX_SITE_CONFIG}"
  exit 1
fi
if ! grep -Fq 'limit_req zone=vaccine_email_code_ip burst=5 nodelay;' "$NGINX_SITE_CONFIG" \
   || ! grep -Fq 'limit_req_status 429;' "$NGINX_SITE_CONFIG"; then
  err_msg "ERROR: Vaccine site config must retain the /api/ email-code IP limit_req rule and HTTP 429 status."
  exit 1
fi
if [ -d "$BACKEND_DIR" ]; then
  assert_root_owned_safe_dir "$BACKEND_DIR"
fi
if [ -e "$BACKEND_JAR" ]; then
  if [ ! -f "$BACKEND_JAR" ]; then
    err_msg "ERROR: Existing backend target ${BACKEND_JAR} must be a regular file."
    exit 1
  fi
  jar_uid="$(stat -c '%u' "$BACKEND_JAR")"
  jar_mode="$(stat -c '%a' "$BACKEND_JAR")"
  if [ "$jar_uid" != "0" ] || [ $(( 8#${jar_mode} & 8#022 )) -ne 0 ]; then
    err_msg "ERROR: Existing ${BACKEND_JAR} must be owned by root and not group/world writable (uid=${jar_uid}, mode=${jar_mode})."
    exit 1
  fi
fi
if [ -d "$FRONTEND_PARENT_DIR" ]; then
  assert_root_owned_safe_dir "$FRONTEND_PARENT_DIR"
fi
if [ -e "$FRONTEND_DIST_DIR" ]; then
  assert_root_owned_safe_dir "$FRONTEND_DIST_DIR"
fi
if [ -d "$BACKUP_DIR" ]; then
  assert_root_owned_safe_dir "$BACKUP_DIR"
fi

assert_root_private_file "$GUARD_SCRIPT" "700"
assert_root_private_file "$SYNC_SCRIPT" "700"
assert_root_private_file "$ENV_FILE"
assert_root_private_file "$MANIFEST_FILE" "600"

install -d -o root -g root -m 0755 "$BACKEND_DIR" "$FRONTEND_PARENT_DIR" "$BACKUP_DIR"
install -d -o root -g root -m 0700 "$STAGING_BASE"
assert_root_owned_safe_dir "$BACKEND_DIR"
assert_root_owned_safe_dir "$FRONTEND_PARENT_DIR"
assert_root_owned_safe_dir "$BACKUP_DIR"
assert_root_owned_safe_dir "$STAGING_BASE" "700"

STAGING_DIR="$(mktemp -d "${STAGING_BASE}/deploy.XXXXXX")"
chown root:root "$STAGING_DIR"
chmod 0700 "$STAGING_DIR"

# ------------------------------------------------------------------------------
# [1/10] 检查 incoming 文件 & [2/10] 复制至 Root 私有暂存并双重校验 (SHA256SUMS + 签名封存清单)
# ------------------------------------------------------------------------------
log_msg "[1/10] Checking incoming artifacts and snapshotting into root-private staging..."
if [ ! -d "$INCOMING_DIR" ] || [ -L "$INCOMING_DIR" ]; then
  err_msg "ERROR: Invalid incoming directory: ${INCOMING_DIR}"
  exit 1
fi

log_msg "[2/10] Verifying SHA256 against SHA256SUMS.txt and signed CI manifest (JAR, frontend TAR, Nginx config)..."
guard_args=(--incoming-dir "$INCOMING_DIR" --staging-dir "$STAGING_DIR" --manifest-file "$MANIFEST_FILE")
if [ -z "${SUDO_USER:-}" ] && [ "${ALLOW_MANUAL_ROOT_DEPLOY:-0}" = "1" ]; then
  log_msg "[WARN] Direct root manual deploy with --skip-manifest enabled."
  guard_args+=(--skip-manifest)
fi
/usr/bin/python3 "$GUARD_SCRIPT" "${guard_args[@]}"
echo ""

# ------------------------------------------------------------------------------
# [3/10] 创建备份（精确备份 backend/app.jar 与 frontend/dist，不触动 frontend 父目录）
# ------------------------------------------------------------------------------
log_msg "[3/10] Creating backup at ${RUN_BACKUP_DIR}..."
install -d -o root -g root -m 0750 "$RUN_BACKUP_DIR"
if [ -f "$BACKEND_JAR" ] && [ ! -L "$BACKEND_JAR" ]; then
  cp -p "$BACKEND_JAR" "${RUN_BACKUP_DIR}/app.jar"
fi
if [ -e "$NGINX_RATE_LIMIT_CONFIG" ] || [ -L "$NGINX_RATE_LIMIT_CONFIG" ]; then
  if [ -L "$NGINX_RATE_LIMIT_CONFIG" ] || [ ! -f "$NGINX_RATE_LIMIT_CONFIG" ]; then
    err_msg "ERROR: Existing Nginx rate-limit config must be a regular non-symlink file."
    exit 1
  fi
  cp -p "$NGINX_RATE_LIMIT_CONFIG" "${RUN_BACKUP_DIR}/vaccine-rate-limit.conf"
  NGINX_CONFIG_WAS_PRESENT=1
fi
if [ -d "$FRONTEND_DIST_DIR" ] && [ ! -L "$FRONTEND_DIST_DIR" ]; then
  cp -a "$FRONTEND_DIST_DIR" "${RUN_BACKUP_DIR}/frontend-dist"
fi
BACKUP_CREATED=1
echo ""

# ------------------------------------------------------------------------------
# [4/10] 安装经过签名清单校验的 Nginx 验证码限流配置
# ------------------------------------------------------------------------------
log_msg "[4/10] Installing verified Nginx email-code rate-limit config..."
STAGED_NGINX_CONFIG="${STAGING_DIR}/artifacts/vaccine-rate-limit.conf"
if [ ! -f "$STAGED_NGINX_CONFIG" ]; then
  err_msg "ERROR: Verified staged Nginx rate-limit config is missing."
  exit 1
fi
NGINX_TMP="${NGINX_CONF_DIR}/.vaccine-rate-limit.conf.new.${TIMESTAMP}"
install -o root -g root -m 0644 "$STAGED_NGINX_CONFIG" "$NGINX_TMP"
mv -f "$NGINX_TMP" "$NGINX_RATE_LIMIT_CONFIG"
NGINX_CONFIG_UPDATED=1
if ! nginx -t; then
  err_msg "ERROR: Nginx configuration validation failed; restoring previous config."
  exit 1
fi
if ! systemctl reload nginx; then
  err_msg "ERROR: Nginx reload failed; restoring previous config."
  exit 1
fi
log_msg "[OK] Nginx email-code IP rate-limit config validated and reloaded."
echo ""

# ------------------------------------------------------------------------------
# [5/10] 准备已校验的前端静态资源（在 root 暂存中规范权属并放置到 frontend/ 同一文件系统）
# ------------------------------------------------------------------------------
log_msg "[5/10] Preparing verified frontend distribution..."
STAGED_JAR="${STAGING_DIR}/artifacts/vaccine-appointment-system.jar"
STAGED_FRONTEND="${STAGING_DIR}/frontend"
if [ ! -f "$STAGED_JAR" ] || [ ! -f "${STAGED_FRONTEND}/index.html" ]; then
  err_msg "ERROR: Verified staged artifacts incomplete."
  exit 1
fi
chown -R root:root "$STAGED_FRONTEND"
find "$STAGED_FRONTEND" -type d -exec chmod 0755 {} +
find "$STAGED_FRONTEND" -type f -exec chmod 0644 {} +
echo ""

# ------------------------------------------------------------------------------
# [6/10] 同文件系统原子安装 backend/app.jar 与 frontend/dist（保留 frontend 父目录）
# ------------------------------------------------------------------------------
log_msg "[6/10] Installing new release..."
JAR_TMP="${BACKEND_DIR}/.app.jar.new.${TIMESTAMP}"
cp -f "$STAGED_JAR" "$JAR_TMP"
chown root:"${RUNTIME_GROUP}" "$JAR_TMP"
chmod 0640 "$JAR_TMP"
mv -f "$JAR_TMP" "$BACKEND_JAR"
APP_RELEASE_UPDATED=1

FRONTEND_NEXT="${FRONTEND_PARENT_DIR}/.dist.next.${TIMESTAMP}"
FRONTEND_PREV="${FRONTEND_PARENT_DIR}/.dist.prev.${TIMESTAMP}"
rm -rf -- "$FRONTEND_NEXT" "$FRONTEND_PREV"
cp -a "$STAGED_FRONTEND" "$FRONTEND_NEXT"
if [ -d "$FRONTEND_DIST_DIR" ]; then
  mv -f "$FRONTEND_DIST_DIR" "$FRONTEND_PREV"
fi
mv -f "$FRONTEND_NEXT" "$FRONTEND_DIST_DIR"
rm -rf -- "$FRONTEND_PREV"
echo ""

# ------------------------------------------------------------------------------
# [7/10] 单次重启后端服务 (vaccine-appointment.service, User=vaccine, Group=vaccine)
# ------------------------------------------------------------------------------
log_msg "[7/10] Restarting backend (${SERVICE_NAME})..."
systemctl restart "$SERVICE_NAME"
echo ""

# ------------------------------------------------------------------------------
# [8/10] 等待健康检查（失败由 EXIT trap 自动回滚 backend/app.jar、frontend/dist 与 Nginx 配置）
# ------------------------------------------------------------------------------
log_msg "[8/10] Waiting for health check (${HEALTH_URL})..."
if ! wait_for_health; then
  err_msg "ERROR: Backend health check failed after restart."
  exit 1
fi
log_msg "[OK] Backend health check passed."
echo ""

# ------------------------------------------------------------------------------
# [9/10] 执行部署后邮件配置启动诊断（必须在标记部署成功之前通过，否则触发自动回滚并重启旧版本）
# ------------------------------------------------------------------------------
log_msg "[9/10] Running post-deploy mail configuration diagnostics..."
if ! printf '%s\n' '{"action":"post-deploy-check"}' | /usr/bin/python3 "$SYNC_SCRIPT"; then
  err_msg "ERROR: Post-deploy mail configuration diagnostics failed."
  exit 1
fi
log_msg "[OK] Post-deploy mail configuration diagnostics passed."
echo ""

# ------------------------------------------------------------------------------
# [10/10] 清理 incoming 与旧备份，仅保留最近 5 个备份（含本次回滚备份保护）
# 注意：必须在全部检查与清理成功后才能设置 DEPLOY_SUCCEEDED=1，绝不提前标记成功
# ------------------------------------------------------------------------------
log_msg "[10/10] Cleaning deployment artifacts..."
for artifact in "vaccine-appointment-system.jar" "frontend-dist.tar.gz" "vaccine-rate-limit.conf" "SHA256SUMS.txt"; do
  target="${INCOMING_DIR}/${artifact}"
  if [ -e "$target" ] || [ -L "$target" ]; then
    rm -f -- "$target"
  fi
done

log_msg "[CLEANUP] Keeping latest ${KEEP_BACKUPS} backups..."
if [ -d "$BACKUP_DIR" ]; then
  mapfile -t OLD_BACKUPS < <(ls -1dt "${BACKUP_DIR}"/*/ 2>/dev/null | tail -n +"$((KEEP_BACKUPS + 1))" || true)
  for old_dir in "${OLD_BACKUPS[@]}"; do
    if [ -n "$old_dir" ] && [ -d "$old_dir" ]; then
      if [ "${old_dir%/}" = "${RUN_BACKUP_DIR%/}" ]; then
        continue
      fi
      rm -rf -- "$old_dir"
    fi
  done
fi

DEPLOY_SUCCEEDED=1

echo ""
echo "========================================"
echo " Deployment successful"
echo "========================================"

#!/usr/bin/env bash
# ==============================================================================
# 生产 VPS 只读自检脚本（不输出密钥原文、不修改现有配置、不向真实用户发送测试邮件）
# 用法：sudo bash deploy/scripts/check-prod-mail-env.sh
# ==============================================================================
set -euo pipefail

ENV_FILE="${VACCINE_ENV_FILE:-/etc/vaccine-appointment-system.env}"
SERVICE_NAME="${1:-vaccine-appointment.service}"

echo "===== 1. 检查 systemd 服务与 EnvironmentFile ====="
echo "目标服务: $SERVICE_NAME"
ENV_FILES_PROP="$(systemctl show -p EnvironmentFiles --value "$SERVICE_NAME" 2>/dev/null || true)"
UNIT_FRAGMENT="$(systemctl show -p FragmentPath --value "$SERVICE_NAME" 2>/dev/null || true)"
UNIT_USER="$(systemctl show -p User --value "$SERVICE_NAME" 2>/dev/null || true)"
UNIT_GROUP="$(systemctl show -p Group --value "$SERVICE_NAME" 2>/dev/null || true)"
echo "Unit 文件: ${UNIT_FRAGMENT:-<unknown>}"
echo "运行用户/组: ${UNIT_USER:-<default>}:${UNIT_GROUP:-<default>}"
echo "EnvironmentFiles: ${ENV_FILES_PROP:-<none>}"

if ! grep -Fq "$ENV_FILE" <<< "$ENV_FILES_PROP"; then
  echo "ERROR: $SERVICE_NAME 未配置加载 $ENV_FILE，请在 [Service] 中设置 EnvironmentFile=$ENV_FILE 后执行 systemctl daemon-reload" >&2
  exit 1
fi

echo "===== 2. 检查环境文件权限与配置完整性（仅输出状态，不输出密钥原文） ====="
if [ ! -f "$ENV_FILE" ]; then
  echo "ERROR: $ENV_FILE 不存在" >&2
  exit 1
fi

PERMS="$(stat -c '%a' "$ENV_FILE" 2>/dev/null || echo 'unknown')"
OWNER="$(stat -c '%U:%G' "$ENV_FILE" 2>/dev/null || echo 'unknown')"
echo "文件: $ENV_FILE owner=$OWNER mode=$PERMS"
if [ "$PERMS" != "600" ]; then
  echo "WARN: 建议将 $ENV_FILE 权限严格设置为 600 (sudo chmod 600 $ENV_FILE)"
fi

python3 - "$ENV_FILE" << 'PYEOF'
import sys

env_path = sys.argv[1]
values = {}
with open(env_path, "r", encoding="utf-8") as fh:
    for raw_line in fh:
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        if line.startswith("export "):
            line = line[7:].strip()
        key, val = line.split("=", 1)
        key = key.strip()
        val = val.strip().strip('"').strip("'")
        values[key] = val

mail_enabled = values.get("MAIL_ENABLED", "true").strip().lower() != "false"
provider = (values.get("MAIL_PROVIDER", "tencent") or "tencent").strip().lower()

print(f"MAIL_ENABLED={mail_enabled}")
print(f"MAIL_PROVIDER={provider}")
print(f"DB_HOST={values.get('DB_HOST', '<default>')}")
print(f"APP_PORT={values.get('APP_PORT', '<default>')}")

if not mail_enabled:
    print("WARN: MAIL_ENABLED=false，在线发信处于关闭状态")
    sys.exit(0)

placeholders = ("dummy-", "your-", "change-me", "替换为", "example")

def is_valid_secret(v: str) -> bool:
    if not v or not v.strip():
        return False
    lower = v.strip().lower()
    return not any(p in lower for p in placeholders)

missing = []
if provider == "tencent":
    sid = values.get("TENCENT_SES_SECRET_ID", "")
    skey = values.get("TENCENT_SES_SECRET_KEY", "")
    print(f"TENCENT_SES_SECRET_ID configured={is_valid_secret(sid)}")
    print(f"TENCENT_SES_SECRET_KEY configured={is_valid_secret(skey)}")
    print(f"TENCENT_SES_REGION={values.get('TENCENT_SES_REGION', 'ap-guangzhou (default)')}")
    print(f"TENCENT_SES_ENDPOINT={values.get('TENCENT_SES_ENDPOINT', 'ses.tencentcloudapi.com (default)')}")
    print(f"TENCENT_SES_FROM={values.get('TENCENT_SES_FROM', 'verify@notify.evezero.cn (default)')}")
    print(f"TENCENT_SES_TEMPLATE_ID={values.get('TENCENT_SES_TEMPLATE_ID', '74833 (default)')}")
    if not is_valid_secret(sid):
        missing.append("TENCENT_SES_SECRET_ID")
    if not is_valid_secret(skey):
        missing.append("TENCENT_SES_SECRET_KEY")
elif provider == "smtp":
    host = values.get("MAIL_HOST", "")
    user = values.get("MAIL_USERNAME", "")
    pwd = values.get("MAIL_PASSWORD", "")
    print(f"MAIL_HOST configured={bool(host.strip())}")
    print(f"MAIL_USERNAME configured={bool(user.strip())}")
    print(f"MAIL_PASSWORD configured={is_valid_secret(pwd)}")
    if not host.strip():
        missing.append("MAIL_HOST")
    if not user.strip():
        missing.append("MAIL_USERNAME")
    if not is_valid_secret(pwd):
        missing.append("MAIL_PASSWORD")
else:
    missing.append(f"unsupported MAIL_PROVIDER={provider}")

if missing:
    print(f"ERROR: 缺少或无效的生产邮件配置项: {', '.join(missing)}", file=sys.stderr)
    sys.exit(1)

print("OK: /etc/vaccine-appointment-system.env 邮件配置项完整。")
PYEOF

echo "===== 3. 检查最近日志中的邮件自检状态、errorCode 与 requestId ====="
if command -v journalctl >/dev/null 2>&1; then
  journalctl -u "$SERVICE_NAME" -n 150 --no-pager 2>/dev/null \
    | grep -E "邮件服务配置|腾讯云 SES|errorCode=|requestId=" \
    | tail -n 20 || echo "INFO: 最近 150 行日志中暂无 SES 或自检记录"
fi

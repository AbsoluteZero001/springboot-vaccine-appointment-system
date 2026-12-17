# 生产部署说明

本目录同时包含两种部署产物：

- `vaccine-appointment-system-1.0.0.jar`：已内嵌前端页面的单体 JAR。
- `frontend-dist/`：构建后的前端静态文件，可由 Nginx 单独托管。

## 前置要求

- JDK 17 或更高版本
- MySQL 8.0
- Redis 7
- Docker 部署方式需要 Docker Engine 和 Docker Compose Plugin

## 方式一：Docker Compose

适用于 Linux 服务器，容器会启动 MySQL、Redis、后端和 Nginx 前端。

```bash
cp .env.example .env
chmod +x start.sh
./start.sh
```

上线前必须修改 `.env` 中的数据库密码和 `JWT_SECRET`。可使用以下命令生成 JWT 密钥：

```bash
openssl rand -base64 48
```

启动后默认访问：

- 前端：`http://服务器地址:80`
- 后端：`http://服务器地址:8080`
- 健康检查：`http://服务器地址:8080/actuator/health`

## 方式二：单体 JAR

适用于服务器已有 MySQL 和 Redis 的场景。

```bash
export SPRING_PROFILES_ACTIVE=prod
export DB_HOST=127.0.0.1
export DB_PORT=3306
export MYSQL_DATABASE=vaccine_appointment_db
export MYSQL_USER=vaccine_user
export MYSQL_PASSWORD='替换为强密码'
export REDIS_HOST=127.0.0.1
export REDIS_PORT=6379
export REDIS_PASSWORD='替换为强密码或留空'
export JWT_SECRET='替换为至少 64 位随机字符串'
export UPLOAD_DIR=/opt/vaccine-app/uploads
# 邮件服务（腾讯云 SES 推荐，无需 MAIL_PASSWORD；或设 MAIL_PROVIDER=smtp 使用备用 SMTP）
export MAIL_PROVIDER=tencent
export TENCENT_SES_SECRET_ID='替换为腾讯云 SecretId'
export TENCENT_SES_SECRET_KEY='替换为腾讯云 SecretKey'
export TENCENT_SES_REGION=ap-guangzhou
export TENCENT_SES_FROM='verify@notify.evezero.cn'
export TENCENT_SES_FROM_NAME='疫苗预约'
export TENCENT_SES_TEMPLATE_ID=74833

java -jar vaccine-appointment-system-1.0.0.jar
```

应用默认监听 `8080` 端口，可通过 `APP_PORT` 修改。前端由 JAR 内置的 Spring Boot 静态资源服务提供。

## 方式三：阿里云轻量应用服务器（Docker / systemd）

1. 在阿里云轻量应用服务器控制台防火墙放行 `80` / `443` 端口（MySQL `3306`、Redis `6379` 仅限内网或 `127.0.0.1`），确保出网可访问 `ses.tencentcloudapi.com:443`。
2. 若使用 Docker Compose 部署，复制 `.env.example` 为 `.env`，填入数据库密码、`JWT_SECRET`、`MAIL_PROVIDER=tencent`、`TENCENT_SES_SECRET_ID` 与 `TENCENT_SES_SECRET_KEY` 后执行 `docker compose up -d --build`。
3. 若使用 GitHub Actions + `systemd` 部署单体 JAR，生产环境文件位于 `/etc/vaccine-appointment-system.env`（明文运行配置，通过 `root:root` 与 `chmod 600` 保护，而非磁盘加密存储），由 `vaccine-appointment.service` 通过 `EnvironmentFile` 加载。常规 CI/CD 发布只验证并保留该文件，不传输或覆盖 `MAIL_ENABLED`、腾讯云 SES 凭据、`JWT_SECRET`、Redis 密码和 `MAIL_REDIS_KEY_HMAC_SECRET`；生产邮件默认关闭，管理员仅在应用层防刷与人机验证验收后单独启用。

### GitHub Actions 与生产 VPS 环境文件职责

- **本地 IDEA / 开发环境**：通过仓库根目录 `.env`（已被 `.gitignore` 忽略，禁止追踪）中 `MAIL_*` / `TENCENT_SES_*` 由 `DotEnvMailEnvironmentPostProcessor` 以**最低优先级**注入，未配置 `.env` 时不影响启动，OS 环境变量始终优先。
- **GitHub Actions CI（`ci-cd.yml` 与 `deploy.yml` 前置阶段）**：`SPRING_PROFILES_ACTIVE=test` 加载 `application-test.yml` 强制禁用真实 SES 发信并使用 `@MockBean`；测试、Gitleaks、OWASP、CodeQL 与 Docker Build 阶段**绝不接触或注入**任何生产密钥。
- **生产部署门禁（`deploy.yml`）**：
  - 部署工作流仅在白名单上游 CI（`workflow_id=361038024`、`.github/workflows/ci-cd.yml`、同仓库同分支 `main`、非 `pull_request`）的 `Fast Check`、`Secret Scan`、`OWASP Dependency Check`、`CodeQL Analysis (java)`、`Deployment Script Security Tests`、`Build & Test`、`Docker Build` 全部 `success` 后才允许通过门禁；`workflow_dispatch` 强制要求 `github.ref == 'refs/heads/main'` 并匹配相同 commit 的成功 CI 记录。
  - **生产发布总开关**：默认未设置或 `PRODUCTION_DEPLOY_ENABLED != 'true'` 时禁止 `deploy-production` Job 执行；仅在管理员于 GitHub Repository Variables 显式配置 `PRODUCTION_DEPLOY_ENABLED=true` 时允许进入 `environment: production`。
  - **SSH Host Key 固定校验**：必须在 GitHub Secrets/Variables 配置固定的 `ECS_SSH_KNOWN_HOSTS`，部署阶段强制启用 `StrictHostKeyChecking=yes` 并禁用动态 `ssh-keyscan`。
  - **固定 root 辅助程序 + Ed25519 制品清单 + 纯 JSON STDIN**：GitHub `production` Environment 保存 `CI_ARTIFACT_SIGNING_PRIVATE_KEY`（Ed25519 私钥，**绝不存放于 VPS、Git、JAR 或 Docker 镜像**）。`deploy-production` 对 `repository`、`commitSha`、`workflowRunId`、`jarSha256`、`frontendSha256`、`nginxSha256`、空的 `updatesSha256`、`issuedAt`、`expiresAt` 与随机 `nonce` 签名后，经加密 SSH `stdin` 传给固定 root 辅助程序 `/usr/local/sbin/vaccine-env-sync.py`。JAR、前端 TAR 和 `vaccine-rate-limit.conf` 三个制品均由 SHA-256SUMS 与 Ed25519 签名清单双重校验；Nginx 配置还必须通过 root artifact guard 的窄白名单内容校验。常规应用发布不传输或覆盖邮件开关、SES 凭据、JWT、Redis 密码或 HMAC 密钥；VPS 现有 `/etc/vaccine-appointment-system.env` 是这些配置的唯一事实来源。辅助程序在消费 nonce 和发布前只读验证 Ed25519 签名、制品摘要、`systemd` 单元、显式 `MAIL_ENABLED` 状态、`JWT_SECRET` 与独立 `MAIL_REDIS_KEY_HMAC_SECRET`。当 `MAIL_ENABLED=false` 时允许无 SES 凭据的安全部署，并要求启动日志明确报告邮件已关闭；当 `MAIL_ENABLED=true` 时则必须验证 Tencent SES 配置完整。若校验失败，不写环境文件、不消费 nonce、不继续部署。
  - `deploy.sh` 通过 `/var/lib/vaccine-deploy/deploy.lock` 上的 `flock` 互斥锁串行执行，并原子发布 `backend/app.jar`（`root:vaccine` `0640`）和 `frontend/dist/`；同时备份并安装经过签名的 `vaccine-rate-limit.conf` 到 `/etc/nginx/conf.d/`，检查站点仍在 `location /api/` 中引用 `vaccine_email_code_ip` 和 HTTP 429 状态。Nginx 配置更新必须先通过 `nginx -t` 才执行 `systemctl reload nginx`；后续任一部署阶段失败时会恢复原 Nginx 文件并再次验证、Reload。服务重启、`/actuator/health` 与条件化邮件启动自检也在回滚保护边界内执行；应用发布失败恢复旧版 JAR 与前端。整个 `deploy.yml` 使用统一并发组 `vaccine-appointment-production`（`cancel-in-progress: false`）。


### 生产 VPS 初始化安装与 Ed25519 签名公钥配置（需管理员人工执行）

```bash
# 1. 生成 Ed25519 签名密钥对（建议在管理员本机安全离线执行，生成后立即清理私钥本地副本）
openssl genpkey -algorithm Ed25519 -out ci-artifact-signing.key
openssl pkey -in ci-artifact-signing.key -pubout -out ci-artifact-signing.pub
# 将 ci-artifact-signing.key 全文配置到 GitHub -> Settings -> Environments -> production -> Secrets:
#   CI_ARTIFACT_SIGNING_PRIVATE_KEY
# 然后安全销毁本地/临时私钥文件，仅将公钥 ci-artifact-signing.pub 放到 VPS

# 2. 安装 Root 独占公钥、固定程序与目录（deploy 用户不可读写）
sudo install -d -o root -g root -m 0700 /etc/vaccine-deploy /var/lib/vaccine-deploy
sudo install -o root -g root -m 0600 ci-artifact-signing.pub /etc/vaccine-deploy/ci-artifact-signing.pub
# 生产切换前先备份现有三个 root-owned 部署辅助程序；以下替换必须来自已审查、已合并的 main commit。
sudo install -d -o root -g root -m 0700 /root/vaccine-deploy-helper-backups
sudo cp -a /usr/local/sbin/vaccine-env-sync.py /root/vaccine-deploy-helper-backups/vaccine-env-sync.py.before-nginx
sudo cp -a /usr/local/sbin/vaccine-artifact-guard.py /root/vaccine-deploy-helper-backups/vaccine-artifact-guard.py.before-nginx
sudo cp -a /opt/evezero/projects/vaccine-appointment-system/deploy.sh /root/vaccine-deploy-helper-backups/deploy.sh.before-nginx

# 先在临时目录编译/语法检查，再一次性替换三件配套程序；不要只更新其中一个。
python3 -m py_compile deploy/scripts/vaccine-env-sync.py deploy/scripts/vaccine-artifact-guard.py
bash -n deploy/scripts/deploy.sh
sudo install -o root -g root -m 0700 deploy/scripts/vaccine-env-sync.py /usr/local/sbin/vaccine-env-sync.py
sudo install -o root -g root -m 0700 deploy/scripts/vaccine-artifact-guard.py /usr/local/sbin/vaccine-artifact-guard.py
sudo install -o root -g root -m 0700 deploy/scripts/deploy.sh /opt/evezero/projects/vaccine-appointment-system/deploy.sh
sudo install -d -o root -g root -m 0700 /opt/evezero/projects/vaccine-appointment-system/.root-staging
sudo install -d -o root -g root -m 0755 /opt/evezero/projects/vaccine-appointment-system/backend /opt/evezero/projects/vaccine-appointment-system/frontend
# 当前生产站点必须保留 /api/ 中的 limit_req 与 429 指令；只由 deploy.sh 管理 conf.d 中的独立 vaccine-rate-limit.conf，不覆盖 sites-enabled 及其他站点配置。
sudo grep -nE 'limit_req zone=vaccine_email_code_ip burst=5 nodelay;|limit_req_status 429;' /etc/nginx/sites-enabled/vaccine.evezero.cn


# 3. 若 VPS 尚未安装 python3 cryptography，可选安装 python3-cryptography（不安装时将自动回退调用 openssl pkeyutl 验证 Ed25519）
command -v openssl >/dev/null && openssl version

# 4. 部署独立最小化 sudoers（仅授权 deploy 无参数调用上述两个脚本；严禁修改 ColorVision/Lemongo/HouseMarket 配置）
sudo install -o root -g root -m 0440 deploy/sudoers/vaccine-deploy /etc/sudoers.d/vaccine-deploy
sudo visudo -cf /etc/sudoers.d/vaccine-deploy

# 5. 确认现有环境文件权限为 600，且严格核对线上现有 Systemd Unit 配置
# 注意：禁止在未核对现有 Unit（sudo systemctl cat vaccine-appointment.service）的情况下直接用仓库模板覆盖生产 Systemd 配置；
#       当前生产机器实际使用 /usr/lib/jvm/java-21-openjdk-amd64/bin/java，且 vaccine-env-sync.py 会强校验 WorkingDirectory、ExecStart(-jar) 与精确 EnvironmentFile
ls -l /etc/vaccine-appointment-system.env
sudo chmod 600 /etc/vaccine-appointment-system.env
sudo systemctl cat vaccine-appointment.service
sudo systemctl show -p User,Group,WorkingDirectory,ExecStart,EnvironmentFiles vaccine-appointment.service

# 6. 在 VPS 获取并核对 SSH 公钥指纹，随后将输出完整写入 GitHub Secrets/Variables 的 ECS_SSH_KNOWN_HOSTS
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
# 若端口为 22 写入 "<ECS_HOST> $(cat /etc/ssh/ssh_host_ed25519_key.pub)"；非 22 端口写入 "[<ECS_HOST>]:<ECS_PORT> $(cat /etc/ssh/ssh_host_ed25519_key.pub)"

# 7. 手动执行只读巡检（不打印密钥原文、不触发发信）
sudo bash deploy/scripts/check-prod-mail-env.sh
```

## 真实邮件发送测试步骤

1. 确认 `.env` 或服务端环境变量已配置 `MAIL_PROVIDER=tencent`、真实的 `TENCENT_SES_SECRET_ID` 与 `TENCENT_SES_SECRET_KEY`，且 `TENCENT_SES_FROM=verify@notify.evezero.cn`、模板 `74833` 已在腾讯云 SES 审核通过。
2. 启动后端服务后，调用验证码发送接口（也可直接在前端注册页点击「获取验证码」）：

```bash
curl -i -X POST http://127.0.0.1:8080/api/auth/email-code \
  -H "Content-Type: application/json" \
  -d '{"email":"your-test-mailbox@qq.com"}'
```

3. 验证返回 HTTP `200`（含 `maskedEmail`、`expireSeconds: 600`、`resendAfter: 60`），查看服务端日志确认记录了 `messageId` 与 `requestId`（且无 `SecretKey` 与验证码明文），并在收件箱查收来自「疫苗预约 <verify@notify.evezero.cn>」的 6 位验证码完成注册校验。

## 上线检查

1. 修改所有默认密码和 `JWT_SECRET`，妥善保管 `TENCENT_SES_SECRET_ID` / `TENCENT_SES_SECRET_KEY` / SMTP 授权码，严禁将 `.env` 或真实密钥提交至仓库或暴露给前端。
2. 只开放实际需要的端口，不要将 MySQL 或 Redis 端口暴露到公网。
3. 配置 HTTPS、域名和防火墙。
4. 首次登录后立即修改默认管理员密码。
5. 定期备份 MySQL 数据和 `UPLOAD_DIR` 目录。

## 网络层与入口 DDoS 防护架构说明（需手动在云平台/宿主环境配置）

Spring Boot 应用内部的 Redis 分布式限流与请求体拦截仅能保护应用线程与腾讯云 SES 额度，**无法抵御网络层大流量 SYN Flood / UDP Flood / 带宽耗尽型 DDoS**。针对当前部署架构（ECS + Nginx + Spring Boot 单体或 Docker Compose），上线前应按以下层次手工完成入口防护配置：

1. **隐藏源站 IP + 接入 CDN / 边缘代理 / WAF（优先）**：
   - 将域名（如 `vaccine.evezero.cn`）接入 **Cloudflare / 腾讯云 EdgeOne / 阿里云 ESA + WAF**，开启橙云代理或边缘清洗，避免 DNS 解析直接指向源站公网 IP。
   - 在云安全组 / 防火墙中限制 `80 / 443` 端口仅放行 CDN/WAF 回源 IP 段，禁止任何公网直连源站 `8080 / 8081`、MySQL `3306` 或 Redis `6379`（后端绑定 `127.0.0.1` 或 Docker 内网）。
   - 若源站真实 IP 曾直接暴露在 DNS 记录或证书透明度中，建议更换公网弹性 IP 后再切换回源。
2. **开启腾讯云 DDoS 基础防护 / 高防与 WAF 规则**：
   - 针对 `/api/auth/login`、`/api/auth/email-code`、`/api/users/register`、`/api/auth/password/reset` 配置 CC 防护速率策略与人机挑战规则。
   - 如开启 Cloudflare Turnstile，请在 `.env` / 服务端环境文件中设置 `TURNSTILE_ENABLED=true`、`TURNSTILE_MODE=adaptive`（或 `always`）、`TURNSTILE_SITE_KEY` 与 `TURNSTILE_SECRET_KEY`。
3. **宿主机 Nginx 入口限流与可信代理配置**：
   - 当前疫苗预约生产站点由宿主机 Nginx 提供 HTTPS，DNS A 记录直接指向阿里云公网 IP（未经过 Cloudflare 代理）。生产验证码接口配置由 `deploy/nginx/vaccine-rate-limit.conf` 管理，按 `$binary_remote_addr` 对 `/api/auth/email-code` 建立 `10r/m` 限流区域；宿主机站点的 `location /api/` 保留 `limit_req zone=vaccine_email_code_ip burst=5 nodelay;` 与 `limit_req_status 429;`。发布时该 conf 文件作为签名制品由 CI/CD 安装到 `/etc/nginx/conf.d/vaccine-rate-limit.conf`，备份旧文件、执行 `nginx -t` 并 Reload。CI 使用 Nginx 官方镜像验证配置语法，root artifact guard 只允许已审核的 map/limit_req_zone 配置结构。
   - 若将来把域名前置到 CDN/WAF/Cloudflare 代理后，必须先在 Nginx 中配置准确的可信代理网段与真实 IP 恢复，并在后端 `TRUSTED_PROXY_CIDRS` 中仅配置明确可信的代理网段；禁止无条件信任任意来源提交的 `X-Forwarded-For`。
   - 若前端 Nginx 位于 CDN/WAF 之后，需在 Nginx 中通过 `set_real_ip_from <CDN回源CIDR>; real_ip_header X-Forwarded-For;` 恢复真实访客 IP，并在后端 `TRUSTED_PROXY_CIDRS` 中仅配置明确可信的代理网段（默认仅信任 `127.0.0.1/32,::1/128,172.16.0.0/12`），禁止无条件信任任意来源提交的 `X-Forwarded-For`。
4. **数据库迁移**：
   - 存量生产数据库升级前请先备份 `sys_user` 表；应用启动时 `DataInitializer` 会幂等执行非破坏性迁移，亦可在维护窗口手动审核执行 `database/migration_auth_upgrade.sql`。

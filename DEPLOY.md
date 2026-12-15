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
3. 若使用 GitHub Actions + `systemd` 部署单体 JAR，将上述 `TENCENT_SES_*` 与 `MAIL_PROVIDER=tencent` 写入服务端受保护的环境文件（例如 `/etc/vaccine-app/env`，权限 `600`），通过 `EnvironmentFile` 注入后重启服务，严禁将密钥写入仓库或前端代码。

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
   - 已在 `docker/nginx/nginx.conf` 中预置 `limit_req_zone`（`auth_strict` 5r/m + `api_general` 15r/s）、`limit_conn_zone`（单 IP 并发 30）、超时限制与安全响应头；如使用宿主机独立 Nginx（如 `/etc/nginx/sites-enabled/`），请将相应 `limit_req_zone` 与 `location ~ ^/api/(auth/(login|email-code|password/reset|refresh)|users/register)$` 规则同步至宿主机配置。
   - 若前端 Nginx 位于 CDN/WAF 之后，需在 Nginx 中通过 `set_real_ip_from <CDN回源CIDR>; real_ip_header X-Forwarded-For;` 恢复真实访客 IP，并在后端 `TRUSTED_PROXY_CIDRS` 中仅配置明确可信的代理网段（默认仅信任 `127.0.0.1/32,::1/128,172.16.0.0/12`），禁止无条件信任任意来源提交的 `X-Forwarded-For`。
4. **数据库迁移**：
   - 存量生产数据库升级前请先备份 `sys_user` 表；应用启动时 `DataInitializer` 会幂等执行非破坏性迁移，亦可在维护窗口手动审核执行 `database/migration_auth_upgrade.sql`。

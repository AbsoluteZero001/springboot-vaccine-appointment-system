<template>
  <footer id="footer" class="site-footer-clean">
    <div class="footer-container">
      <div class="footer-grid">
        <div class="footer-brand">
          <div class="footer-logo">
            <div class="footer-logo-icon">
              <Syringe :size="16" />
            </div>
            <span class="footer-logo-text">智苗云 · 疫苗预约系统</span>
          </div>
          <p>
            国家免疫规划信息服务平台，致力于提供透明、安全、便捷的全生命周期疫苗预约与电子接种凭证服务。
          </p>
          <div class="footer-badges">
            <span class="footer-badge"><Lock :size="12" /> 等保数据加密</span>
            <span class="footer-badge"><ShieldCheck :size="12" /> 实名接种核验</span>
          </div>
        </div>

        <div class="footer-links">
          <h4>快速导航</h4>
          <router-link to="/">门户首页</router-link>
          <router-link to="/news">疫苗资讯</router-link>
          <router-link to="/guide">预约指南</router-link>
          <router-link to="/dashboard">疫苗预约大厅</router-link>
        </div>

        <div class="footer-links">
          <h4>重点免疫分类</h4>
          <router-link to="/dashboard">乙肝 / HPV 疫苗</router-link>
          <router-link to="/dashboard">四价流感疫苗</router-link>
          <router-link to="/dashboard">带状疱疹疫苗</router-link>
          <router-link to="/dashboard">儿童免疫规划</router-link>
        </div>

        <div class="footer-contact">
          <h4>联系与服务时间</h4>
          <p><Phone :size="13" /> 卫健服务热线：12320</p>
          <p><Mail :size="13" /> 官方邮箱：vaccine@health.cn</p>
          <p><Clock :size="13" /> 接种门诊：周一至周六 08:00 - 17:00</p>
        </div>
      </div>

      <div class="footer-bottom">
        <p>&copy; 2026 智苗云疫苗预约管理系统 · 安全 · 便捷 · 可靠</p>
        <p class="footer-sub">国家免疫规划信息服务平台 · Spring Boot 3 + Vue 3</p>
      </div>
    </div>
  </footer>
</template>

<script setup>
import {Clock, Lock, Mail, Phone, ShieldCheck, Syringe} from 'lucide-vue-next'

defineProps({ adminMode: Boolean })
</script>

<style scoped>
.site-footer-clean {
  margin-top: 48px;
  background: var(--bg-dark);
  color: #E2E8F0;
}

.footer-container {
  max-width: 1320px;
  margin: 0 auto;
  padding: 44px 28px 24px;
}

.footer-grid {
  display: grid;
  grid-template-columns: 1.6fr 1fr 1fr 1.3fr;
  gap: 32px;
  padding-bottom: 32px;
  border-bottom: 1px solid #1E293B;
}

.footer-logo {
  display: flex;
  align-items: center;
  gap: 10px;
}

.footer-logo-icon {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: var(--primary-color);
  color: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
}

.footer-logo-text {
  font-size: 1.05rem;
  font-weight: 700;
  color: #FFFFFF;
}

.footer-brand p {
  color: #94A3B8;
  font-size: 0.84rem;
  line-height: 1.7;
  margin-top: 12px;
}

.footer-badges {
  display: flex;
  gap: 8px;
  margin-top: 14px;
  flex-wrap: wrap;
}

.footer-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 0.75rem;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  color: #CBD5E1;
}

.footer-links h4,
.footer-contact h4 {
  font-size: 0.88rem;
  font-weight: 700;
  margin-bottom: 14px;
  color: #FFFFFF;
}

.footer-links {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.footer-links a {
  color: #94A3B8;
  text-decoration: none;
  font-size: 0.84rem;
  transition: color 0.15s ease;
}

.footer-links a:hover {
  color: #5EEAD4;
}

.footer-contact p {
  color: #94A3B8;
  font-size: 0.84rem;
  line-height: 2;
  display: flex;
  align-items: center;
  gap: 7px;
}

.footer-bottom {
  padding-top: 20px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.footer-bottom p {
  color: #64748B;
  font-size: 0.8rem;
  margin: 0;
}

@media (max-width: 900px) {
  .footer-grid {
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 560px) {
  .footer-container {
    padding: 32px 16px 20px;
  }

  .footer-grid {
    grid-template-columns: 1fr;
    gap: 24px;
  }
}
</style>

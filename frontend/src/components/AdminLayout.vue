<template>
  <div class="admin-shell">
    <!-- Persistent Dark Slate Sidebar (matches OpenPencil Admin Workspace) -->
    <aside class="admin-sidebar" :class="{ open: sidebarOpen }">
      <div class="sidebar-top">
        <router-link class="sidebar-brand" to="/admin" @click="sidebarOpen = false">
          <div class="brand-icon">
            <Syringe :size="18" />
          </div>
          <div class="brand-copy">
            <span class="brand-title">智苗云管理台</span>
            <span class="brand-sub">Clinic Operations</span>
          </div>
        </router-link>

        <div class="sidebar-section-label">业务管理</div>
        <nav class="sidebar-nav">
          <router-link
            to="/admin"
            :class="['sidebar-link', { active: route.path === '/admin' }]"
            @click="sidebarOpen = false"
          >
            <span class="sidebar-link-main">
              <ClipboardList :size="17" />
              <span>预约审核</span>
            </span>
            <span v-if="pendingBadge > 0" class="sidebar-badge">{{ pendingBadge }}</span>
          </router-link>

          <router-link
            to="/admin/vaccines"
            :class="['sidebar-link', { active: route.path.startsWith('/admin/vaccines') }]"
            @click="sidebarOpen = false"
          >
            <span class="sidebar-link-main">
              <Syringe :size="17" />
              <span>疫苗管理</span>
            </span>
          </router-link>

          <router-link
            to="/admin/users"
            :class="['sidebar-link', { active: route.path.startsWith('/admin/users') }]"
            @click="sidebarOpen = false"
          >
            <span class="sidebar-link-main">
              <Users :size="17" />
              <span>用户管理</span>
            </span>
          </router-link>

          <router-link
            to="/admin/statistics"
            :class="['sidebar-link', { active: route.path.startsWith('/admin/statistics') }]"
            @click="sidebarOpen = false"
          >
            <span class="sidebar-link-main">
              <BarChart2 :size="17" />
              <span>数据统计</span>
            </span>
          </router-link>
        </nav>
      </div>

      <div class="sidebar-footer">
        <div class="admin-user-meta">
          <div class="admin-avatar">{{ adminInitial }}</div>
          <div class="admin-user-text">
            <strong>{{ adminName }}</strong>
            <span>门诊审核员</span>
          </div>
        </div>
        <button type="button" class="sidebar-logout" title="退出登录" @click="auth.logout()">
          <LogOut :size="16" />
        </button>
      </div>
    </aside>

    <div v-if="sidebarOpen" class="sidebar-backdrop" @click="sidebarOpen = false"></div>

    <!-- Main Workspace -->
    <div class="admin-main">
      <header class="admin-topbar">
        <div class="topbar-left">
          <button type="button" class="mobile-sidebar-btn" aria-label="展开菜单" @click="sidebarOpen = true">
            <Menu :size="18" />
          </button>
          <div class="topbar-title-group">
            <h1>{{ title }}</h1>
            <span class="topbar-date">{{ today }}</span>
          </div>
        </div>
        <div class="topbar-right">
          <slot name="actions"></slot>
        </div>
      </header>

      <main class="admin-content">
        <slot></slot>
      </main>
    </div>
  </div>
</template>

<script setup>
import {computed, ref} from 'vue'
import {useRoute} from 'vue-router'
import {BarChart2, ClipboardList, LogOut, Menu, Syringe, Users} from 'lucide-vue-next'
import {useAuthStore} from '@/stores/auth'

defineProps({
  title: { type: String, default: '管理工作台' },
  pendingBadge: { type: Number, default: 0 }
})

const route = useRoute()
const auth = useAuthStore()
const sidebarOpen = ref(false)

const today = new Date().toLocaleDateString('zh-CN', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  weekday: 'short'
})

const adminName = computed(() => auth.currentUser?.nickname || auth.currentUser?.username || 'admin')
const adminInitial = computed(() => adminName.value.charAt(0).toUpperCase())
</script>

<style scoped>
.admin-shell {
  display: flex;
  min-height: 100vh;
  background: var(--bg-page);
}

.admin-sidebar {
  width: 240px;
  flex-shrink: 0;
  background: var(--bg-dark);
  color: #E2E8F0;
  padding: 20px 16px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  position: sticky;
  top: 0;
  height: 100vh;
  z-index: 100;
}

.sidebar-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px;
  text-decoration: none;
  margin-bottom: 24px;
}

.brand-icon {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--primary-color);
  color: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.brand-copy {
  display: flex;
  flex-direction: column;
}

.brand-title {
  font-size: 0.95rem;
  font-weight: 700;
  color: #FFFFFF;
  line-height: 1.25;
}

.brand-sub {
  font-size: 0.7rem;
  color: #94A3B8;
}

.sidebar-section-label {
  font-size: 0.72rem;
  font-weight: 600;
  color: #94A3B8;
  padding: 0 10px;
  margin-bottom: 8px;
  letter-spacing: 0.04em;
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.sidebar-link {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  border-radius: var(--border-radius-sm);
  color: #CBD5E1;
  text-decoration: none;
  font-size: 0.875rem;
  font-weight: 500;
  transition: var(--transition-fast);
}

.sidebar-link:hover {
  background: rgba(255, 255, 255, 0.07);
  color: #FFFFFF;
}

.sidebar-link.active {
  background: var(--primary-color);
  color: #FFFFFF;
  font-weight: 600;
}

.sidebar-link-main {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.sidebar-badge {
  background: var(--primary-dark);
  color: #FFFFFF;
  font-size: 0.7rem;
  font-weight: 700;
  padding: 2px 7px;
  border-radius: 999px;
}

.sidebar-footer {
  padding-top: 16px;
  border-top: 1px solid #1E293B;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.admin-user-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.admin-avatar {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: #1E293B;
  color: #FFFFFF;
  font-size: 0.82rem;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.admin-user-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.admin-user-text strong {
  font-size: 0.82rem;
  color: #FFFFFF;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.admin-user-text span {
  font-size: 0.72rem;
  color: #94A3B8;
}

.sidebar-logout {
  width: 32px;
  height: 32px;
  border-radius: var(--border-radius-sm);
  border: 1px solid #334155;
  background: transparent;
  color: #94A3B8;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: var(--transition-fast);
}

.sidebar-logout:hover {
  background: rgba(220, 38, 38, 0.16);
  border-color: rgba(220, 38, 38, 0.4);
  color: #FCA5A5;
}

.admin-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.admin-topbar {
  height: 64px;
  background: var(--bg-card);
  border-bottom: 1px solid var(--border-color);
  padding: 0 28px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  position: sticky;
  top: 0;
  z-index: 50;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.topbar-title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.topbar-title-group h1 {
  font-size: 1.12rem;
  font-weight: 700;
  color: var(--dark-color);
  margin: 0;
}

.topbar-date {
  font-size: 0.76rem;
  color: var(--gray-color);
  background: var(--bg-subtle);
  padding: 3px 10px;
  border-radius: 999px;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.admin-content {
  padding: 24px 28px 40px;
  max-width: 1320px;
  width: 100%;
}

.mobile-sidebar-btn {
  display: none;
  width: 34px;
  height: 34px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--dark-color);
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.sidebar-backdrop {
  display: none;
}

@media (max-width: 960px) {
  .admin-sidebar {
    position: fixed;
    left: -250px;
    top: 0;
    bottom: 0;
    transition: left 0.22s ease;
  }

  .admin-sidebar.open {
    left: 0;
  }

  .sidebar-backdrop {
    display: block;
    position: fixed;
    inset: 0;
    background: rgba(15, 23, 42, 0.45);
    z-index: 90;
  }

  .mobile-sidebar-btn {
    display: inline-flex;
  }

  .admin-topbar {
    padding: 0 16px;
  }

  .admin-content {
    padding: 18px 16px 32px;
  }
}
</style>

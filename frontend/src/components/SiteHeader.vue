<template>
  <header class="site-header" :class="{ 'header-scrolled': isScrolled }">
    <div class="header-inner">
      <router-link class="logo" to="/">
        <div class="logo-icon">
          <Syringe :size="18" :stroke-width="2.2" />
        </div>
        <div class="logo-copy">
          <span class="logo-text">智苗云 · 疫苗预约系统</span>
          <span v-if="!auth.isLoggedIn" class="logo-sub">免疫规划信息服务平台</span>
        </div>
      </router-link>

      <nav class="main-nav" :class="{ 'nav-open': mobileOpen }">
        <template v-if="auth.isAdmin">
          <router-link :class="{ active: isActive('/admin', true) }" to="/admin" @click="mobileOpen = false">
            <ClipboardList :size="15" /> 预约审核
          </router-link>
          <router-link :class="{ active: isActive('/admin/vaccines') }" to="/admin/vaccines" @click="mobileOpen = false">
            <Syringe :size="15" /> 疫苗管理
          </router-link>
          <router-link :class="{ active: isActive('/admin/users') }" to="/admin/users" @click="mobileOpen = false">
            <Users :size="15" /> 用户管理
          </router-link>
          <router-link :class="{ active: isActive('/admin/statistics') }" to="/admin/statistics" @click="mobileOpen = false">
            <BarChart2 :size="15" /> 数据统计
          </router-link>
        </template>

        <template v-else-if="auth.isUser">
          <router-link :class="{ active: isActive('/dashboard') }" to="/dashboard" @click="mobileOpen = false">
            <Stethoscope :size="15" /> 疫苗大厅
          </router-link>
          <router-link :class="{ active: isActive('/profile') }" to="/profile" @click="mobileOpen = false">
            <Calendar :size="15" /> 我的预约
          </router-link>
          <router-link :class="{ active: isActive('/family') }" to="/family" @click="mobileOpen = false">
            <Users :size="15" /> 家庭成员
          </router-link>
          <router-link :class="{ active: isActive('/settings') }" to="/settings" @click="mobileOpen = false">
            <Settings :size="15" /> 个人资料
          </router-link>
        </template>

        <template v-else>
          <router-link :class="{ active: isActive('/', true) }" to="/" @click="mobileOpen = false">
            <ShieldCheck :size="15" /> 首页
          </router-link>
          <router-link :class="{ active: isActive('/news') }" to="/news" @click="mobileOpen = false">
            <Newspaper :size="15" /> 疫苗资讯
          </router-link>
          <router-link :class="{ active: isActive('/guide') }" to="/guide" @click="mobileOpen = false">
            <BookOpen :size="15" /> 预约指南
          </router-link>
          <a href="#footer" @click="mobileOpen = false">
            <Phone :size="15" /> 服务热线 12320
          </a>
        </template>
      </nav>

      <div class="header-actions">
        <template v-if="auth.isLoggedIn">
          <button
            v-if="auth.isUser && reminderCount > 0"
            type="button"
            class="reminder-pill"
            :title="`${reminderCount} 条接种提醒`"
            @click="goReminders"
          >
            <Bell :size="14" />
            <span>{{ reminderCount > 99 ? '99+' : reminderCount }} 条提醒</span>
          </button>

          <router-link :to="auth.isAdmin ? '/admin' : '/settings'" class="user-chip">
            <span v-if="auth.currentUser?.avatarUrl" class="nav-avatar">
              <img :src="auth.currentUser.avatarUrl" alt="avatar" />
            </span>
            <span v-else class="nav-avatar-initial">{{ userInitial }}</span>
            <span class="user-chip-name">{{ displayName }}</span>
          </router-link>

          <button type="button" class="icon-btn-logout" title="退出登录" @click="auth.logout()">
            <LogOut :size="16" />
          </button>
        </template>

        <template v-else>
          <a href="#auth-panel" class="btn btn-small header-cta">登录 / 注册</a>
        </template>

        <button type="button" class="mobile-menu-btn" aria-label="切换菜单" @click="mobileOpen = !mobileOpen">
          <X v-if="mobileOpen" :size="20" />
          <Menu v-else :size="20" />
        </button>
      </div>
    </div>
  </header>
</template>

<script setup>
import {computed, onMounted, onUnmounted, ref, watch} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {
  BarChart2,
  Bell,
  BookOpen,
  Calendar,
  ClipboardList,
  LogOut,
  Menu,
  Newspaper,
  Phone,
  Settings,
  ShieldCheck,
  Stethoscope,
  Syringe,
  Users,
  X
} from 'lucide-vue-next'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const isScrolled = ref(false)
const reminderCount = ref(0)
const mobileOpen = ref(false)

const displayName = computed(() =>
  auth.currentUser?.nickname || auth.currentUser?.username || (auth.isAdmin ? '管理员' : '用户')
)

const userInitial = computed(() =>
  (displayName.value || '?').charAt(0).toUpperCase()
)

function isActive(path, exact = false) {
  if (exact || path === '/') return route.path === path
  return route.path.startsWith(path)
}

function handleScroll() {
  isScrolled.value = window.scrollY > 10
}

function goReminders() {
  mobileOpen.value = false
  router.push('/profile')
}

async function loadReminderCount() {
  if (!auth.isUser || !auth.currentUser?.id) return
  try {
    const res = await api.get(`/reminders/user/${auth.currentUser.id}/count`)
    reminderCount.value = res.data.count || 0
  } catch { /* silent */ }
}

watch(() => auth.currentUser, () => {
  loadReminderCount()
})

onMounted(() => {
  window.addEventListener('scroll', handleScroll, {passive: true})
  loadReminderCount()
})

onUnmounted(() => window.removeEventListener('scroll', handleScroll))
</script>

<style scoped>
.site-header {
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--border-color);
  position: sticky;
  top: 0;
  z-index: 1000;
  transition: box-shadow 0.2s ease;
}

.site-header.header-scrolled {
  box-shadow: 0 4px 18px rgba(15, 23, 42, 0.06);
}

.header-inner {
  max-width: 1320px;
  margin: 0 auto;
  padding: 0 28px;
  height: 68px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}

.logo {
  display: flex;
  align-items: center;
  gap: 11px;
  text-decoration: none;
  flex-shrink: 0;
}

.logo-icon {
  width: 36px;
  height: 36px;
  background: var(--primary-color);
  color: #FFFFFF;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.2s ease;
}

.logo:hover .logo-icon {
  transform: scale(1.04);
}

.logo-copy {
  display: flex;
  flex-direction: column;
}

.logo-text {
  font-size: 1rem;
  font-weight: 700;
  color: var(--dark-color);
  line-height: 1.25;
}

.logo-sub {
  font-size: 0.7rem;
  color: var(--gray-light);
  line-height: 1.2;
}

.main-nav {
  display: flex;
  align-items: center;
  gap: 4px;
}

.main-nav a {
  color: var(--ink-secondary);
  text-decoration: none;
  padding: 8px 14px;
  border-radius: 999px;
  font-weight: 500;
  font-size: 14px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
  transition: var(--transition-fast);
}

.main-nav a:hover {
  background: var(--bg-subtle);
  color: var(--dark-color);
}

.main-nav a.active {
  background: var(--primary-soft);
  color: var(--primary-color);
  font-weight: 600;
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.reminder-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 11px;
  border-radius: 999px;
  background: var(--warning-soft);
  color: var(--warning-color);
  border: 1px solid #FDE68A;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  font-family: inherit;
}

.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 12px 4px 5px;
  border-radius: 999px;
  background: var(--bg-page);
  border: 1px solid var(--border-color);
  text-decoration: none;
  color: var(--dark-color);
  font-size: 13px;
  font-weight: 600;
  transition: var(--transition-fast);
}

.user-chip:hover {
  border-color: var(--primary-tint);
  background: var(--primary-soft);
}

.user-chip-name {
  max-width: 110px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.nav-avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  overflow: hidden;
  display: inline-flex;
}

.nav-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.nav-avatar-initial {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: var(--primary-color);
  color: #FFFFFF;
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.icon-btn-logout {
  width: 34px;
  height: 34px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--gray-light);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: var(--transition-fast);
}

.icon-btn-logout:hover {
  background: var(--danger-soft);
  color: var(--danger-color);
  border-color: #FECACA;
}

.mobile-menu-btn {
  display: none;
  width: 36px;
  height: 36px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-card);
  color: var(--dark-color);
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

@media (max-width: 900px) {
  .header-inner {
    padding: 0 16px;
    position: relative;
  }

  .mobile-menu-btn {
    display: inline-flex;
  }

  .header-cta {
    display: none;
  }

  .main-nav {
    display: none;
    position: absolute;
    top: 68px;
    left: 0;
    right: 0;
    background: var(--bg-card);
    border-bottom: 1px solid var(--border-color);
    padding: 12px 16px;
    flex-direction: column;
    align-items: stretch;
    gap: 4px;
    box-shadow: var(--box-shadow);
  }

  .main-nav.nav-open {
    display: flex;
  }

  .main-nav a {
    border-radius: var(--border-radius-sm);
    padding: 10px 14px;
  }
}
</style>

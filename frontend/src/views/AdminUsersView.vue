<template>
  <AdminLayout title="用户管理">
    <template #actions>
      <div class="topbar-search">
        <Search :size="15" class="search-icon" />
        <input
          v-model.trim="searchQuery"
          type="text"
          class="topbar-search-input"
          placeholder="搜索姓名、用户名、手机或邮箱..."
        />
        <button
          v-if="searchQuery"
          type="button"
          class="search-clear"
          aria-label="清空"
          @click="searchQuery = ''"
        >
          <X :size="14" />
        </button>
      </div>
      <button type="button" class="btn btn-outline btn-sm" @click="loadUsers">刷新列表</button>
    </template>

    <LoadingOverlay :message="loadingMsg" />
    <ModalMessage ref="modalRef" />

    <!-- KPI Row -->
    <section class="summary-grid">
      <div class="summary-card">
        <div class="summary-icon icon-teal"><Users :size="18" /></div>
        <div>
          <div class="summary-label">注册用户总数</div>
          <div class="summary-value tabular-nums">{{ users.length }}</div>
        </div>
      </div>

      <div class="summary-card">
        <div class="summary-icon icon-green"><ShieldCheck :size="18" /></div>
        <div>
          <div class="summary-label">已实名认证</div>
          <div class="summary-value tabular-nums">{{ verifiedCount }}</div>
        </div>
      </div>

      <div class="summary-card">
        <div class="summary-icon icon-sky"><Mail :size="18" /></div>
        <div>
          <div class="summary-label">邮箱已验证</div>
          <div class="summary-value tabular-nums">{{ emailVerifiedCount }}</div>
        </div>
      </div>
    </section>

    <!-- User Cards Grid -->
    <section v-if="filteredUsers.length === 0" class="empty-card">
      <Users :size="38" class="empty-icon" />
      <p class="empty-title">未找到匹配的注册用户</p>
      <p class="empty-desc">请尝试更换搜索关键词或刷新用户列表。</p>
    </section>

    <section v-else class="user-grid">
      <article v-for="u in filteredUsers" :key="u.id" class="user-card">
        <div class="user-card-head">
          <div class="user-identity">
            <div class="user-avatar">
              <img v-if="u.avatarUrl" :src="u.avatarUrl" :alt="u.username" />
              <span v-else>{{ (u.realName || u.nickname || u.username || 'U').charAt(0).toUpperCase() }}</span>
            </div>
            <div>
              <div class="user-name-line">
                <strong class="user-name">{{ u.realName || u.nickname || u.username }}</strong>
                <span v-if="u.role === 'ROLE_ADMIN'" class="pill pill-admin">管理员</span>
              </div>
              <div class="user-handle">@{{ u.username }}</div>
            </div>
          </div>
          <span :class="['status-pill', u.status === 1 ? 'status-active' : 'status-disabled']">
            {{ displayAccountStatus(u.status) }}
          </span>
        </div>

        <div class="user-badges">
          <span :class="['pill', u.verified ? 'pill-success' : 'pill-muted']">
            {{ u.verified ? '已实名认证' : '未实名' }}
          </span>
          <span :class="['pill', u.emailVerified ? 'pill-info' : 'pill-muted']">
            {{ u.emailVerified ? '邮箱已验证' : '邮箱未验证' }}
          </span>
        </div>

        <div class="user-meta-list">
          <div class="meta-row">
            <Phone :size="14" />
            <span class="tabular-nums">{{ displayPhone(u.phone) }}</span>
          </div>
          <div class="meta-row">
            <Mail :size="14" />
            <span class="truncate">{{ displayEmail(u.email) }}</span>
          </div>
          <div class="meta-row">
            <Calendar :size="14" />
            <span>{{ displayGender(u) }} · {{ displayBirthday(u) }}</span>
          </div>
          <div class="meta-row muted">
            <Clock :size="14" />
            <span class="tabular-nums">注册于 {{ formatDate(u.createdAt) }}</span>
          </div>
        </div>

        <div class="user-card-foot">
          <button type="button" class="btn btn-outline btn-sm" @click="openUserModal(u)">
            <Eye :size="14" /> 查看档案
          </button>
          <div v-if="u.role !== 'ROLE_ADMIN'" class="foot-right">
            <button
              type="button"
              class="btn btn-outline btn-sm"
              @click="toggleUserStatus(u)"
            >
              {{ u.status === 1 ? '禁用' : '启用' }}
            </button>
            <button
              type="button"
              class="icon-danger-btn"
              title="删除用户"
              @click="openDeleteModal(u)"
            >
              <Trash2 :size="15" />
            </button>
          </div>
        </div>
      </article>
    </section>

    <!-- User Detail Modal -->
    <Teleport to="body">
      <div v-if="selectedUser" class="modal-overlay" @click.self="closeUserModal">
        <div class="detail-modal">
          <div class="modal-head">
            <div class="modal-user-title">
              <div class="modal-avatar">
                {{ (selectedUser.realName || selectedUser.nickname || selectedUser.username || 'U').charAt(0).toUpperCase() }}
              </div>
              <div>
                <h3>{{ selectedUser.realName || selectedUser.nickname || selectedUser.username }}</h3>
                <p>@{{ selectedUser.username }} · {{ selectedUser.verified ? '已实名用户' : '未完成实名认证' }}</p>
              </div>
            </div>
            <button type="button" class="dialog-close" aria-label="关闭" @click="closeUserModal">
              <X :size="18" />
            </button>
          </div>

          <div class="modal-body">
            <div class="info-grid">
              <div class="info-item">
                <span class="info-label">账号 ID</span>
                <span class="info-val tabular-nums">#{{ selectedUser.id }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">账号状态</span>
                <span class="info-val">{{ displayAccountStatus(selectedUser.status) }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">真实姓名</span>
                <span class="info-val">{{ selectedUser.realName || '未实名' }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">身份证号</span>
                <span class="info-val tabular-nums">{{ maskIdCard(selectedUser.idCard) }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">性别</span>
                <span class="info-val">{{ displayGenderDetail(selectedUser) }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">出生日期</span>
                <span class="info-val tabular-nums">{{ displayBirthdayDetail(selectedUser) }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">手机号码</span>
                <span class="info-val tabular-nums">{{ displayPhone(selectedUser.phone) }}</span>
              </div>
              <div class="info-item">
                <span class="info-label">联系邮箱</span>
                <span class="info-val">{{ displayEmail(selectedUser.email) }}</span>
              </div>
              <div class="info-item span-2">
                <span class="info-label">注册时间</span>
                <span class="info-val tabular-nums">{{ formatDate(selectedUser.createdAt) }}</span>
              </div>
            </div>

            <div class="family-section">
              <div class="family-head">
                <h4>关联家庭成员</h4>
                <span class="family-count tabular-nums">{{ familyMembers.length }} 人</span>
              </div>

              <div v-if="familyLoading" class="family-empty">正在加载家庭成员信息...</div>
              <div v-else-if="familyMembers.length === 0" class="family-empty">该用户尚未添加家庭成员</div>
              <div v-else class="family-list">
                <div v-for="m in familyMembers" :key="m.id" class="family-item">
                  <div>
                    <div class="family-name">
                      <strong>{{ m.name }}</strong>
                      <span class="pill pill-info">{{ m.relationship || '家庭成员' }}</span>
                    </div>
                    <div class="family-sub tabular-nums">
                      {{ genderLabel(m.gender) }} · {{ calcAge(m.birthday) }} · {{ maskIdCard(m.idCard) }}
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>

          <div class="modal-foot">
            <button type="button" class="btn btn-outline btn-sm" @click="closeUserModal">关闭</button>
          </div>
        </div>
      </div>
    </Teleport>

    <!-- Delete Confirmation Modal -->
    <Teleport to="body">
      <div v-if="deleteDialog.visible" class="modal-overlay" @click.self="deleteDialog.visible = false">
        <div class="dialog-card">
          <div class="dialog-head">
            <h3>确认删除用户</h3>
            <button type="button" class="dialog-close" aria-label="关闭" @click="deleteDialog.visible = false">
              <X :size="18" />
            </button>
          </div>
          <div class="dialog-body">
            <p class="dialog-desc">
              确认删除用户 <strong>@{{ deleteDialog.target?.username }}</strong> 吗？若希望保留历史预约订单，建议改为“禁用”账号。
            </p>
          </div>
          <div class="dialog-foot">
            <button type="button" class="btn btn-outline btn-sm" @click="deleteDialog.visible = false">取消</button>
            <button type="button" class="btn btn-danger btn-sm" @click="confirmDeleteUser">确认删除</button>
          </div>
        </div>
      </div>
    </Teleport>
  </AdminLayout>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {Calendar, Clock, Eye, Mail, Phone, Search, ShieldCheck, Trash2, Users, X} from 'lucide-vue-next'
import AdminLayout from '@/components/AdminLayout.vue'
import LoadingOverlay from '@/components/LoadingOverlay.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import api from '@/services/api'

const users = ref([])
const searchQuery = ref('')
const selectedUser = ref(null)
const familyMembers = ref([])
const familyLoading = ref(false)
const loadingMsg = ref('正在加载用户档案...')
const modalRef = ref(null)

const deleteDialog = reactive({
  visible: false,
  target: null
})

const filteredUsers = computed(() => {
  const kw = searchQuery.value.toLowerCase()
  if (!kw) return users.value
  return users.value.filter((u) =>
    [u.username, u.realName, u.nickname, u.phone, u.email]
      .filter(Boolean)
      .some((v) => String(v).toLowerCase().includes(kw))
  )
})

const verifiedCount = computed(() => users.value.filter((u) => u.verified).length)
const emailVerifiedCount = computed(() => users.value.filter((u) => u.emailVerified).length)

function displayPhone(phone) {
  if (!phone) return '未绑定手机号'
  const str = String(phone).trim()
  if (str.length === 11) return `${str.slice(0, 3)}****${str.slice(-4)}`
  return str
}

function displayEmail(email) {
  return email || '未绑定邮箱'
}

function displayAccountStatus(status) {
  return status === 1 ? '正常启用' : '已禁用'
}

function formatDate(dt) {
  if (!dt) return '—'
  const d = new Date(dt)
  if (Number.isNaN(d.getTime())) return String(dt)
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

function genderLabel(g) {
  if (!g) return '未知'
  const val = String(g).toUpperCase()
  if (val === 'M' || val === 'MALE' || val === '1' || val === '男') return '男'
  if (val === 'F' || val === 'FEMALE' || val === '2' || val === '女') return '女'
  return '未知'
}

function deriveFromIdCard(idCard) {
  if (!idCard) return {gender: null, birthday: null}
  const str = String(idCard).trim()
  if (str.length === 18) {
    const birth = `${str.slice(6, 10)}-${str.slice(10, 12)}-${str.slice(12, 14)}`
    const gDigit = parseInt(str.charAt(16), 10)
    const gender = Number.isNaN(gDigit) ? null : (gDigit % 2 === 1 ? '男' : '女')
    return {gender, birthday: birth}
  }
  return {gender: null, birthday: null}
}

function calcAge(birthday) {
  if (!birthday) return '年龄未知'
  const b = new Date(birthday)
  if (Number.isNaN(b.getTime())) return '年龄未知'
  const now = new Date()
  let age = now.getFullYear() - b.getFullYear()
  const monthDiff = now.getMonth() - b.getMonth()
  if (monthDiff < 0 || (monthDiff === 0 && now.getDate() < b.getDate())) {
    age -= 1
  }
  return `${Math.max(0, age)}岁`
}

function displayGender(u) {
  if (u.gender) return genderLabel(u.gender)
  return deriveFromIdCard(u.idCard).gender || '性别未填'
}

function displayBirthday(u) {
  if (u.birthday) return u.birthday
  return deriveFromIdCard(u.idCard).birthday || '生日未填'
}

function displayGenderDetail(u) {
  if (u.gender) return genderLabel(u.gender)
  return deriveFromIdCard(u.idCard).gender || '未填写'
}

function displayBirthdayDetail(u) {
  if (u.birthday) return u.birthday
  return deriveFromIdCard(u.idCard).birthday || '未填写'
}

function maskIdCard(id) {
  if (!id) return '未绑定身份证'
  const str = String(id).trim()
  if (str.length >= 10) return `${str.slice(0, 6)}********${str.slice(-4)}`
  return `${str.slice(0, 2)}****`
}

async function loadUsers() {
  try {
    const response = await api.get('/users')
    users.value = Array.isArray(response.data) ? response.data : []
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '用户列表加载失败', 'error')
  }
}

async function openUserModal(user) {
  selectedUser.value = user
  familyMembers.value = []
  familyLoading.value = true
  try {
    const response = await api.get(`/family-members/user/${user.id}`)
    familyMembers.value = Array.isArray(response.data) ? response.data : []
  } catch {
    familyMembers.value = []
  } finally {
    familyLoading.value = false
  }
}

function closeUserModal() {
  selectedUser.value = null
  familyMembers.value = []
}

async function toggleUserStatus(user) {
  const newStatus = user.status === 1 ? 0 : 1
  try {
    await api.put(`/users/${user.id}`, {status: newStatus})
    modalRef.value?.showModal(newStatus === 1 ? '已启用该用户账号' : '已禁用该用户账号', 'success')
    await loadUsers()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '更新账号状态失败', 'error')
  }
}

function openDeleteModal(user) {
  deleteDialog.target = user
  deleteDialog.visible = true
}

async function confirmDeleteUser() {
  if (!deleteDialog.target) return
  try {
    await api.delete(`/users/${deleteDialog.target.id}`)
    deleteDialog.visible = false
    deleteDialog.target = null
    modalRef.value?.showModal('用户账号已删除', 'success')
    await loadUsers()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '删除用户失败，可能存在关联订单', 'error')
  }
}

onMounted(() => {
  loadUsers()
})
</script>

<style scoped>
.topbar-search {
  position: relative;
  display: flex;
  align-items: center;
  width: 280px;
}

.search-icon {
  position: absolute;
  left: 11px;
  color: var(--text-muted);
  pointer-events: none;
}

.topbar-search-input {
  width: 100%;
  height: 36px;
  padding: 0 30px 0 33px;
  border: 1px solid var(--border-color);
  border-radius: 8px;
  background: var(--bg-page);
  color: var(--text-main);
  font-size: 0.875rem;
}

.topbar-search-input:focus {
  outline: none;
  background: var(--bg-card);
  border-color: var(--primary-color);
}

.search-clear {
  position: absolute;
  right: 8px;
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 20px;
}

.summary-card {
  display: flex;
  align-items: center;
  gap: 14px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: 16px 20px;
  transition: var(--transition);
}

.summary-card:hover {
  transform: translateY(-3px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.summary-icon {
  width: 42px;
  height: 42px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.icon-teal {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.icon-green {
  background: var(--success-soft);
  color: var(--success-color);
}

.icon-sky {
  background: var(--info-soft);
  color: var(--info-color);
}

.summary-label {
  font-size: 0.82rem;
  color: var(--text-sub);
}

.summary-value {
  font-size: 1.55rem;
  font-weight: 800;
  color: var(--text-main);
}

.user-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.user-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  transition: var(--transition);
}

.user-card:hover {
  transform: translateY(-4px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.user-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.user-identity {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
}

.user-avatar {
  width: 42px;
  height: 42px;
  border-radius: 50%;
  background: var(--primary-soft);
  color: var(--primary-color);
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  flex-shrink: 0;
  transition: var(--transition);
}

.user-card:hover .user-avatar {
  background: var(--primary-color);
  color: #FFFFFF;
  transform: scale(1.06);
}

.user-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.user-name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.user-name {
  font-size: 0.96rem;
  color: var(--text-main);
}

.user-handle {
  font-size: 0.78rem;
  color: var(--text-muted);
}

.status-pill {
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
  white-space: nowrap;
}

.status-active {
  background: var(--success-soft);
  color: var(--success-color);
}

.status-disabled {
  background: var(--danger-soft);
  color: var(--danger-color);
}

.user-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.pill {
  display: inline-flex;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
}

.pill-admin {
  background: var(--bg-dark);
  color: #ffffff;
}

.pill-success {
  background: var(--success-soft);
  color: var(--success-color);
}

.pill-info {
  background: var(--info-soft);
  color: var(--info-color);
}

.pill-muted {
  background: var(--bg-subtle);
  color: var(--text-muted);
}

.user-meta-list {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 12px;
  border-radius: 10px;
  background: var(--bg-page);
}

.meta-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 0.82rem;
  color: var(--text-sub);
}

.meta-row.muted {
  color: var(--text-muted);
}

.truncate {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.user-card-foot {
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.foot-right {
  display: flex;
  align-items: center;
  gap: 6px;
}

.icon-danger-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  border: 1px solid var(--border-color);
  background: var(--bg-card);
  color: var(--text-muted);
  cursor: pointer;
}

.icon-danger-btn:hover {
  border-color: var(--danger-color);
  background: var(--danger-soft);
  color: var(--danger-color);
}

.empty-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  padding: 54px 20px;
  text-align: center;
  color: var(--text-muted);
}

.empty-icon {
  opacity: 0.5;
  margin-bottom: 10px;
}

.empty-title {
  margin: 0 0 4px;
  font-weight: 600;
  color: var(--text-sub);
}

.empty-desc {
  margin: 0;
  font-size: 0.84rem;
}

/* Modals */
.modal-overlay {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(3px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  z-index: 1200;
}

.detail-modal {
  width: 100%;
  max-width: 600px;
  max-height: 90vh;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 16px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.2);
}

.modal-head,
.dialog-head {
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.modal-user-title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.modal-avatar {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  background: var(--primary-color);
  color: #ffffff;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.modal-user-title h3,
.dialog-head h3 {
  margin: 0;
  font-size: 1.02rem;
  font-weight: 700;
}

.modal-user-title p {
  margin: 2px 0 0;
  font-size: 0.8rem;
  color: var(--text-muted);
}

.dialog-close {
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 4px;
}

.modal-body {
  padding: 20px;
  overflow-y: auto;
}

.info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  padding: 14px;
  background: var(--bg-page);
  border: 1px solid var(--border-color);
  border-radius: 12px;
}

.info-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.info-item.span-2 {
  grid-column: span 2;
}

.info-label {
  font-size: 0.76rem;
  color: var(--text-muted);
}

.info-val {
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--text-main);
}

.family-section {
  margin-top: 18px;
}

.family-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.family-head h4 {
  margin: 0;
  font-size: 0.94rem;
  font-weight: 700;
}

.family-count {
  font-size: 0.78rem;
  color: var(--primary-color);
  font-weight: 600;
}

.family-empty {
  padding: 18px;
  text-align: center;
  border-radius: 10px;
  background: var(--bg-page);
  color: var(--text-muted);
  font-size: 0.84rem;
}

.family-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.family-item {
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid var(--border-color);
  background: var(--bg-card);
}

.family-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 0.9rem;
}

.family-sub {
  margin-top: 4px;
  font-size: 0.8rem;
  color: var(--text-muted);
}

.modal-foot,
.dialog-foot {
  padding: 14px 20px;
  background: var(--bg-page);
  border-top: 1px solid var(--border-color);
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.dialog-card {
  width: 100%;
  max-width: 420px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  overflow: hidden;
}

.dialog-body {
  padding: 18px 20px;
}

.dialog-desc {
  margin: 0;
  font-size: 0.9rem;
  color: var(--text-sub);
  line-height: 1.55;
}

@media (max-width: 1120px) {
  .user-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 720px) {
  .topbar-search {
    width: 100%;
  }

  .summary-grid,
  .user-grid,
  .info-grid {
    grid-template-columns: 1fr;
  }

  .info-item.span-2 {
    grid-column: span 1;
  }
}
</style>

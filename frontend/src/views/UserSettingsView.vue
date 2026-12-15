<template>
  <div>
    <SiteHeader active-nav="/settings"/>

    <div class="container">
      <ModalMessage ref="modalRef"/>

      <!-- Banner -->
      <div class="dashboard-banner-enhanced" style="margin-bottom: 28px;">
        <div class="banner-bg-decoration">
          <div class="banner-circle c1"></div>
          <div class="banner-circle c2"></div>
        </div>
        <div class="banner-content">
          <div class="banner-text">
            <h2>👤 个人资料</h2>
            <p class="banner-subtitle">管理您的头像、昵称、实名认证等个人信息</p>
          </div>
        </div>
      </div>

      <div class="settings-layout">
        <!-- Left: Avatar & Verification -->
        <div class="settings-sidebar">
          <div class="card card-avatar-section">
            <div class="avatar-upload">
              <div
                  class="avatar-preview"
                  :style="avatarPreview ? `background-image:url(${avatarPreview})` : ''"
                  @click="triggerAvatarUpload"
                  title="点击更换头像"
              >
                <span v-if="!avatarPreview" class="avatar-initial">{{
                    (userForm.nickname || auth.currentUser?.username || '?')[0].toUpperCase()
                  }}</span>
                <div class="avatar-overlay">
                  <span>📷</span>
                </div>
              </div>
              <input ref="avatarInputRef" type="file" accept="image/*" style="display:none"
                     @change="handleAvatarChange"/>
              <p class="avatar-hint">点击头像更换</p>
            </div>
          </div>

          <!-- Real-name verification -->
          <div class="card" v-if="auth.currentUser?.isVerified !== 1">
            <h3>🛡️ 实名认证</h3>
            <div class="verify-notice">
              <span class="notice-icon">🔒</span>
              <div>
                <strong>请先完成实名认证</strong>
                <p>根据《疫苗管理法》规定，接种疫苗须实名登记。您提交的信息仅用于正规医疗机构疫苗接种登记，不会对外泄露。</p>
              </div>
            </div>
            <form @submit.prevent="submitVerify">
              <div class="form-group">
                <label>真实姓名 <span class="label-required">*</span></label>
                <input v-model="verifyForm.realName" class="form-control input-enhanced" placeholder="请输入真实姓名"
                       required type="text" maxlength="50"/>
              </div>
              <div class="form-group">
                <label>身份证号码 <span class="label-required">*</span></label>
                <input v-model="verifyForm.idCard" class="form-control input-enhanced"
                       placeholder="请输入18位身份证号码" required type="text" maxlength="18"/>
                <p class="verify-hint">格式：前6位地区码 + 8位出生日期 + 3位顺序码 + 1位校验码</p>
              </div>
              <button class="btn btn-shimmer" type="submit" style="width:100%;">提交认证</button>
            </form>
          </div>
          <div class="card" v-else>
            <h3>🛡️ 实名认证</h3>
            <div style="display:flex;align-items:center;gap:10px;padding:12px;background:#f0fdf4;border-radius:10px;">
              <span style="font-size:28px;">✅</span>
              <div>
                <strong style="color:#16a34a;">已实名认证</strong>
                <p style="font-size:0.82rem;color:#64748b;margin:2px 0 0;">{{ auth.currentUser.realName }} ·
                  {{ maskIdCard(auth.currentUser.idCard || '') }}</p>
              </div>
            </div>
          </div>
        </div>

        <!-- Right: Profile form -->
        <div class="settings-main">
          <div class="card">
            <h3>编辑资料</h3>
            <form @submit.prevent="saveProfile">
              <!-- Username modification -->
              <div class="form-group">
                <label>用户名 <span class="label-required">*</span></label>
                <div class="input-with-button">
                  <input v-model="usernameForm.newUsername" class="form-control input-enhanced"
                         placeholder="修改用户名" type="text" maxlength="50"
                         :disabled="!canChangeUsername"/>
                  <button type="button" class="btn btn-small"
                          :disabled="!canChangeUsername || !usernameForm.newUsername.trim()"
                          @click="saveUsername">
                    {{ canChangeUsername ? '修改' : '冷却中' }}
                  </button>
                </div>
                <p class="field-hint">
                  ⚠️ 用户名是识别账户的唯一身份，每年仅可修改一次。
                  <span v-if="!canChangeUsername && usernameCooldownDays > 0">
                    还需等待 <strong>{{ usernameCooldownDays }}</strong> 天。
                  </span>
                  <span v-else-if="auth.currentUser?.lastUsernameChangeTime">
                    下次可修改日期：<strong>{{ nextChangeDate }}</strong>
                  </span>
                </p>
              </div>
              <div class="form-group">
                <label>昵称 <span class="label-required">*</span></label>
                <input v-model="userForm.nickname" class="form-control input-enhanced" placeholder="设置您的昵称"
                       required type="text" maxlength="50"/>
              </div>
              <div class="form-row">
                <div class="form-group">
                  <label>性别</label>
                  <select v-model.number="userForm.gender" class="form-control input-enhanced">
                    <option :value="0">未知</option>
                    <option :value="1">男</option>
                    <option :value="2">女</option>
                  </select>
                </div>
                <div class="form-group">
                  <label>生日</label>
                  <input v-model="userForm.birthday" class="form-control input-enhanced" type="date"/>
                </div>
              </div>
              <div class="form-group">
                <label>邮箱</label>
                <div class="input-with-button">
                  <input :value="auth.currentUser?.email || '未绑定邮箱（历史兼容账户）'" class="form-control input-enhanced"
                         disabled type="text"/>
                  <button type="button" class="btn btn-small" @click="openEmailModal">
                    {{ auth.currentUser?.email ? '更换' : '绑定验证' }}
                  </button>
                </div>
                <p class="field-hint">
                  <span v-if="auth.currentUser?.emailVerified === 1" style="color:#16a34a;font-weight:600;">✅ 邮箱已验证</span>
                  <span v-else style="color:#d97706;font-weight:600;">⚠️ 未绑定或未验证邮箱，建议绑定以便使用邮箱登录及找回密码</span>
                </p>
              </div>
              <div class="form-group">
                <label>手机号</label>
                <div class="input-with-button">
                  <input :value="userForm.phone || '未绑定手机号'" class="form-control input-enhanced"
                         disabled type="text"/>
                  <button type="button" class="btn btn-small" @click="openPhoneModal">
                    {{ userForm.phone ? '安全变更' : '绑定' }}
                  </button>
                </div>
                <p class="field-hint">
                  <span v-if="!userForm.phone">未绑定手机号（选填）。</span>
                  <span v-else-if="auth.currentUser?.phoneVerified === 1" style="color:#16a34a;font-weight:600;">✅ 已验证手机号</span>
                  <span v-else style="color:#64748b;">已绑定（当前系统未接入短信验证，状态：未短信验证；变更需验证账户密码与邮箱验证码）</span>
                </p>
              </div>
              <div class="form-group">
                <label>备注</label>
                <textarea v-model="userForm.remark" class="form-control input-enhanced" placeholder="备注信息（选填）"
                          rows="3" maxlength="500"></textarea>
              </div>
              <button class="btn btn-shimmer" type="submit" style="width:100%;">💾 保存修改</button>
            </form>
          </div>

          <!-- Change Password Card -->
          <div class="card" style="margin-top:24px;">
            <h3>🔒 修改密码</h3>
            <form @submit.prevent="submitPasswordChange">
              <div class="form-group">
                <label>当前密码 <span class="label-required">*</span></label>
                <input v-model="pwdForm.oldPassword" autocomplete="current-password" class="form-control input-enhanced"
                       maxlength="72" placeholder="请输入当前登录密码" required type="password"/>
              </div>
              <div class="form-row">
                <div class="form-group">
                  <label>新密码 <span class="label-required">*</span></label>
                  <input v-model="pwdForm.newPassword" autocomplete="new-password" class="form-control input-enhanced"
                         maxlength="72" minlength="6" placeholder="至少6位新密码" required type="password"/>
                </div>
                <div class="form-group">
                  <label>确认新密码 <span class="label-required">*</span></label>
                  <input v-model="pwdForm.confirmPassword" autocomplete="new-password" class="form-control input-enhanced"
                         maxlength="72" minlength="6" placeholder="请再次输入新密码" required type="password"/>
                </div>
              </div>
              <button class="btn btn-shimmer" type="submit" style="width:100%;">更新密码</button>
            </form>
          </div>
        </div>
      </div>
    </div>

    <!-- Bind / Update Email Modal -->
    <div v-if="showEmailModal" :class="['modal-overlay', { active: showEmailModal }]" @click.self="showEmailModal = false">
      <div class="modal-enhanced" style="max-width:440px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon">✉️</span>
            <h3>{{ auth.currentUser?.email ? '更换绑定邮箱' : '绑定并验证邮箱' }}</h3>
          </div>
          <button class="modal-close" type="button" @click="showEmailModal = false">✕</button>
        </div>
        <div class="modal-body">
          <form @submit.prevent="submitEmailBind">
            <div class="form-group">
              <label>当前登录密码 <span class="label-required">*</span></label>
              <input v-model="emailBindForm.currentPassword" class="form-control input-enhanced"
                     placeholder="请输入当前密码确认身份" required type="password"/>
            </div>
            <div class="form-group">
              <label>新邮箱地址 <span class="label-required">*</span></label>
              <input v-model="emailBindForm.email" class="form-control input-enhanced"
                     placeholder="请输入真实可收信的邮箱" required type="email"/>
            </div>
            <div class="form-group">
              <label>邮箱验证码 <span class="label-required">*</span></label>
              <div class="input-with-button">
                <input v-model="emailBindForm.emailCode" class="form-control input-enhanced"
                       maxlength="6" placeholder="6位数字验证码" required type="text"/>
                <button :disabled="emailCodeSending || emailCountdown > 0" class="btn btn-small"
                        type="button" @click="sendEmailBindCode">
                  {{ emailCountdown > 0 ? `${emailCountdown}s` : (emailCodeSending ? '发送中' : '获取验证码') }}
                </button>
              </div>
            </div>
            <button class="btn btn-shimmer" type="submit" style="width:100%;">确认绑定</button>
          </form>
        </div>
      </div>
    </div>

    <!-- Bind / Change Phone Modal -->
    <div v-if="showPhoneModal" :class="['modal-overlay', { active: showPhoneModal }]" @click.self="showPhoneModal = false">
      <div class="modal-enhanced" style="max-width:440px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon">📱</span>
            <h3>{{ userForm.phone ? '安全变更手机号' : '绑定手机号' }}</h3>
          </div>
          <button class="modal-close" type="button" @click="showPhoneModal = false">✕</button>
        </div>
        <div class="modal-body">
          <form @submit.prevent="submitPhoneUpdate">
            <div class="form-group">
              <label>当前登录密码 <span class="label-required">*</span></label>
              <input v-model="phoneForm.currentPassword" class="form-control input-enhanced"
                     placeholder="请输入当前密码" required type="password"/>
            </div>
            <div v-if="userForm.phone && auth.currentUser?.emailVerified === 1" class="form-group">
              <label>邮箱安全验证码 <span class="label-required">*</span></label>
              <div class="input-with-button">
                <input v-model="phoneForm.emailCode" class="form-control input-enhanced"
                       maxlength="6" placeholder="发送至已验证邮箱的6位验证码" required type="text"/>
                <button :disabled="phoneCodeSending || phoneCountdown > 0" class="btn btn-small"
                        type="button" @click="sendPhoneChangeCode">
                  {{ phoneCountdown > 0 ? `${phoneCountdown}s` : (phoneCodeSending ? '发送中' : '获取验证码') }}
                </button>
              </div>
            </div>
            <div class="form-group">
              <label>新手机号 <span class="label-required">*</span></label>
              <input v-model="phoneForm.phone" class="form-control input-enhanced"
                     maxlength="20" placeholder="请输入11位有效手机号" required type="text"/>
            </div>
            <p class="field-hint" style="margin-bottom:14px;">
              注意：系统当前未接入短信服务，绑定后手机号可用于账号登录，验证状态标注为「未短信验证」。
            </p>
            <button class="btn btn-shimmer" type="submit" style="width:100%;">确认保存</button>
          </form>
        </div>
      </div>
    </div>

    <SiteFooter/>
  </div>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)
const avatarInputRef = ref(null)

const avatarPreview = ref('')
const userForm = reactive({
  nickname: '',
  gender: 0,
  birthday: '',
  phone: '',
  remark: ''
})

const verifyForm = reactive({
  realName: '',
  idCard: ''
})

const usernameForm = reactive({
  newUsername: ''
})

const pwdForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: ''
})

const showEmailModal = ref(false)
const emailCodeSending = ref(false)
const emailCountdown = ref(0)
let emailTimer = null
const emailBindForm = reactive({
  currentPassword: '',
  email: '',
  emailCode: ''
})

const showPhoneModal = ref(false)
const phoneCodeSending = ref(false)
const phoneCountdown = ref(0)
let phoneTimer = null
const phoneForm = reactive({
  currentPassword: '',
  emailCode: '',
  phone: ''
})

const ONE_YEAR_MS = 365 * 24 * 60 * 60 * 1000

const canChangeUsername = computed(() => {
  const last = auth.currentUser?.lastUsernameChangeTime
  if (!last) return true
  const elapsed = Date.now() - new Date(last).getTime()
  return elapsed >= ONE_YEAR_MS
})

const nextChangeDate = computed(() => {
  const last = auth.currentUser?.lastUsernameChangeTime
  if (!last) return ''
  const next = new Date(new Date(last).getTime() + ONE_YEAR_MS)
  return next.toLocaleDateString('zh-CN')
})

const usernameCooldownDays = computed(() => {
  const last = auth.currentUser?.lastUsernameChangeTime
  if (!last) return 0
  const elapsed = Date.now() - new Date(last).getTime()
  if (elapsed >= ONE_YEAR_MS) return 0
  return Math.ceil((ONE_YEAR_MS - elapsed) / (24 * 60 * 60 * 1000))
})

function showAlert(message, type = 'success') {
  modalRef.value?.showModal(message, type)
}

function maskIdCard(idCard) {
  if (!idCard || idCard.length < 8) return idCard
  return idCard.substring(0, 3) + '***********' + idCard.substring(14)
}

// ── Avatar ──────────────────────────────────────────────────

function triggerAvatarUpload() {
  avatarInputRef.value?.click()
}

async function handleAvatarChange(event) {
  const target = event.target
  const file = target.files?.[0]
  if (!file) return

  if (!file.type.startsWith('image/')) {
    showAlert('请选择图片文件', 'error')
    return
  }

  const formData = new FormData()
  formData.append('file', file)

  try {
    const response = await api.post(`/users/${auth.currentUser.id}/avatar`, formData, {
      headers: {'Content-Type': 'multipart/form-data'}
    })
    avatarPreview.value = response.data.avatarUrl
    if (auth.currentUser) {
      auth.currentUser.avatarUrl = response.data.avatarUrl
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showAlert('头像上传成功')
  } catch (error) {
    showAlert(error.response?.data?.error || '上传失败', 'error')
  } finally {
    target.value = ''
  }
}

// ── Profile ─────────────────────────────────────────────────

function loadProfile() {
  const u = auth.currentUser
  if (!u) return
  usernameForm.newUsername = u.username || ''
  userForm.nickname = u.nickname || u.username || ''
  userForm.gender = u.gender || 0
  userForm.birthday = u.birthday || ''
  userForm.phone = u.phone || ''
  userForm.remark = u.remark || ''
  avatarPreview.value = u.avatarUrl || ''
}

async function saveProfile() {
  if (!userForm.nickname.trim()) {
    showAlert('昵称不能为空', 'error')
    return
  }
  try {
    await api.put(`/users/${auth.currentUser.id}/profile`, {
      nickname: userForm.nickname.trim(),
      gender: userForm.gender,
      birthday: userForm.birthday || null,
      remark: userForm.remark.trim()
    })
    if (auth.currentUser) {
      const u = auth.currentUser
      u.nickname = userForm.nickname.trim()
      u.gender = userForm.gender
      u.birthday = userForm.birthday
      u.remark = userForm.remark.trim()
      localStorage.setItem('user', JSON.stringify(u))
    }
    showAlert('资料已保存')
  } catch (error) {
    showAlert(error.response?.data?.error || '保存失败', 'error')
  }
}

async function submitPasswordChange() {
  if (pwdForm.newPassword.length < 6) {
    showAlert('新密码长度至少 6 位', 'error')
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    showAlert('两次输入的新密码不一致', 'error')
    return
  }
  const result = await auth.changePassword({
    oldPassword: pwdForm.oldPassword,
    newPassword: pwdForm.newPassword,
    confirmPassword: pwdForm.confirmPassword
  })
  if (result.error) {
    showAlert(result.error, 'error')
    return
  }
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirmPassword = ''
  showAlert('密码修改成功')
}

function openEmailModal() {
  emailBindForm.currentPassword = ''
  emailBindForm.email = auth.currentUser?.email || ''
  emailBindForm.emailCode = ''
  showEmailModal.value = true
}

async function sendEmailBindCode() {
  if (!emailBindForm.email.trim()) {
    showAlert('请输入邮箱地址', 'error')
    return
  }
  emailCodeSending.value = true
  try {
    const res = await auth.sendEmailCode(emailBindForm.email.trim(), 'EMAIL_BIND')
    if (res.error) {
      showAlert(res.error, 'error')
      if (res.retryAfter > 0) startLocalCountdown(emailCountdown, res.retryAfter, (t) => { emailTimer = t }, emailTimer)
      return
    }
    showAlert(`验证码已发送至 ${res.maskedEmail}`, 'success')
    startLocalCountdown(emailCountdown, res.resendAfter || 60, (t) => { emailTimer = t }, emailTimer)
  } finally {
    emailCodeSending.value = false
  }
}

async function submitEmailBind() {
  const res = await auth.bindEmail({
    currentPassword: emailBindForm.currentPassword,
    email: emailBindForm.email.trim(),
    emailCode: emailBindForm.emailCode.trim()
  })
  if (res.error) {
    showAlert(res.error, 'error')
    return
  }
  showEmailModal.value = false
  showAlert('邮箱绑定并验证成功')
}

function openPhoneModal() {
  phoneForm.currentPassword = ''
  phoneForm.emailCode = ''
  phoneForm.phone = userForm.phone || ''
  showPhoneModal.value = true
}

async function sendPhoneChangeCode() {
  if (!auth.currentUser?.email) {
    showAlert('请先绑定并验证邮箱', 'error')
    return
  }
  phoneCodeSending.value = true
  try {
    const res = await auth.sendEmailCode(auth.currentUser.email, 'PHONE_CHANGE')
    if (res.error) {
      showAlert(res.error, 'error')
      if (res.retryAfter > 0) startLocalCountdown(phoneCountdown, res.retryAfter, (t) => { phoneTimer = t }, phoneTimer)
      return
    }
    showAlert(`安全验证码已发送至 ${res.maskedEmail}`, 'success')
    startLocalCountdown(phoneCountdown, res.resendAfter || 60, (t) => { phoneTimer = t }, phoneTimer)
  } finally {
    phoneCodeSending.value = false
  }
}

async function submitPhoneUpdate() {
  const cleanPhone = phoneForm.phone.trim().replace(/[\s\-()]/g, '')
  if (!/^(\+86|0086|86)?1[3-9]\d{9}$/.test(cleanPhone)) {
    showAlert('手机号格式不正确', 'error')
    return
  }
  try {
    const res = await api.put(`/users/${auth.currentUser.id}/phone`, {
      currentPassword: phoneForm.currentPassword,
      emailCode: phoneForm.emailCode.trim(),
      phone: cleanPhone
    })
    const finalPhone = res.data.phone || cleanPhone
    userForm.phone = finalPhone
    if (auth.currentUser) {
      auth.currentUser.phone = finalPhone
      auth.currentUser.phoneVerified = res.data.phoneVerified ?? 0
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showPhoneModal.value = false
    showAlert(res.data.message || '手机号已更新')
  } catch (error) {
    showAlert(error.response?.data?.error || '手机号变更失败', 'error')
  }
}

function startLocalCountdown(refCounter, seconds, saveTimer, oldTimer) {
  if (oldTimer) clearInterval(oldTimer)
  refCounter.value = Math.max(1, Math.ceil(seconds || 60))
  const t = setInterval(() => {
    refCounter.value -= 1
    if (refCounter.value <= 0) {
      clearInterval(t)
      refCounter.value = 0
    }
  }, 1000)
  saveTimer(t)
}

// ── Username ─────────────────────────────────────────────────

async function saveUsername() {
  const name = usernameForm.newUsername.trim()
  if (!name) {
    showAlert('请输入新用户名', 'error')
    return
  }
  if (name.length < 3) {
    showAlert('用户名至少需要3个字符', 'error')
    return
  }
  try {
    const response = await api.put(`/users/${auth.currentUser.id}/username`, {
      username: name
    })
    if (auth.currentUser) {
      auth.currentUser.username = name
      auth.currentUser.lastUsernameChangeTime = response.data.lastUsernameChangeTime
      if (response.data.token) {
        auth.setAuthToken(response.data.token, response.data.refreshToken || null)
      }
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showAlert('用户名修改成功（每年仅可修改一次）')
    usernameForm.newUsername = ''
  } catch (error) {
    showAlert(error.response?.data?.error || '修改失败', 'error')
  }
}

// ── Real-name verification ───────────────────────────────────

async function submitVerify() {
  if (!verifyForm.realName.trim() || !verifyForm.idCard.trim()) {
    showAlert('请填写完整的实名信息', 'error')
    return
  }
  try {
    const response = await api.post(`/users/${auth.currentUser.id}/verify`, {
      realName: verifyForm.realName.trim(),
      idCard: verifyForm.idCard.trim()
    })
    if (auth.currentUser) {
      auth.currentUser.isVerified = 1
      auth.currentUser.realName = verifyForm.realName.trim()
      auth.currentUser.idCard = verifyForm.idCard.trim()
      if (response.data.gender != null) {
        auth.currentUser.gender = response.data.gender
        userForm.gender = response.data.gender
      }
      if (response.data.birthday) {
        auth.currentUser.birthday = response.data.birthday
        userForm.birthday = response.data.birthday
      }
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showAlert('实名认证成功！现在可以预约疫苗了')
    verifyForm.realName = ''
    verifyForm.idCard = ''
  } catch (error) {
    showAlert(error.response?.data?.error || '实名认证失败', 'error')
  }
}

onMounted(() => {
  if (!auth.isUser) {
    router.replace('/')
    return
  }
  loadProfile()
})
</script>

<style scoped>
.settings-layout {
  display: grid;
  grid-template-columns: 320px 1fr;
  gap: 24px;
  align-items: start;
}

@media (max-width: 768px) {
  .settings-layout {
    grid-template-columns: 1fr;
  }
}

/* Avatar */
.card-avatar-section {
  text-align: center;
}

.avatar-upload {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}

.avatar-preview {
  width: 120px;
  height: 120px;
  border-radius: 50%;
  background: linear-gradient(135deg, #4361ee, #7209b7);
  background-size: cover;
  background-position: center;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  position: relative;
  transition: all 0.3s ease;
  box-shadow: 0 6px 24px rgba(67, 97, 238, 0.25);
}

.avatar-preview:hover {
  transform: scale(1.05);
}

.avatar-initial {
  font-size: 2.8rem;
  font-weight: 700;
  color: white;
}

.avatar-overlay {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.35);
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition: opacity 0.3s ease;
}

.avatar-overlay span {
  font-size: 1.5rem;
}

.avatar-preview:hover .avatar-overlay {
  opacity: 1;
}

.avatar-hint {
  font-size: 0.8rem;
  color: #94a3b8;
  margin: 0;
}

/* Form */
.form-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}

@media (max-width: 480px) {
  .form-row {
    grid-template-columns: 1fr;
  }
}

.form-group {
  margin-bottom: 16px;
}

.form-group label {
  display: block;
  font-size: 0.85rem;
  font-weight: 600;
  margin-bottom: 6px;
  color: var(--dark-color);
}

.label-required {
  color: #e53e3e;
  margin-left: 2px;
}

/* Verify */
.verify-notice {
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 12px;
  padding: 14px;
  margin-bottom: 16px;
  display: flex;
  gap: 10px;
  font-size: 0.82rem;
  color: #92400e;
  line-height: 1.5;
}

.verify-notice strong {
  display: block;
  margin-bottom: 4px;
  color: #78350f;
}

.verify-notice .notice-icon {
  font-size: 22px;
  flex-shrink: 0;
  margin-top: 2px;
}

.verify-hint {
  font-size: 0.75rem;
  color: #94a3b8;
  margin-top: 4px;
}

.input-with-button {
  display: flex;
  gap: 8px;
}

.input-with-button input {
  flex: 1;
}

.input-with-button input:disabled {
  background: #f1f5f9;
  color: #94a3b8;
  cursor: not-allowed;
}

.input-with-button .btn-small {
  padding: 8px 16px;
  font-size: 0.85rem;
  white-space: nowrap;
  flex-shrink: 0;
}

.field-hint {
  font-size: 0.75rem;
  color: #94a3b8;
  margin-top: 6px;
  line-height: 1.5;
}

.field-hint strong {
  color: #e53e3e;
}
</style>

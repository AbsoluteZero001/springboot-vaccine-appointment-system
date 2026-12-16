<template>
  <div>
    <SiteHeader active-nav="/settings" />

    <main class="homepage-main">
      <div class="container">
        <ModalMessage ref="modalRef" />

        <div class="dashboard-banner-enhanced">
          <div class="banner-content">
            <div class="banner-text">
              <h2>个人资料与账号安全</h2>
              <p class="banner-subtitle">管理头像、实名建档状态、邮箱/手机绑定与登录密码</p>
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
                  <span v-if="!avatarPreview" class="avatar-initial">
                    {{ (userForm.nickname || auth.currentUser?.username || '?')[0].toUpperCase() }}
                  </span>
                  <div class="avatar-overlay">
                    <Upload :size="20" />
                  </div>
                </div>
                <input ref="avatarInputRef" type="file" accept="image/*" style="display:none" @change="handleAvatarChange" />
                <strong style="font-size:0.96rem;">{{ userForm.nickname || auth.currentUser?.username }} (@{{ auth.currentUser?.username }})</strong>
                <button type="button" class="btn btn-outline btn-small" @click="triggerAvatarUpload">
                  <Upload :size="13" /> 更换头像照片
                </button>
              </div>
            </div>

            <div class="card" v-if="auth.currentUser?.isVerified !== 1">
              <h3 class="card-title-icon"><ShieldCheck :size="17" /> 实名认证</h3>
              <div class="verify-notice">
                <Lock :size="16" class="notice-icon" />
                <div>
                  <strong>请先完成实名认证</strong>
                  <p>根据《疫苗管理法》规定，接种疫苗须实名登记。</p>
                </div>
              </div>
              <form @submit.prevent="submitVerify">
                <div class="form-group">
                  <label>真实姓名 <span class="label-required">*</span></label>
                  <input v-model="verifyForm.realName" class="form-control" placeholder="请输入真实姓名" required type="text" maxlength="50" />
                </div>
                <div class="form-group">
                  <label>身份证号码 <span class="label-required">*</span></label>
                  <input v-model="verifyForm.idCard" class="form-control" placeholder="请输入18位身份证号码" required type="text" maxlength="18" />
                </div>
                <button class="btn" type="submit" style="width:100%;">提交认证</button>
              </form>
            </div>

            <div class="card" v-else>
              <h3 class="card-title-icon"><ShieldCheck :size="17" style="color:var(--success-color);" /> 实名认证状态</h3>
              <div class="verified-box">
                <CheckCircle2 :size="22" style="color:var(--success-color);flex-shrink:0;" />
                <div>
                  <strong>已完成实名建档</strong>
                  <p>{{ auth.currentUser.realName }} · {{ maskIdCard(auth.currentUser.idCard || '') }}</p>
                </div>
              </div>
            </div>
          </div>

          <!-- Right: Profile Form & Security -->
          <div class="settings-main">
            <div class="card">
              <h3>编辑个人资料</h3>
              <form @submit.prevent="saveProfile">
                <div class="form-row">
                  <div class="form-group">
                    <label>用户名 <span class="label-required">*</span></label>
                    <div class="input-with-button">
                      <input
                        v-model="usernameForm.newUsername"
                        class="form-control"
                        placeholder="修改用户名"
                        type="text"
                        maxlength="50"
                        :disabled="!canChangeUsername"
                      />
                      <button
                        type="button"
                        class="btn btn-outline btn-small"
                        :disabled="!canChangeUsername || !usernameForm.newUsername.trim()"
                        @click="saveUsername"
                      >
                        {{ canChangeUsername ? '修改' : '冷却中' }}
                      </button>
                    </div>
                    <p class="field-hint">
                      每年限修改一次。
                      <span v-if="!canChangeUsername && usernameCooldownDays > 0">还需等待 <strong>{{ usernameCooldownDays }}</strong> 天。</span>
                      <span v-else-if="auth.currentUser?.lastUsernameChangeTime">下次可改：<strong>{{ nextChangeDate }}</strong></span>
                    </p>
                  </div>

                  <div class="form-group">
                    <label>显示昵称 <span class="label-required">*</span></label>
                    <input v-model="userForm.nickname" class="form-control" placeholder="设置您的昵称" required type="text" maxlength="50" />
                  </div>
                </div>

                <div class="form-row">
                  <div class="form-group">
                    <label>性别</label>
                    <select v-model.number="userForm.gender" class="form-control">
                      <option :value="0">未知</option>
                      <option :value="1">男</option>
                      <option :value="2">女</option>
                    </select>
                  </div>
                  <div class="form-group">
                    <label>生日</label>
                    <input v-model="userForm.birthday" class="form-control" type="date" />
                  </div>
                </div>

                <div class="form-group">
                  <label>绑定邮箱</label>
                  <div class="input-with-button">
                    <input :value="auth.currentUser?.email || '未绑定邮箱（历史兼容账户）'" class="form-control" disabled type="text" />
                    <button type="button" class="btn btn-secondary btn-small" @click="openEmailModal">
                      {{ auth.currentUser?.email ? '更换' : '绑定验证' }}
                    </button>
                  </div>
                  <p class="field-hint">
                    <span v-if="auth.currentUser?.emailVerified === 1" style="color:var(--success-color);font-weight:600;">已验证邮箱</span>
                    <span v-else style="color:var(--warning-color);font-weight:600;">未绑定或未验证邮箱，建议绑定</span>
                  </p>
                </div>

                <div class="form-group">
                  <label>手机号码</label>
                  <div class="input-with-button">
                    <input :value="userForm.phone || '未绑定手机号'" class="form-control" disabled type="text" />
                    <button type="button" class="btn btn-secondary btn-small" @click="openPhoneModal">
                      {{ userForm.phone ? '安全变更' : '绑定' }}
                    </button>
                  </div>
                  <p class="field-hint">
                    <span v-if="!userForm.phone">未绑定手机号（选填）。</span>
                    <span v-else-if="auth.currentUser?.phoneVerified === 1" style="color:var(--success-color);font-weight:600;">已验证手机号</span>
                    <span v-else>已绑定（未短信验证，变更需验证密码与邮箱验证码）</span>
                  </p>
                </div>

                <div class="form-group">
                  <label>备注</label>
                  <textarea v-model="userForm.remark" class="form-control" placeholder="备注信息（选填）" rows="3" maxlength="500"></textarea>
                </div>

                <div style="display:flex; justify-content:flex-end;">
                  <button class="btn" type="submit">保存个人资料</button>
                </div>
              </form>
            </div>

            <div class="card">
              <h3 class="card-title-icon"><Lock :size="17" /> 修改登录密码</h3>
              <form @submit.prevent="submitPasswordChange">
                <div class="form-group">
                  <label>当前密码 <span class="label-required">*</span></label>
                  <input v-model="pwdForm.oldPassword" autocomplete="current-password" class="form-control" maxlength="72" placeholder="请输入当前登录密码" required type="password" />
                </div>
                <div class="form-group">
                  <label>新密码 <span class="label-required">*</span></label>
                  <input v-model="pwdForm.newPassword" autocomplete="new-password" class="form-control" maxlength="72" minlength="6" placeholder="至少6位新密码" required type="password" />
                </div>
                <div class="form-group">
                  <label>确认新密码 <span class="label-required">*</span></label>
                  <input v-model="pwdForm.confirmPassword" autocomplete="new-password" class="form-control" maxlength="72" minlength="6" placeholder="请再次输入新密码" required type="password" />
                </div>
                <div style="display:flex; justify-content:flex-end;">
                  <button class="btn" type="submit">更新密码</button>
                </div>
              </form>
            </div>
          </div>
        </div>
      </div>
    </main>

    <!-- Bind / Update Email Modal -->
    <div v-if="showEmailModal" :class="['modal-overlay', { active: showEmailModal }]" @click.self="showEmailModal = false">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><Mail :size="16" /></span>
            <h3>{{ auth.currentUser?.email ? '更换绑定邮箱' : '绑定并验证邮箱' }}</h3>
          </div>
          <button class="modal-close" type="button" @click="showEmailModal = false"><X :size="16" /></button>
        </div>
        <div class="modal-body">
          <form @submit.prevent="submitEmailBind">
            <div class="form-group">
              <label>当前登录密码 <span class="label-required">*</span></label>
              <input v-model="emailBindForm.currentPassword" class="form-control" placeholder="请输入当前密码确认身份" required type="password" />
            </div>
            <div class="form-group">
              <label>新邮箱地址 <span class="label-required">*</span></label>
              <input v-model="emailBindForm.email" class="form-control" placeholder="请输入真实可收信的邮箱" required type="email" />
            </div>
            <div class="form-group">
              <label>邮箱验证码 <span class="label-required">*</span></label>
              <div class="input-with-button">
                <input v-model="emailBindForm.emailCode" class="form-control" maxlength="6" placeholder="6位数字验证码" required type="text" />
                <button :disabled="emailCodeSending || emailCountdown > 0" class="btn btn-secondary btn-small" type="button" @click="sendEmailBindCode">
                  {{ emailCountdown > 0 ? `${emailCountdown}s` : (emailCodeSending ? '发送中' : '获取验证码') }}
                </button>
              </div>
            </div>
            <HumanChallengeBox
              ref="emailChallengeRef"
              v-model:captchaCode="emailCaptchaCode"
              v-model:captchaId="emailCaptchaId"
              v-model:turnstileToken="emailTurnstileToken"
              :channel-hint="emailChannelHint"
              :security-config="securityConfig"
              :visible="showEmailChallenge"
            />
            <button class="btn" type="submit" style="width:100%;">确认绑定</button>
          </form>
        </div>
      </div>
    </div>

    <!-- Bind / Change Phone Modal -->
    <div v-if="showPhoneModal" :class="['modal-overlay', { active: showPhoneModal }]" @click.self="showPhoneModal = false">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><Phone :size="16" /></span>
            <h3>{{ userForm.phone ? '安全变更手机号' : '绑定手机号' }}</h3>
          </div>
          <button class="modal-close" type="button" @click="showPhoneModal = false"><X :size="16" /></button>
        </div>
        <div class="modal-body">
          <form @submit.prevent="submitPhoneUpdate">
            <div class="form-group">
              <label>当前登录密码 <span class="label-required">*</span></label>
              <input v-model="phoneForm.currentPassword" class="form-control" placeholder="请输入当前密码" required type="password" />
            </div>
            <div v-if="userForm.phone && auth.currentUser?.emailVerified === 1" class="form-group">
              <label>邮箱安全验证码 <span class="label-required">*</span></label>
              <div class="input-with-button">
                <input v-model="phoneForm.emailCode" class="form-control" maxlength="6" placeholder="发送至已验证邮箱的6位验证码" required type="text" />
                <button :disabled="phoneCodeSending || phoneCountdown > 0" class="btn btn-secondary btn-small" type="button" @click="sendPhoneChangeCode">
                  {{ phoneCountdown > 0 ? `${phoneCountdown}s` : (phoneCodeSending ? '发送中' : '获取验证码') }}
                </button>
              </div>
            </div>
            <div class="form-group">
              <label>新手机号 <span class="label-required">*</span></label>
              <input v-model="phoneForm.phone" class="form-control" maxlength="20" placeholder="请输入11位有效手机号" required type="text" />
            </div>
            <p class="field-hint" style="margin-bottom:14px;">
              系统当前未接入短信服务，绑定后手机号可用于账号登录，验证状态标注为「未短信验证」。
            </p>
            <HumanChallengeBox
              ref="phoneChallengeRef"
              v-model:captchaCode="phoneCaptchaCode"
              v-model:captchaId="phoneCaptchaId"
              v-model:turnstileToken="phoneTurnstileToken"
              :channel-hint="phoneChannelHint"
              :security-config="securityConfig"
              :visible="showPhoneChallenge"
            />
            <button class="btn" type="submit" style="width:100%;">确认保存</button>
          </form>
        </div>
      </div>
    </div>

    <SiteFooter />
  </div>
</template>

<script setup>
import {computed, nextTick, onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import {CheckCircle2, Lock, Mail, Phone, ShieldCheck, Upload, X} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import HumanChallengeBox from '@/components/HumanChallengeBox.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)
const avatarInputRef = ref(null)

const avatarPreview = ref('')
const userForm = reactive({ nickname: '', gender: 0, birthday: '', phone: '', remark: '' })
const verifyForm = reactive({ realName: '', idCard: '' })
const usernameForm = reactive({ newUsername: '' })
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const showEmailModal = ref(false)
const emailCodeSending = ref(false)
const emailCountdown = ref(0)
let emailTimer = null
const emailBindForm = reactive({ currentPassword: '', email: '', emailCode: '' })

const showPhoneModal = ref(false)
const phoneCodeSending = ref(false)
const phoneCountdown = ref(0)
let phoneTimer = null
const phoneForm = reactive({ currentPassword: '', emailCode: '', phone: '' })

const securityConfig = reactive({
  turnstileEnabled: false,
  turnstileMode: 'off',
  turnstileSiteKey: '',
  localCaptchaEnabled: true,
  turnstileFallbackToLocal: true
})
const emailCaptchaTriggered = ref(false)
const phoneCaptchaTriggered = ref(false)
const emailChannelHint = ref('auto')
const phoneChannelHint = ref('auto')
const emailTurnstileToken = ref('')
const phoneTurnstileToken = ref('')
const emailCaptchaId = ref('')
const phoneCaptchaId = ref('')
const emailCaptchaCode = ref('')
const phoneCaptchaCode = ref('')
const emailChallengeRef = ref(null)
const phoneChallengeRef = ref(null)

const showEmailChallenge = computed(() =>
  emailCaptchaTriggered.value || (securityConfig.turnstileEnabled && securityConfig.turnstileMode === 'always')
)
const showPhoneChallenge = computed(() =>
  phoneCaptchaTriggered.value || (securityConfig.turnstileEnabled && securityConfig.turnstileMode === 'always')
)

const ONE_YEAR_MS = 365 * 24 * 60 * 60 * 1000

const canChangeUsername = computed(() => {
  const last = auth.currentUser?.lastUsernameChangeTime
  if (!last) return true
  return (Date.now() - new Date(last).getTime()) >= ONE_YEAR_MS
})

const nextChangeDate = computed(() => {
  const last = auth.currentUser?.lastUsernameChangeTime
  if (!last) return ''
  return new Date(new Date(last).getTime() + ONE_YEAR_MS).toLocaleDateString('zh-CN')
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
  emailTurnstileToken.value = ''
  emailCaptchaId.value = ''
  emailCaptchaCode.value = ''
  emailCaptchaTriggered.value = false
  showEmailModal.value = true
}

async function sendEmailBindCode() {
  if (!emailBindForm.email.trim()) {
    showAlert('请输入邮箱地址', 'error')
    return
  }
  emailCodeSending.value = true
  try {
    const res = await auth.sendEmailCode(emailBindForm.email.trim(), 'EMAIL_BIND', {
      turnstileToken: emailTurnstileToken.value,
      captchaId: emailCaptchaId.value,
      captchaCode: emailCaptchaCode.value
    })
    if (res.error) {
      if (res.captchaRequired) {
        emailCaptchaTriggered.value = true
        if (res.challengeChannel) emailChannelHint.value = res.challengeChannel
        await nextTick()
        emailChallengeRef.value?.refresh()
      }
      showAlert(res.error, 'error')
      if (res.retryAfter > 0) startLocalCountdown(emailCountdown, res.retryAfter, (t) => { emailTimer = t }, emailTimer)
      return
    }
    emailTurnstileToken.value = ''
    emailCaptchaId.value = ''
    emailCaptchaCode.value = ''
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
    emailCode: emailBindForm.emailCode.trim(),
    turnstileToken: emailTurnstileToken.value || undefined,
    captchaId: emailCaptchaId.value || undefined,
    captchaCode: emailCaptchaCode.value || undefined
  })
  if (res.error) {
    if (res.captchaRequired) {
      emailCaptchaTriggered.value = true
      if (res.challengeChannel) emailChannelHint.value = res.challengeChannel
      await nextTick()
      emailChallengeRef.value?.refresh()
    }
    showAlert(res.error, 'error')
    return
  }
  emailTurnstileToken.value = ''
  emailCaptchaId.value = ''
  emailCaptchaCode.value = ''
  emailCaptchaTriggered.value = false
  showEmailModal.value = false
  showAlert('邮箱绑定并验证成功')
}

function openPhoneModal() {
  phoneForm.currentPassword = ''
  phoneForm.emailCode = ''
  phoneForm.phone = userForm.phone || ''
  phoneTurnstileToken.value = ''
  phoneCaptchaId.value = ''
  phoneCaptchaCode.value = ''
  phoneCaptchaTriggered.value = false
  showPhoneModal.value = true
}

async function sendPhoneChangeCode() {
  if (!auth.currentUser?.email) {
    showAlert('请先绑定并验证邮箱', 'error')
    return
  }
  phoneCodeSending.value = true
  try {
    const res = await auth.sendEmailCode(auth.currentUser.email, 'PHONE_CHANGE', {
      turnstileToken: phoneTurnstileToken.value,
      captchaId: phoneCaptchaId.value,
      captchaCode: phoneCaptchaCode.value
    })
    if (res.error) {
      if (res.captchaRequired) {
        phoneCaptchaTriggered.value = true
        if (res.challengeChannel) phoneChannelHint.value = res.challengeChannel
        await nextTick()
        phoneChallengeRef.value?.refresh()
      }
      showAlert(res.error, 'error')
      if (res.retryAfter > 0) startLocalCountdown(phoneCountdown, res.retryAfter, (t) => { phoneTimer = t }, phoneTimer)
      return
    }
    phoneTurnstileToken.value = ''
    phoneCaptchaId.value = ''
    phoneCaptchaCode.value = ''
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
      phone: cleanPhone,
      turnstileToken: phoneTurnstileToken.value || undefined,
      captchaId: phoneCaptchaId.value || undefined,
      captchaCode: phoneCaptchaCode.value || undefined
    })
    const finalPhone = res.data.phone || cleanPhone
    userForm.phone = finalPhone
    if (auth.currentUser) {
      auth.currentUser.phone = finalPhone
      auth.currentUser.phoneVerified = res.data.phoneVerified ?? 0
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    phoneTurnstileToken.value = ''
    phoneCaptchaId.value = ''
    phoneCaptchaCode.value = ''
    phoneCaptchaTriggered.value = false
    showPhoneModal.value = false
    showAlert(res.data.message || '手机号已更新')
  } catch (error) {
    const data = error.response?.data
    if (data?.captchaRequired) {
      phoneCaptchaTriggered.value = true
      if (data.challengeChannel) phoneChannelHint.value = data.challengeChannel
      await nextTick()
      phoneChallengeRef.value?.refresh()
    }
    showAlert(data?.error || data?.message || '手机号变更失败', 'error')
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
    const response = await api.put(`/users/${auth.currentUser.id}/username`, { username: name })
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

onMounted(async () => {
  if (!auth.isUser) {
    router.replace('/')
    return
  }
  loadProfile()
  const cfg = await auth.getSecurityConfig()
  securityConfig.turnstileEnabled = Boolean(cfg.turnstileEnabled)
  securityConfig.turnstileMode = cfg.turnstileMode || 'off'
  securityConfig.turnstileSiteKey = cfg.turnstileSiteKey || ''
  securityConfig.localCaptchaEnabled = cfg.localCaptchaEnabled !== false
  securityConfig.turnstileFallbackToLocal = cfg.turnstileFallbackToLocal !== false
})
</script>

<style scoped>
.settings-layout {
  display: grid;
  grid-template-columns: 320px 1fr;
  gap: 24px;
  align-items: start;
}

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
  width: 96px;
  height: 96px;
  border-radius: 50%;
  background: var(--primary-color);
  background-size: cover;
  background-position: center;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  position: relative;
  overflow: hidden;
}

.avatar-initial {
  font-size: 2.2rem;
  font-weight: 700;
  color: #FFFFFF;
}

.avatar-overlay {
  position: absolute;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  color: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition: opacity 0.2s ease;
}

.avatar-preview:hover .avatar-overlay {
  opacity: 1;
}

.card-title-icon {
  display: flex;
  align-items: center;
  gap: 8px;
}

.verified-box {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  background: var(--success-soft);
  border-radius: var(--border-radius);
}

.verified-box strong {
  display: block;
  color: var(--success-color);
  font-size: 0.9rem;
}

.verified-box p {
  margin: 2px 0 0;
  font-size: 0.78rem;
  color: var(--ink-secondary);
}

.verify-notice {
  background: var(--warning-soft);
  border: 1px solid #FDE68A;
  border-radius: var(--border-radius-sm);
  padding: 12px;
  margin-bottom: 14px;
  display: flex;
  gap: 8px;
  font-size: 0.8rem;
  color: #92400E;
}

.verify-notice strong { display: block; margin-bottom: 2px; }
.verify-notice p { margin: 0; }

.input-with-button {
  display: flex;
  gap: 8px;
}

.input-with-button input {
  flex: 1;
  min-width: 0;
}

.field-hint {
  font-size: 0.74rem;
  color: var(--gray-light);
  margin: 5px 0 0;
}

.field-hint strong {
  color: var(--danger-color);
}

@media (max-width: 900px) {
  .settings-layout {
    grid-template-columns: 1fr;
  }
}
</style>

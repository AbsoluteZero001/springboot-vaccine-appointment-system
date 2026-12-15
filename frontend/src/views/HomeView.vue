<template>
  <div>
    <SiteHeader active-nav="/" />

    <!-- Hero Section -->
    <section class="hero-section">
      <div class="hero-particles">
        <div v-for="i in 15" :key="i" class="hero-particle"></div>
      </div>
      <div class="hero-content">
        <div class="hero-text">
          <div class="hero-badge">
            <span class="hero-badge-dot"></span>
            国家免疫规划信息平台
          </div>
          <h1>守护健康，<span>疫苗先行</span></h1>
          <p>在线预约 · 安全接种 · 为全生命周期健康保驾护航<br/>科学防疫，共筑免疫屏障</p>
          <div class="hero-stats">
            <div class="hero-stat">
              <h3><span class="ticker-value">10</span>万+</h3>
              <p>服务人次</p>
            </div>
            <div class="hero-stat">
              <h3><span class="ticker-value">50</span>+</h3>
              <p>疫苗种类</p>
            </div>
            <div class="hero-stat">
              <h3><span class="ticker-value">99</span>%</h3>
              <p>满意度</p>
            </div>
          </div>
        </div>
        <div class="hero-poster">
          <div class="hero-poster-bg">
            <MedicalIllustration type="shield" size="md" width="140px"/>
          </div>
          <div class="hero-poster-content">
            <div class="hero-poster-icon-wrap">
              <span class="hero-poster-icon-animated">🛡️</span>
            </div>
            <h3>全民疫苗接种</h3>
            <p>保护自己，守护家人</p>
            <span class="poster-badge">立即预约 →</span>
          </div>
        </div>
      </div>
    </section>

    <!-- Main Content -->
    <main class="homepage-main">
      <div class="container">
        <div class="homepage-layout">
          <!-- Left Column -->
          <div class="homepage-left">
            <div class="section-title">
              <span class="section-title-icon">📢</span>
              <h2>疫苗防控热点资讯</h2>
              <a class="more-link" href="#">
                更多 <span class="more-arrow">→</span>
              </a>
            </div>

            <NewsCarousel />

            <div class="section-title" style="margin-top: 12px;">
              <span class="section-title-icon">✨</span>
              <h2>平台服务</h2>
            </div>

            <div class="info-grid">
              <div class="info-card-enhanced">
                <div class="info-card-icon-wrap blue">
                  <MedicalIllustration type="calendar" size="sm" width="40px"/>
                </div>
                <h3>在线预约</h3>
                <p>足不出户即可预约疫苗接种，选择就近接种点与合适时间段，方便快捷。</p>
              </div>
              <div class="info-card-enhanced">
                <div class="info-card-icon-wrap green">
                  <MedicalIllustration type="shield" size="sm" width="40px"/>
                </div>
                <h3>安全可靠</h3>
                <p>严格保护个人隐私信息，所有数据加密传输，符合国家信息安全等级保护要求。</p>
              </div>
              <div class="info-card-enhanced">
                <div class="info-card-icon-wrap purple">
                  <MedicalIllustration type="doctor" size="sm" width="40px"/>
                </div>
                <h3>接种记录</h3>
                <p>在线查看个人完整疫苗接种记录，电子凭证随时下载，入学出国必备。</p>
              </div>
              <div class="info-card-enhanced">
                <div class="info-card-icon-wrap pink">
                  <MedicalIllustration type="heartbeat" size="sm" width="60px"/>
                </div>
                <h3>智能提醒</h3>
                <p>接种前自动推送提醒通知，续种时间智能计算，不再错过任何一针疫苗。</p>
              </div>
            </div>
          </div>

          <!-- Right Column - Login Card -->
          <div class="homepage-right">
            <div class="login-card-enhanced">
              <div class="login-card-header-enhanced">
                <div class="login-header-icon">
                  <MedicalIllustration type="hospital" size="sm" width="50px"/>
                </div>
                <h2>欢迎登录</h2>
                <p>登录后即可预约疫苗接种</p>
              </div>

              <div class="login-tabs-enhanced">
                <button :class="['login-tab-enhanced', { active: activeTab === 'user-login' }]"
                        @click="activeTab = 'user-login'">
                  <span>🔑</span> 用户登录
                </button>
                <button :class="['login-tab-enhanced', { active: activeTab === 'user-register' }]"
                        @click="activeTab = 'user-register'">
                  <span>📝</span> 用户注册
                </button>
              </div>

              <!-- User Login -->
              <div :class="['login-tab-content', { active: activeTab === 'user-login' }]">
                <form @submit.prevent="handleLogin">
                  <div class="form-group-enhanced">
                    <label>登录账号</label>
                    <div class="input-icon-wrap">
                      <span class="input-icon">👤</span>
                      <input v-model="loginForm.account" autocomplete="username" class="form-control input-enhanced"
                             maxlength="100" placeholder="请输入用户名 / 邮箱 / 手机号" required type="text"/>
                    </div>
                  </div>
                  <div class="form-group-enhanced">
                    <div class="label-row">
                      <label style="margin-bottom:0;">密码</label>
                      <button class="link-btn" type="button" @click="openForgotModal">忘记密码？</button>
                    </div>
                    <div class="input-icon-wrap">
                      <span class="input-icon">🔒</span>
                      <input v-model="loginForm.password" autocomplete="current-password" class="form-control input-enhanced"
                             maxlength="72" placeholder="请输入密码" required type="password"/>
                    </div>
                  </div>
                  <div v-if="showLoginTurnstile" class="form-group-enhanced turnstile-box">
                    <div ref="loginTurnstileEl"></div>
                  </div>
                  <LoginMessage :data="loginMsgData" />
                  <div class="btn-center-wrap">
                    <button class="btn btn-shimmer btn-login-submit" type="submit">登 录</button>
                  </div>
                  <div class="auth-quick-links">
                    <span>还没有账号？</span>
                    <button class="link-btn" type="button" @click="activeTab = 'user-register'">立即注册</button>
                  </div>
                </form>
              </div>

              <!-- User Register -->
              <div :class="['login-tab-content', { active: activeTab === 'user-register' }]">
                <form @submit.prevent="handleRegister">
                  <div class="form-group-enhanced">
                    <label>用户名 <span class="label-required">*</span></label>
                    <input v-model="regForm.username" autocomplete="username" class="form-control input-enhanced"
                           maxlength="50" placeholder="请设置用户名（2-50位，不含@）" required type="text"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>邮箱 <span class="label-required">*</span></label>
                    <div class="input-icon-wrap">
                      <span class="input-icon">✉️</span>
                      <input v-model="regForm.email" autocomplete="email" class="form-control input-enhanced"
                             maxlength="100" placeholder="支持 QQ / 163 / Outlook / Gmail / 企业邮箱等" required type="email"/>
                    </div>
                  </div>
                  <div class="form-group-enhanced">
                    <label>手机号 <span class="label-optional">（选填）</span></label>
                    <input v-model="regForm.phone" autocomplete="tel" class="form-control input-enhanced"
                           maxlength="20" placeholder="选填，可用于接种通知与手机号登录" type="text"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>邮箱验证码 <span class="label-required">*</span></label>
                    <div class="code-row">
                      <input v-model="regForm.emailCode" autocomplete="one-time-code" class="form-control input-enhanced"
                             inputmode="numeric" maxlength="6" placeholder="6 位数字验证码" required type="text"/>
                      <button :disabled="!canSendCode" class="btn-code" type="button" @click="handleSendCode">
                        {{ codeButtonText }}
                      </button>
                    </div>
                    <p class="code-tip">系统将向您的邮箱发送 6 位验证码（10 分钟内有效），未收到请检查垃圾邮件</p>
                  </div>
                  <div class="form-group-enhanced">
                    <label>密码 <span class="label-required">*</span></label>
                    <input v-model="regForm.password" autocomplete="new-password" class="form-control input-enhanced"
                           maxlength="72" minlength="6" placeholder="请设置密码（6-72位）" required type="password"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>确认密码 <span class="label-required">*</span></label>
                    <input v-model="regForm.confirmPassword" autocomplete="new-password" class="form-control input-enhanced"
                           maxlength="72" minlength="6" placeholder="请再次输入密码" required type="password"/>
                  </div>
                  <div v-if="showRegTurnstile" class="form-group-enhanced turnstile-box">
                    <div ref="regTurnstileEl"></div>
                  </div>
                  <p class="register-hint">性别、生日等资料可在登录后到「个人资料」完善；实名认证时会按身份证自动补全。</p>
                  <LoginMessage :data="regMsgData" />
                  <div class="btn-center-wrap">
                    <button class="btn btn-shimmer btn-login-submit" type="submit">注 册</button>
                  </div>
                </form>
              </div>

            </div>
          </div>
        </div>
      </div>
    </main>

    <SiteFooter />

    <!-- Forgot Password Modal -->
    <div v-if="showForgotModal" :class="['modal-overlay', { active: showForgotModal }]" @click.self="closeForgotModal">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon">🔑</span>
            <h3>找回密码（邮箱验证）</h3>
          </div>
          <button class="modal-close" type="button" @click="closeForgotModal">✕</button>
        </div>
        <div class="modal-body">
          <p class="register-hint" style="margin-top:0;">
            请输入账号绑定的已验证邮箱接收 6 位验证码重置密码（暂未接入短信找回服务）。
          </p>
          <form @submit.prevent="handleResetPassword">
            <div class="form-group-enhanced">
              <label>绑定邮箱 <span class="label-required">*</span></label>
              <input v-model="forgotForm.email" autocomplete="email" class="form-control input-enhanced"
                     maxlength="100" placeholder="请输入注册/绑定的邮箱地址" required type="email"/>
            </div>
            <div class="form-group-enhanced">
              <label>邮箱验证码 <span class="label-required">*</span></label>
              <div class="code-row">
                <input v-model="forgotForm.emailCode" class="form-control input-enhanced" inputmode="numeric"
                       maxlength="6" placeholder="6 位数字验证码" required type="text"/>
                <button :disabled="!canSendForgotCode" class="btn-code" type="button" @click="handleSendForgotCode">
                  {{ forgotCodeButtonText }}
                </button>
              </div>
            </div>
            <div class="form-group-enhanced">
              <label>新密码 <span class="label-required">*</span></label>
              <input v-model="forgotForm.newPassword" autocomplete="new-password" class="form-control input-enhanced"
                     maxlength="72" minlength="6" placeholder="请设置新密码（6-72位）" required type="password"/>
            </div>
            <div class="form-group-enhanced">
              <label>确认新密码 <span class="label-required">*</span></label>
              <input v-model="forgotForm.confirmPassword" autocomplete="new-password" class="form-control input-enhanced"
                     maxlength="72" minlength="6" placeholder="请再次输入新密码" required type="password"/>
            </div>
            <div v-if="securityConfig.turnstileEnabled" class="form-group-enhanced turnstile-box">
              <div ref="forgotTurnstileEl"></div>
            </div>
            <LoginMessage :data="forgotMsgData" />
            <div class="btn-center-wrap" style="margin-top:8px;">
              <button class="btn btn-shimmer btn-login-submit" type="submit">确认重置密码</button>
            </div>
          </form>
        </div>
      </div>
    </div>

    <!-- Alert container for inline alerts -->
    <ModalMessage ref="alertRef"/>
  </div>
</template>

<script setup>
import {computed, nextTick, onMounted, onUnmounted, reactive, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import NewsCarousel from '@/components/NewsCarousel.vue'
import LoginMessage from '@/components/LoginMessage.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import MedicalIllustration from '@/components/MedicalIllustration.vue'
import {useAuthStore} from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()
const alertRef = ref(null)

const activeTab = ref('user-login')

const loginForm = reactive({ account: '', password: '' })
const regForm = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  phone: '',
  email: '',
  emailCode: ''
})

const showForgotModal = ref(false)
const forgotForm = reactive({
  email: '',
  emailCode: '',
  newPassword: '',
  confirmPassword: ''
})

const loginMsgData = ref(null)
const regMsgData = ref(null)
const forgotMsgData = ref(null)

// ── Turnstile 人机验证 ─────────────────────────────────────
const securityConfig = reactive({
  turnstileEnabled: false,
  turnstileMode: 'off',
  turnstileSiteKey: ''
})
const loginCaptchaTriggered = ref(false)
const regCaptchaTriggered = ref(false)
const loginTurnstileToken = ref('')
const regTurnstileToken = ref('')
const forgotTurnstileToken = ref('')
const loginTurnstileEl = ref(null)
const regTurnstileEl = ref(null)
const forgotTurnstileEl = ref(null)
let loginWidgetId = null
let regWidgetId = null
let forgotWidgetId = null

const showLoginTurnstile = computed(() =>
  securityConfig.turnstileEnabled && (securityConfig.turnstileMode === 'always' || loginCaptchaTriggered.value)
)
const showRegTurnstile = computed(() =>
  securityConfig.turnstileEnabled && (securityConfig.turnstileMode === 'always' || regCaptchaTriggered.value)
)

function ensureTurnstileScript() {
  if (!securityConfig.turnstileEnabled || !securityConfig.turnstileSiteKey) return Promise.resolve(false)
  if (window.turnstile) return Promise.resolve(true)
  return new Promise((resolve) => {
    const existing = document.querySelector('script[data-turnstile-api]')
    if (existing) {
      existing.addEventListener('load', () => resolve(Boolean(window.turnstile)))
      return
    }
    const script = document.createElement('script')
    script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit'
    script.async = true
    script.defer = true
    script.dataset.turnstileApi = '1'
    script.onload = () => resolve(Boolean(window.turnstile))
    script.onerror = () => resolve(false)
    document.head.appendChild(script)
  })
}

async function renderTurnstileWidget(targetEl, currentWidgetId, onToken) {
  if (!securityConfig.turnstileEnabled || !securityConfig.turnstileSiteKey || !targetEl) return currentWidgetId
  const ready = await ensureTurnstileScript()
  if (!ready || !window.turnstile) return currentWidgetId
  if (currentWidgetId !== null) {
    window.turnstile.reset(currentWidgetId)
    return currentWidgetId
  }
  return window.turnstile.render(targetEl, {
    sitekey: securityConfig.turnstileSiteKey,
    callback: (token) => onToken(token),
    'expired-callback': () => onToken('')
  })
}

watch(showLoginTurnstile, async (visible) => {
  if (visible) {
    await nextTick()
    loginWidgetId = await renderTurnstileWidget(loginTurnstileEl.value, loginWidgetId, (t) => { loginTurnstileToken.value = t })
  }
})

watch(showRegTurnstile, async (visible) => {
  if (visible) {
    await nextTick()
    regWidgetId = await renderTurnstileWidget(regTurnstileEl.value, regWidgetId, (t) => { regTurnstileToken.value = t })
  }
})

// ── 邮箱验证码 ───────────────────────────────────────────
const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*\.(?:[A-Za-z]{2,}|xn--[A-Za-z0-9]+)$/
const PHONE_RE = /^1[3-9]\d{9}$/
const codeSending = ref(false)
const countdown = ref(0)
const codeSentEmail = ref('')
let countdownTimer = null

const forgotCodeSending = ref(false)
const forgotCountdown = ref(0)
const forgotSentEmail = ref('')
let forgotCountdownTimer = null

const emailChanged = computed(() => regForm.email.trim().toLowerCase() !== codeSentEmail.value)
const canSendCode = computed(() => !codeSending.value && (countdown.value <= 0 || emailChanged.value))
const codeButtonText = computed(() => {
  if (codeSending.value) return '发送中...'
  if (countdown.value > 0 && !emailChanged.value) return `${countdown.value} 秒后重发`
  return '获取验证码'
})

const forgotEmailChanged = computed(() => forgotForm.email.trim().toLowerCase() !== forgotSentEmail.value)
const canSendForgotCode = computed(() => !forgotCodeSending.value && (forgotCountdown.value <= 0 || forgotEmailChanged.value))
const forgotCodeButtonText = computed(() => {
  if (forgotCodeSending.value) return '发送中...'
  if (forgotCountdown.value > 0 && !forgotEmailChanged.value) return `${forgotCountdown.value} 秒后重发`
  return '获取验证码'
})

function clearCountdown() {
  if (countdownTimer) {
    clearInterval(countdownTimer)
    countdownTimer = null
  }
  countdown.value = 0
}

function startCountdown(seconds) {
  clearCountdown()
  countdown.value = Math.max(1, Math.ceil(seconds || 60))
  countdownTimer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) clearCountdown()
  }, 1000)
}

function clearForgotCountdown() {
  if (forgotCountdownTimer) {
    clearInterval(forgotCountdownTimer)
    forgotCountdownTimer = null
  }
  forgotCountdown.value = 0
}

function startForgotCountdown(seconds) {
  clearForgotCountdown()
  forgotCountdown.value = Math.max(1, Math.ceil(seconds || 60))
  forgotCountdownTimer = setInterval(() => {
    forgotCountdown.value -= 1
    if (forgotCountdown.value <= 0) clearForgotCountdown()
  }, 1000)
}

async function handleSendCode() {
  const email = regForm.email.trim()
  regMsgData.value = null
  if (!email) {
    regMsgData.value = {error: '请输入邮箱地址'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    regMsgData.value = {error: '邮箱格式不正确，请输入常见邮箱地址（如 QQ、163、Outlook、Gmail 等）'}
    return
  }
  codeSending.value = true
  let result
  try {
    result = await auth.sendEmailCode(email, 'REGISTER', regTurnstileToken.value || null)
  } finally {
    codeSending.value = false
  }

  if (result.error) {
    if (result.captchaRequired) {
      regCaptchaTriggered.value = true
    }
    regMsgData.value = {error: result.error}
    if (result.retryAfter > 0) startCountdown(result.retryAfter)
    showAlert(result.error, 'error')
    return
  }

  regMsgData.value = null
  const minutes = Math.max(1, Math.round((result.expireSeconds || 600) / 60))
  codeSentEmail.value = email.toLowerCase()
  regForm.emailCode = ''
  showAlert(`验证码已发送至 ${result.maskedEmail}，${minutes} 分钟内有效`, 'success')
  startCountdown(result.resendAfter || 60)
}

async function handleSendForgotCode() {
  const email = forgotForm.email.trim()
  forgotMsgData.value = null
  if (!email) {
    forgotMsgData.value = {error: '请输入绑定邮箱地址'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    forgotMsgData.value = {error: '邮箱格式不正确'}
    return
  }
  forgotCodeSending.value = true
  let result
  try {
    result = await auth.sendEmailCode(email, 'PASSWORD_RESET', forgotTurnstileToken.value || null)
  } finally {
    forgotCodeSending.value = false
  }
  if (result.error) {
    forgotMsgData.value = {error: result.error}
    if (result.retryAfter > 0) startForgotCountdown(result.retryAfter)
    return
  }
  forgotSentEmail.value = email.toLowerCase()
  showAlert(`若邮箱已绑定有效账户，重置验证码已发送至 ${result.maskedEmail}`, 'success')
  startForgotCountdown(result.resendAfter || 60)
}

async function openForgotModal() {
  forgotMsgData.value = null
  if (loginForm.account.includes('@')) {
    forgotForm.email = loginForm.account.trim()
  }
  showForgotModal.value = true
  if (securityConfig.turnstileEnabled) {
    await nextTick()
    forgotWidgetId = await renderTurnstileWidget(forgotTurnstileEl.value, forgotWidgetId, (t) => { forgotTurnstileToken.value = t })
  }
}

function closeForgotModal() {
  showForgotModal.value = false
  forgotMsgData.value = null
}

async function handleResetPassword() {
  forgotMsgData.value = null
  if (!EMAIL_RE.test(forgotForm.email.trim())) {
    forgotMsgData.value = {error: '请输入有效的邮箱地址'}
    return
  }
  if (!/^\d{6}$/.test(forgotForm.emailCode.trim())) {
    forgotMsgData.value = {error: '请输入 6 位数字验证码'}
    return
  }
  if (forgotForm.newPassword.length < 6) {
    forgotMsgData.value = {error: '新密码长度至少 6 位'}
    return
  }
  if (forgotForm.newPassword !== forgotForm.confirmPassword) {
    forgotMsgData.value = {error: '两次输入的新密码不一致'}
    return
  }

  const result = await auth.resetPassword({
    email: forgotForm.email.trim(),
    emailCode: forgotForm.emailCode.trim(),
    newPassword: forgotForm.newPassword,
    confirmPassword: forgotForm.confirmPassword,
    turnstileToken: forgotTurnstileToken.value || undefined
  })
  if (result.error) {
    forgotMsgData.value = {error: result.error}
    return
  }
  showAlert('密码重置成功，请使用新密码登录', 'success')
  loginForm.account = forgotForm.email.trim()
  loginForm.password = ''
  forgotForm.email = ''
  forgotForm.emailCode = ''
  forgotForm.newPassword = ''
  forgotForm.confirmPassword = ''
  clearForgotCountdown()
  closeForgotModal()
  activeTab.value = 'user-login'
}

function showAlert(message, type = 'success') {
  alertRef.value?.showModal(message, type)
}

async function handleLogin() {
  const result = await auth.login(
    loginForm.account.trim(),
    loginForm.password,
    loginTurnstileToken.value || null
  )
  if (!result.error && !result.frozen) {
    loginMsgData.value = null
    showAlert('登录成功！正在跳转...')
    setTimeout(() => {
      if (auth.isAdmin) router.push('/admin')
      else router.push('/dashboard')
    }, 800)
  } else {
    if (result.captchaRequired) {
      loginCaptchaTriggered.value = true
      if (loginWidgetId !== null && window.turnstile) {
        window.turnstile.reset(loginWidgetId)
      }
    }
    loginMsgData.value = result
    if (result.frozen) {
      showAlert(`安全冷却中，请 ${result.freezeSeconds || 0} 秒后重试`, 'error')
    } else if (result.error) {
      showAlert(result.error, 'error')
    }
  }
}

async function handleRegister() {
  regMsgData.value = null
  const username = regForm.username.trim()
  if (!username || username.length < 2) {
    regMsgData.value = {error: '用户名至少需要 2 个字符'}
    return
  }
  if (username.includes('@')) {
    regMsgData.value = {error: '用户名不可包含 @ 符号'}
    return
  }
  const email = regForm.email.trim()
  if (!email) {
    regMsgData.value = {error: '邮箱不能为空'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    regMsgData.value = {error: '邮箱格式不正确，请填写真实可收信的邮箱'}
    return
  }
  const rawPhone = regForm.phone.trim().replace(/[\s\-()]/g, '')
  if (rawPhone && !PHONE_RE.test(rawPhone.replace(/^(\+86|0086|86)/, ''))) {
    regMsgData.value = {error: '手机号格式不正确，请填写 11 位有效手机号或留空'}
    return
  }
  if (!/^\d{6}$/.test(regForm.emailCode.trim())) {
    regMsgData.value = {error: '请输入 6 位邮箱验证码'}
    return
  }
  if (regForm.password.length < 6) {
    regMsgData.value = {error: '密码长度至少 6 位'}
    return
  }
  if (regForm.password !== regForm.confirmPassword) {
    regMsgData.value = {error: '两次输入的密码不一致'}
    return
  }

  const payload = {
    username,
    password: regForm.password,
    confirmPassword: regForm.confirmPassword,
    email,
    emailCode: regForm.emailCode.trim()
  }
  if (rawPhone) {
    payload.phone = rawPhone
  }
  if (regTurnstileToken.value) {
    payload.turnstileToken = regTurnstileToken.value
  }

  const result = await auth.registerUser(payload)
  if (!result.error) {
    regMsgData.value = null
    showAlert('注册成功！请使用用户名、邮箱或手机号登录', 'success')
    loginForm.account = username
    loginForm.password = ''
    activeTab.value = 'user-login'
    regForm.username = ''
    regForm.password = ''
    regForm.confirmPassword = ''
    regForm.phone = ''
    regForm.email = ''
    regForm.emailCode = ''
    codeSentEmail.value = ''
    clearCountdown()
  } else {
    if (result.captchaRequired) {
      regCaptchaTriggered.value = true
    }
    regMsgData.value = result
  }
}

onMounted(async () => {
  if (auth.isLoggedIn) {
    if (auth.isAdmin) router.replace('/admin')
    else router.replace('/dashboard')
    return
  }
  const cfg = await auth.getSecurityConfig()
  securityConfig.turnstileEnabled = Boolean(cfg.turnstileEnabled)
  securityConfig.turnstileMode = cfg.turnstileMode || 'off'
  securityConfig.turnstileSiteKey = cfg.turnstileSiteKey || ''
  if (showLoginTurnstile.value) {
    await nextTick()
    loginWidgetId = await renderTurnstileWidget(loginTurnstileEl.value, loginWidgetId, (t) => { loginTurnstileToken.value = t })
  }
})

onUnmounted(() => {
  clearCountdown()
  clearForgotCountdown()
})
</script>

<style scoped>
/* Enhanced Hero */
.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  background: rgba(255, 255, 255, 0.1);
  border: 1px solid rgba(255, 255, 255, 0.15);
  padding: 6px 18px;
  border-radius: 50px;
  font-size: 0.82rem;
  color: rgba(255, 255, 255, 0.8);
  margin-bottom: 16px;
  backdrop-filter: blur(5px);
}

.hero-badge-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #4cc9f0;
  animation: pulse-glow 2s infinite;
}

.hero-poster {
  position: relative;
  flex: 0 0 380px;
  height: 320px;
  border-radius: 20px;
  overflow: hidden;
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.1) 0%, rgba(255, 255, 255, 0.04) 100%);
  border: 1px solid rgba(255, 255, 255, 0.12);
  backdrop-filter: blur(10px);
  display: flex;
  align-items: center;
  justify-content: center;
}

.hero-poster-bg {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0.2;
}

.hero-poster-content {
  text-align: center;
  padding: 30px;
  position: relative;
  z-index: 1;
}

.hero-poster-icon-wrap {
  margin-bottom: 14px;
}

.hero-poster-icon-animated {
  font-size: 56px;
  display: inline-block;
  animation: float-slow 3s ease-in-out infinite;
  filter: drop-shadow(0 4px 8px rgba(0, 0, 0, 0.2));
}

/* Enhanced Section Title */
.section-title-icon {
  font-size: 22px;
}

.more-arrow {
  transition: transform 0.3s ease;
  display: inline-block;
}

.more-link:hover .more-arrow {
  transform: translateX(3px);
}

/* Enhanced Info Cards */
.info-card-enhanced {
  background: white;
  border-radius: var(--border-radius);
  padding: 24px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.04);
  transition: all 0.35s ease;
  border: 1px solid #f1f5f9;
  cursor: default;
  position: relative;
  overflow: hidden;
}

.info-card-enhanced::after {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
  transform: scaleX(0);
  transition: transform 0.4s ease;
}

.info-card-enhanced:hover {
  transform: translateY(-5px);
  box-shadow: 0 16px 40px rgba(0, 0, 0, 0.1);
  border-color: rgba(67, 97, 238, 0.12);
}

.info-card-enhanced:hover::after {
  transform: scaleX(1);
}

.info-card-icon-wrap {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16px;
  transition: transform 0.3s ease;
}

.info-card-enhanced:hover .info-card-icon-wrap {
  transform: scale(1.1);
}

.info-card-icon-wrap.blue {
  background: linear-gradient(135deg, #eff6ff, #dbeafe);
}

.info-card-icon-wrap.green {
  background: linear-gradient(135deg, #f0fdf4, #dcfce7);
}

.info-card-icon-wrap.purple {
  background: linear-gradient(135deg, #faf5ff, #f3e8ff);
}

.info-card-icon-wrap.pink {
  background: linear-gradient(135deg, #fdf2f8, #fce7f3);
}

.info-card-enhanced h3 {
  font-size: 1rem;
  font-weight: 700;
  color: var(--dark-color);
  margin-bottom: 8px;
}

.info-card-enhanced p {
  font-size: 0.85rem;
  color: var(--gray-color);
  line-height: 1.7;
}

/* Enhanced Login Card */
.login-card-enhanced {
  background: white;
  border-radius: var(--border-radius-lg);
  box-shadow: 0 8px 40px rgba(0, 0, 0, 0.08);
  overflow: hidden;
  border: 1px solid rgba(255, 255, 255, 0.3);
}

.login-card-header-enhanced {
  background: linear-gradient(135deg, #1e1b4b, #3730a3, #4361ee);
  padding: 28px;
  text-align: center;
  position: relative;
  overflow: hidden;
}

.login-card-header-enhanced::before {
  content: '';
  position: absolute;
  inset: 0;
  background: radial-gradient(circle at 30% 60%, rgba(76, 201, 240, 0.15) 0%, transparent 50%),
  radial-gradient(circle at 70% 30%, rgba(114, 9, 183, 0.1) 0%, transparent 50%);
  pointer-events: none;
}

.login-header-icon {
  margin-bottom: 12px;
  display: flex;
  justify-content: center;
  position: relative;
  z-index: 1;
  opacity: 0.35;
}

.login-card-header-enhanced h2 {
  color: white;
  font-size: 1.3rem;
  font-weight: 700;
  margin: 0;
  position: relative;
  z-index: 1;
}

.login-card-header-enhanced p {
  color: rgba(255, 255, 255, 0.65);
  font-size: 0.86rem;
  margin-top: 6px;
  position: relative;
  z-index: 1;
}

.login-tabs-enhanced {
  display: flex;
  border-bottom: 2px solid #e2e8f0;
  background: #fafbfc;
}

.login-tab-enhanced {
  flex: 1;
  padding: 14px 8px;
  text-align: center;
  cursor: pointer;
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--gray-color);
  border-bottom: 3px solid transparent;
  transition: all 0.25s ease;
  background: transparent;
  border-top: none;
  border-left: none;
  border-right: none;
  font-family: inherit;
}

.login-tab-enhanced:hover {
  color: var(--primary-color);
  background: rgba(67, 97, 238, 0.03);
}

.login-tab-enhanced.active {
  color: var(--primary-color);
  border-bottom-color: var(--primary-color);
  background: linear-gradient(to bottom, rgba(67, 97, 238, 0.04), transparent);
}

.form-group-enhanced {
  margin-bottom: 18px;
}

.form-group-enhanced label {
  display: block;
  margin-bottom: 6px;
  font-weight: 600;
  color: var(--dark-color);
  font-size: 0.86rem;
}

.input-icon-wrap {
  position: relative;
}

.input-icon {
  position: absolute;
  left: 14px;
  top: 50%;
  transform: translateY(-50%);
  font-size: 15px;
  z-index: 1;
  pointer-events: none;
}

.input-icon-wrap .form-control {
  padding-left: 40px;
}

.login-divider-enhanced {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 0 28px 16px;
  color: var(--gray-light);
  font-size: 0.8rem;
}

.login-divider-enhanced::before,
.login-divider-enhanced::after {
  content: '';
  flex: 1;
  height: 1px;
  background: #e2e8f0;
}

.login-card-admin-link {
  text-align: center;
  padding: 0 28px 22px;
}

.login-card-admin-link a {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--gray-color);
  text-decoration: none;
  font-size: 0.85rem;
  transition: all 0.3s ease;
  padding: 8px 20px;
  border-radius: 50px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}

.login-card-admin-link a:hover {
  color: var(--primary-color);
  border-color: var(--primary-color);
  background: white;
  transform: translateY(-1px);
  box-shadow: 0 4px 12px rgba(67, 97, 238, 0.1);
}

.label-required {
  color: #e53e3e;
  margin-left: 2px;
}

.label-optional {
  color: var(--gray-light);
  font-weight: 400;
  font-size: 0.78rem;
}

.label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.link-btn {
  background: none;
  border: none;
  padding: 0;
  color: var(--primary-color);
  font-family: inherit;
  font-size: 0.82rem;
  font-weight: 600;
  cursor: pointer;
}

.link-btn:hover {
  text-decoration: underline;
}

.auth-quick-links {
  margin-top: 12px;
  text-align: center;
  font-size: 0.84rem;
  color: var(--gray-color);
  display: flex;
  justify-content: center;
  gap: 6px;
}

.turnstile-box {
  display: flex;
  justify-content: center;
}

/* 邮箱验证码行 */
.code-row {
  display: flex;
  align-items: stretch;
  gap: 10px;
}

.code-row .form-control {
  flex: 1 1 auto;
  min-width: 0;
  letter-spacing: 2px;
}

.btn-code {
  flex: 0 0 auto;
  min-width: 118px;
  padding: 0 14px;
  border: 1.5px solid var(--primary-color);
  border-radius: var(--border-radius-sm, 8px);
  background: rgba(67, 97, 238, 0.06);
  color: var(--primary-color);
  font-family: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: all 0.25s ease;
}

.btn-code:hover:not(:disabled) {
  background: var(--primary-color);
  color: #fff;
  box-shadow: 0 4px 14px rgba(67, 97, 238, 0.28);
}

.btn-code:disabled {
  border-color: #e2e8f0;
  background: #f8fafc;
  color: var(--gray-light);
  cursor: not-allowed;
}

.code-tip {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--gray-light);
}

.register-hint {
  margin: -2px 0 14px;
  padding: 8px 12px;
  border-radius: 8px;
  background: rgba(67, 97, 238, 0.05);
  border-left: 3px solid var(--primary-color);
  font-size: 12px;
  line-height: 1.6;
  color: var(--gray-color);
}

textarea.form-control {
  font-family: inherit;
  padding-top: 10px;
}

@media (max-width: 768px) {
  .hero-poster {
    flex: none;
    width: 100%;
    max-width: 340px;
    height: 240px;
  }
}
</style>

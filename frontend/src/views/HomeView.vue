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
                    <label>用户名</label>
                    <div class="input-icon-wrap">
                      <span class="input-icon">👤</span>
                      <input v-model="loginForm.username" class="form-control input-enhanced" placeholder="请输入用户名"
                             required type="text"/>
                    </div>
                  </div>
                  <div class="form-group-enhanced">
                    <label>密码</label>
                    <div class="input-icon-wrap">
                      <span class="input-icon">🔒</span>
                      <input v-model="loginForm.password" class="form-control input-enhanced" placeholder="请输入密码"
                             required type="password"/>
                    </div>
                  </div>
                  <LoginMessage :data="loginMsgData" />
                  <div class="btn-center-wrap">
                    <button class="btn btn-shimmer btn-login-submit" type="submit">登 录</button>
                  </div>
                </form>
              </div>

              <!-- User Register -->
              <div :class="['login-tab-content', { active: activeTab === 'user-register' }]">
                <form @submit.prevent="handleRegister">
                  <div class="form-group-enhanced">
                    <label>用户名 <span class="label-required">*</span></label>
                    <input v-model="regForm.username" class="form-control input-enhanced" placeholder="请设置用户名"
                           required type="text"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>密码 <span class="label-required">*</span></label>
                    <input v-model="regForm.password" class="form-control input-enhanced"
                           placeholder="请设置密码（至少6位）"
                           required type="password" minlength="6"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>手机号 <span class="label-required">*</span></label>
                    <input v-model="regForm.phone" class="form-control input-enhanced"
                           placeholder="用于接种通知与预约联系" required type="text"/>
                  </div>
                  <div class="form-group-enhanced">
                    <label>邮箱 <span class="label-required">*</span></label>
                    <div class="input-icon-wrap">
                      <span class="input-icon">✉️</span>
                      <input v-model="regForm.email" autocomplete="email" class="form-control input-enhanced"
                             placeholder="支持 QQ / 163 / Outlook / Gmail / 企业邮箱等" required type="email"/>
                    </div>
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
                  <p class="register-hint">性别、生日等资料可在登录后到「设置」完善；实名认证时会按身份证自动补全。</p>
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

    <!-- Alert container for inline alerts -->
    <ModalMessage ref="alertRef"/>
  </div>
</template>

<script setup>
import {computed, onMounted, onUnmounted, reactive, ref} from 'vue'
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

const loginForm = reactive({ username: '', password: '' })
const regForm = reactive({
  username: '',
  password: '',
  phone: '',
  email: '',
  emailCode: ''
})

const loginMsgData = ref(null)
const regMsgData = ref(null)

// ── 邮箱验证码 ───────────────────────────────────────────
const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*\.(?:[A-Za-z]{2,}|xn--[A-Za-z0-9]+)$/
const codeSending = ref(false)
const countdown = ref(0)
const codeSentEmail = ref('')
let countdownTimer = null

const emailChanged = computed(() => regForm.email.trim().toLowerCase() !== codeSentEmail.value)
const canSendCode = computed(() => !codeSending.value && (countdown.value <= 0 || emailChanged.value))
const codeButtonText = computed(() => {
  if (codeSending.value) return '发送中...'
  if (countdown.value > 0 && !emailChanged.value) return `${countdown.value} 秒后重发`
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
    result = await auth.sendEmailCode(email)
  } finally {
    codeSending.value = false
  }

  if (result.error) {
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

function showAlert(message, type = 'success') {
  alertRef.value?.showModal(message, type)
}

async function handleLogin() {
  const result = await auth.login(loginForm.username, loginForm.password)
  if (!result.error && !result.frozen) {
    loginMsgData.value = null
    showAlert('登录成功！')
    setTimeout(() => {
      if (auth.isAdmin) router.push('/admin')
      else router.push('/dashboard')
    }, 1000)
  } else {
    loginMsgData.value = result
    if (result.frozen) {
      showAlert(`账户已锁定，${result.freezeSeconds || 0} 秒后重试`, 'error')
    } else if (result.error) {
      showAlert(result.error, 'error')
    }
  }
}

async function handleRegister() {
  regMsgData.value = null
  if (!regForm.phone.trim()) {
    regMsgData.value = {error: '手机号不能为空'}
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
  if (!/^\d{6}$/.test(regForm.emailCode.trim())) {
    regMsgData.value = {error: '请输入 6 位邮箱验证码'}
    return
  }
  const result = await auth.registerUser({
    username: regForm.username,
    password: regForm.password,
    phone: regForm.phone,
    email,
    emailCode: regForm.emailCode.trim()
  })
  if (!result.error) {
    regMsgData.value = null
    showAlert('注册成功！请登录，登录后可在「设置」完善资料', 'success')
    activeTab.value = 'user-login'
    regForm.username = ''
    regForm.password = ''
    regForm.phone = ''
    regForm.email = ''
    regForm.emailCode = ''
    codeSentEmail.value = ''
    clearCountdown()
  } else {
    regMsgData.value = result
  }
}

onMounted(() => {
  if (auth.isLoggedIn) {
    if (auth.isAdmin) router.replace('/admin')
    else router.replace('/dashboard')
  }
})

onUnmounted(() => clearCountdown())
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

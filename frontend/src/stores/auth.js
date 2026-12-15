import {defineStore} from 'pinia'
import {computed, ref} from 'vue'
import api from '@/services/api'
import axios from 'axios'

export const useAuthStore = defineStore('auth', () => {
    const currentUser = ref(null)
  const token = ref(null)
  const isAuthReady = ref(false)

    // Initialize from localStorage
  const storedUser = localStorage.getItem('user')
  const storedToken = localStorage.getItem('accessToken')
    if (storedUser) currentUser.value = JSON.parse(storedUser)
  if (storedToken) token.value = storedToken

    const isLoggedIn = computed(() => currentUser.value !== null)
    const isUser = computed(() => currentUser.value?.role === 'ROLE_USER')
    const isAdmin = computed(() => currentUser.value?.role === 'ROLE_ADMIN')
  const authToken = computed(() => token.value)
    const userRole = computed(() => currentUser.value?.role ?? null)

  function setAuthToken(t) {
    token.value = t
    localStorage.setItem('accessToken', t)
  }

    function setCurrentUser(u) {
        currentUser.value = u
    localStorage.setItem('user', JSON.stringify(u))
  }

  function clearAuth() {
      currentUser.value = null
    token.value = null
    localStorage.removeItem('user')
    localStorage.removeItem('accessToken')
  }

  function logout() {
    clearAuth()
    window.location.href = '/'
  }

    async function login(username, password) {
    try {
        const response = await api.post('/auth/login', {username, password})
        const body = response.data
        if (body.data && body.data.token) {
            setAuthToken(body.data.token)
            setCurrentUser({
                id: body.data.id,
                username: body.data.username,
                nickname: body.data.nickname || body.data.username,
                phone: body.data.phone || '',
                email: body.data.email || '',
                emailVerified: body.data.emailVerified || 0,
                role: body.data.role,
                status: body.data.status,
                isVerified: body.data.isVerified || 0,
                realName: body.data.realName || '',
                idCard: body.data.idCard || '',
                avatarUrl: body.data.avatarUrl || '',
                gender: body.data.gender ?? 0,
                birthday: body.data.birthday || '',
                remark: body.data.remark || '',
                lastUsernameChangeTime: body.data.lastUsernameChangeTime || ''
            })
        return {}
      }
        return body
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return { error: '网络连接失败，请稍后重试' }
    }
  }

  async function registerUser(userData) {
    try {
      await api.post('/users/register', userData)
      return {}
    } catch (error) {
      if (error.response?.data) {
        return { error: error.response.data.error || '注册失败' }
      }
      return { error: '网络连接失败，请稍后重试' }
    }
  }

  // 发送注册邮箱验证码
  async function sendEmailCode(email) {
    try {
      const response = await api.post('/auth/email-code', { email })
      const body = response.data
      if (body?.code !== 200 || !body?.data) {
        return { error: body?.error || body?.message || '验证码发送失败，请稍后重试' }
      }
      const data = body.data
      return {
        maskedEmail: data.maskedEmail || email,
        expireSeconds: data.expireSeconds ?? 600,
        resendAfter: data.resendAfter ?? 60,
        message: body.message || '验证码已发送'
      }
    } catch (error) {
      const data = error.response?.data
      if (data) {
        const errorCode = data.errorCode
        let message = data.error || data.message || '验证码发送失败，请稍后重试'
        // 兜底过滤：不向用户暴露内部环境变量或发件凭据相关文案
        if (errorCode === 'NOT_CONFIGURED' || /MAIL_[A-Z_]+|TENCENT_SES_[A-Z_]+|\u6388\u6743\u7801/.test(message)) {
          message = '系统邮件服务暂不可用，请稍后再试或联系管理员'
        }
        return {
          error: message,
          errorCode,
          retryAfter: data.retryAfter
        }
      }
      return { error: '网络连接失败，请稍后重试' }
    }
  }

    // Verify the stored token with the backend on app startup and sync user profile.
  async function verifySession() {
    const storedToken = localStorage.getItem('accessToken')
    if (!storedToken) {
      clearAuth()
      isAuthReady.value = true
      return
    }

    try {
        const response = await axios.get('/api/auth/verify', {
        headers: { Authorization: `Bearer ${storedToken}` }
      })
        // Sync full user profile from backend
        if (response.data.authenticated && response.data.id) {
            setCurrentUser({
                id: response.data.id,
                username: response.data.username,
                nickname: response.data.nickname || response.data.username,
                phone: response.data.phone || '',
                email: response.data.email || '',
                emailVerified: response.data.emailVerified || 0,
                role: response.data.role,
                status: response.data.status,
                isVerified: response.data.isVerified || 0,
                realName: response.data.realName || '',
                idCard: response.data.idCard || '',
                avatarUrl: response.data.avatarUrl || '',
                gender: response.data.gender ?? 0,
                birthday: response.data.birthday || '',
                remark: response.data.remark || '',
                lastUsernameChangeTime: response.data.lastUsernameChangeTime || ''
            })
        }
    } catch {
      clearAuth()
    }
    isAuthReady.value = true
  }

  return {
      currentUser,
    token,
    isAuthReady,
    isLoggedIn,
    isUser,
    isAdmin,
      userRole,
    authToken,
    setAuthToken,
      setCurrentUser,
    clearAuth,
    logout,
      login,
    registerUser,
    sendEmailCode,
    verifySession
  }
})

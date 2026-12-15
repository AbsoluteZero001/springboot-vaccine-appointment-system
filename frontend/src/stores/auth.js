import {defineStore} from 'pinia'
import {computed, ref} from 'vue'
import api from '@/services/api'
import axios from 'axios'

export const useAuthStore = defineStore('auth', () => {
  const currentUser = ref(null)
  const token = ref(null)
  const refreshToken = ref(null)
  const isAuthReady = ref(false)

  // Initialize from localStorage
  const storedUser = localStorage.getItem('user')
  const storedToken = localStorage.getItem('accessToken')
  const storedRefresh = localStorage.getItem('refreshToken')
  if (storedUser) {
    try {
      currentUser.value = JSON.parse(storedUser)
    } catch {
      localStorage.removeItem('user')
    }
  }
  if (storedToken) token.value = storedToken
  if (storedRefresh) refreshToken.value = storedRefresh

  const isLoggedIn = computed(() => currentUser.value !== null)
  const isUser = computed(() => currentUser.value?.role === 'ROLE_USER')
  const isAdmin = computed(() => currentUser.value?.role === 'ROLE_ADMIN')
  const authToken = computed(() => token.value)
  const userRole = computed(() => currentUser.value?.role ?? null)

  function setAuthToken(t, rt = null) {
    token.value = t
    localStorage.setItem('accessToken', t)
    if (rt) {
      refreshToken.value = rt
      localStorage.setItem('refreshToken', rt)
    }
  }

  function setCurrentUser(u) {
    currentUser.value = u
    localStorage.setItem('user', JSON.stringify(u))
  }

  function clearAuth() {
    currentUser.value = null
    token.value = null
    refreshToken.value = null
    localStorage.removeItem('user')
    localStorage.removeItem('accessToken')
    localStorage.removeItem('refreshToken')
  }

  async function logout() {
    const rt = localStorage.getItem('refreshToken')
    try {
      await api.post('/auth/logout', rt ? {refreshToken: rt} : {})
    } catch {
      // ignore logout error
    } finally {
      clearAuth()
      window.location.href = '/'
    }
  }

  function mapUserPayload(data) {
    return {
      id: data.id,
      username: data.username,
      nickname: data.nickname || data.username,
      phone: data.phone || '',
      phoneVerified: data.phoneVerified ?? 0,
      email: data.email || '',
      emailVerified: data.emailVerified ?? 0,
      role: data.role,
      status: data.status,
      accountStatus: data.accountStatus || 'ACTIVE',
      legacyUserNeedsEmailBinding: Boolean(data.legacyUserNeedsEmailBinding),
      isVerified: data.isVerified || 0,
      realName: data.realName || '',
      idCard: data.idCard || '',
      avatarUrl: data.avatarUrl || '',
      gender: data.gender ?? 0,
      birthday: data.birthday || '',
      remark: data.remark || '',
      lastUsernameChangeTime: data.lastUsernameChangeTime || '',
      createTime: data.createTime || ''
    }
  }

  async function login(account, password, turnstileToken = null) {
    try {
      const payload = {account, password}
      if (turnstileToken) {
        payload.turnstileToken = turnstileToken
      }
      const response = await api.post('/auth/login', payload)
      const body = response.data
      if (body.data && body.data.token) {
        setAuthToken(body.data.token, body.data.refreshToken || null)
        setCurrentUser(mapUserPayload(body.data))
        return {}
      }
      return body
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  async function registerUser(userData) {
    try {
      const response = await api.post('/users/register', userData)
      return {message: response.data?.message || '注册成功'}
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  // 发送邮箱验证码（支持 REGISTER / PASSWORD_RESET / EMAIL_BIND / PHONE_CHANGE）
  async function sendEmailCode(email, purpose = 'REGISTER', turnstileToken = null) {
    try {
      const payload = {email, purpose}
      if (turnstileToken) {
        payload.turnstileToken = turnstileToken
      }
      const response = await api.post('/auth/email-code', payload)
      const body = response.data
      if (body?.code !== 200 || !body?.data) {
        return {error: body?.error || body?.message || '验证码发送失败，请稍后重试'}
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
        if (errorCode === 'NOT_CONFIGURED' || /MAIL_[A-Z_]+|TENCENT_SES_[A-Z_]+|\u6388\u6743\u7801/.test(message)) {
          message = '系统邮件服务暂不可用，请稍后再试或联系管理员'
        }
        return {
          error: message,
          errorCode,
          retryAfter: data.retryAfter,
          captchaRequired: Boolean(data.captchaRequired),
          turnstileSiteKey: data.turnstileSiteKey || ''
        }
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  async function resetPassword(payload) {
    try {
      const response = await api.post('/auth/password/reset', payload)
      return {message: response.data?.message || '密码重置成功'}
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  async function changePassword(payload) {
    try {
      const response = await api.put('/auth/password', payload)
      const data = response.data?.data
      if (data?.token) {
        setAuthToken(data.token, data.refreshToken || null)
      }
      return {message: response.data?.message || '密码修改成功'}
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  async function bindEmail(payload) {
    try {
      const response = await api.post('/auth/email/bind', payload)
      const data = response.data?.data
      if (currentUser.value && data) {
        currentUser.value.email = data.email
        currentUser.value.emailVerified = data.emailVerified ?? 1
        currentUser.value.accountStatus = data.accountStatus || 'ACTIVE'
        currentUser.value.legacyUserNeedsEmailBinding = false
        setCurrentUser({...currentUser.value})
      }
      return {message: response.data?.message || '邮箱绑定成功'}
    } catch (error) {
      if (error.response?.data) {
        return error.response.data
      }
      return {error: '网络连接失败，请稍后重试'}
    }
  }

  async function getSecurityConfig() {
    try {
      const response = await api.get('/auth/security-config')
      return response.data || {turnstileEnabled: false, turnstileMode: 'off', turnstileSiteKey: ''}
    } catch {
      return {turnstileEnabled: false, turnstileMode: 'off', turnstileSiteKey: ''}
    }
  }

  // Verify the stored token with the backend on app startup and sync user profile.
  async function verifySession() {
    const storedAccess = localStorage.getItem('accessToken')
    const storedRt = localStorage.getItem('refreshToken')
    if (!storedAccess && !storedRt) {
      clearAuth()
      isAuthReady.value = true
      return
    }

    try {
      if (storedAccess) {
        const response = await axios.get('/api/auth/verify', {
          headers: {Authorization: `Bearer ${storedAccess}`}
        })
        if (response.data.authenticated && response.data.id) {
          setCurrentUser(mapUserPayload(response.data))
          isAuthReady.value = true
          return
        }
      }
    } catch {
      // Try refresh token below if access token expired
    }

    if (storedRt) {
      try {
        const refreshRes = await axios.post('/api/auth/refresh', {refreshToken: storedRt})
        const data = refreshRes.data?.data
        if (data?.token) {
          setAuthToken(data.token, data.refreshToken || null)
          const verifyRes = await axios.get('/api/auth/verify', {
            headers: {Authorization: `Bearer ${data.token}`}
          })
          if (verifyRes.data.authenticated && verifyRes.data.id) {
            setCurrentUser(mapUserPayload(verifyRes.data))
            isAuthReady.value = true
            return
          }
        }
      } catch {
        // fall through to clearAuth
      }
    }

    clearAuth()
    isAuthReady.value = true
  }

  return {
    currentUser,
    token,
    refreshToken,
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
    resetPassword,
    changePassword,
    bindEmail,
    getSecurityConfig,
    verifySession
  }
})

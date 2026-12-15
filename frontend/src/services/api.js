import axios from 'axios'

function getOrCreateDeviceId() {
  let id = localStorage.getItem('deviceId')
  if (!id) {
    id = (typeof crypto !== 'undefined' && crypto.randomUUID)
      ? crypto.randomUUID()
      : 'dev-' + Math.random().toString(36).slice(2) + Date.now().toString(36)
    localStorage.setItem('deviceId', id)
  }
  return id
}

const api = axios.create({
  baseURL: '/api',
  timeout: 15000,
  headers: {
    'Content-Type': 'application/json'
  }
})

// Request interceptor: attach auth token & device identifier
api.interceptors.request.use((config) => {
  const token = localStorage.getItem('accessToken')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  config.headers['X-Device-Id'] = getOrCreateDeviceId()
  return config
})

// Loading state
export let isLoading = false
let loadingCount = 0

export function setLoading(loading) {
  if (loading) {
    loadingCount++
    isLoading = true
  } else {
    loadingCount--
    if (loadingCount <= 0) {
      loadingCount = 0
      isLoading = false
    }
  }
}

// Request loading interceptor
api.interceptors.request.use((config) => {
  if (config.method && config.method !== 'get') {
    setLoading(true)
  }
  return config
})

let refreshPromise = null

function clearClientAuthAndRedirect() {
  localStorage.removeItem('user')
  localStorage.removeItem('admin')
  localStorage.removeItem('accessToken')
  localStorage.removeItem('refreshToken')
  if (window.location.pathname !== '/') {
    window.location.href = '/'
  }
}

api.interceptors.response.use(
  (response) => {
    if (response.config.method && response.config.method !== 'get') {
      setTimeout(() => setLoading(false), 300)
    }
    return response
  },
  async (error) => {
    setLoading(false)
    const originalRequest = error.config
    const status = error.response?.status
    const url = originalRequest?.url || ''
    const isAuthBypass = url.includes('/auth/login') || url.includes('/auth/refresh') || url.includes('/auth/logout')

    if (status === 401 && !isAuthBypass && originalRequest && !originalRequest._retry) {
      const refreshToken = localStorage.getItem('refreshToken')
      const accessToken = localStorage.getItem('accessToken')
      if (refreshToken) {
        originalRequest._retry = true
        try {
          if (!refreshPromise) {
            refreshPromise = axios.post('/api/auth/refresh', { refreshToken })
              .then((res) => {
                const data = res.data?.data
                if (data?.token) {
                  localStorage.setItem('accessToken', data.token)
                  if (data.refreshToken) {
                    localStorage.setItem('refreshToken', data.refreshToken)
                  }
                  return data.token
                }
                throw new Error('Refresh failed')
              })
              .finally(() => {
                refreshPromise = null
              })
          }
          const newToken = await refreshPromise
          originalRequest.headers.Authorization = `Bearer ${newToken}`
          return api(originalRequest)
        } catch {
          clearClientAuthAndRedirect()
        }
      } else if (accessToken) {
        clearClientAuthAndRedirect()
      }
    }
    return Promise.reject(error)
  }
)

export default api

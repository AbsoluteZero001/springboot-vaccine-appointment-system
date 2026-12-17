<template>
  <div v-if="visible" class="challenge-box">
    <div v-if="showTurnstilePanel" class="turnstile-wrap">
      <div ref="turnstileEl"></div>
      <div v-if="canUseLocal" class="challenge-switch-row">
        <button type="button" class="link-switch-btn" @click="switchToLocal">
          网络加载缓慢？切换图形验证码
        </button>
      </div>
    </div>

    <div v-else-if="canUseLocal" class="local-captcha-wrap">
      <div class="captcha-img-row">
        <button
          type="button"
          class="captcha-img-btn"
          title="点击刷新图形验证码"
          @click="loadLocalCaptcha"
        >
          <img v-if="imageBase64" :src="imageBase64" alt="图形验证码" class="captcha-img" />
          <span v-else class="captcha-placeholder">{{ loadingCaptcha ? '加载中...' : '点击获取' }}</span>
        </button>
        <input
          :value="captchaCode"
          type="text"
          maxlength="8"
          class="form-control captcha-input"
          placeholder="请输入右侧字符"
          autocomplete="off"
          @input="$emit('update:captchaCode', $event.target.value)"
        />
      </div>
      <div class="challenge-hint-row">
        <span class="challenge-hint">点击图片可刷新，有效期 2 分钟</span>
        <button
          v-if="turnstileAvailable"
          type="button"
          class="link-switch-btn"
          @click="switchToTurnstile"
        >
          切换 Turnstile
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { useAuthStore } from '@/stores/auth'

const props = defineProps({
  visible: { type: Boolean, default: false },
  securityConfig: {
    type: Object,
    default: () => ({
      turnstileEnabled: false,
      turnstileMode: 'off',
      turnstileSiteKey: '',
      localCaptchaEnabled: true,
      turnstileFallbackToLocal: true
    })
  },
  channelHint: { type: String, default: 'auto' },
  turnstileToken: { type: String, default: '' },
  captchaId: { type: String, default: '' },
  captchaCode: { type: String, default: '' }
})

const emit = defineEmits(['update:turnstileToken', 'update:captchaId', 'update:captchaCode'])

const auth = useAuthStore()
const turnstileEl = ref(null)
const widgetId = ref(null)
const imageBase64 = ref('')
const loadingCaptcha = ref(false)
const activeChannel = ref('auto')

const turnstileAvailable = computed(() =>
  Boolean(props.securityConfig?.turnstileEnabled && props.securityConfig?.turnstileSiteKey)
)

const canUseLocal = computed(() =>
  props.securityConfig?.localCaptchaEnabled !== false
)

const showTurnstilePanel = computed(() => {
  if (!turnstileAvailable.value) return false
  if (activeChannel.value === 'local') return false
  if (props.channelHint === 'local' && canUseLocal.value) return false
  return true
})

function ensureTurnstileScript() {
  if (!turnstileAvailable.value) return Promise.resolve(false)
  if (window.turnstile) return Promise.resolve(true)
  return new Promise((resolve) => {
    const timeoutId = setTimeout(() => resolve(false), 4500)
    const existing = document.querySelector('script[data-turnstile-api]')
    if (existing) {
      existing.addEventListener('load', () => {
        clearTimeout(timeoutId)
        resolve(Boolean(window.turnstile))
      })
      existing.addEventListener('error', () => {
        clearTimeout(timeoutId)
        resolve(false)
      })
      return
    }
    const script = document.createElement('script')
    script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit'
    script.async = true
    script.defer = true
    script.dataset.turnstileApi = '1'
    script.onload = () => {
      clearTimeout(timeoutId)
      resolve(Boolean(window.turnstile))
    }
    script.onerror = () => {
      clearTimeout(timeoutId)
      resolve(false)
    }
    document.head.appendChild(script)
  })
}

async function renderTurnstile() {
  if (!showTurnstilePanel.value || !turnstileEl.value) return
  const ready = await ensureTurnstileScript()
  if (!ready || !window.turnstile) {
    if (canUseLocal.value && props.securityConfig?.turnstileFallbackToLocal !== false) {
      await switchToLocal()
    }
    return
  }
  if (widgetId.value !== null) {
    window.turnstile.reset(widgetId.value)
    return
  }
  widgetId.value = window.turnstile.render(turnstileEl.value, {
    sitekey: props.securityConfig.turnstileSiteKey,
    callback: (token) => emit('update:turnstileToken', token || ''),
    'expired-callback': () => emit('update:turnstileToken', ''),
    'error-callback': () => {
      emit('update:turnstileToken', '')
      if (canUseLocal.value && props.securityConfig?.turnstileFallbackToLocal !== false) {
        switchToLocal()
      }
    }
  })
}

async function loadLocalCaptcha() {
  if (!canUseLocal.value || loadingCaptcha.value) return
  loadingCaptcha.value = true
  try {
    const res = await auth.getCaptcha()
    if (res && res.captchaId && res.imageBase64) {
      imageBase64.value = res.imageBase64
      emit('update:captchaId', res.captchaId)
      emit('update:captchaCode', '')
    }
  } finally {
    loadingCaptcha.value = false
  }
}

async function switchToLocal() {
  activeChannel.value = 'local'
  emit('update:turnstileToken', '')
  await loadLocalCaptcha()
}

async function switchToTurnstile() {
  activeChannel.value = 'turnstile'
  emit('update:captchaId', '')
  emit('update:captchaCode', '')
  await nextTick()
  await renderTurnstile()
}

async function refresh() {
  if (!props.visible) return
  if (showTurnstilePanel.value) {
    emit('update:turnstileToken', '')
    await nextTick()
    if (widgetId.value !== null && window.turnstile) {
      window.turnstile.reset(widgetId.value)
    } else {
      await renderTurnstile()
    }
  } else if (canUseLocal.value) {
    await loadLocalCaptcha()
  }
}

watch(() => props.channelHint, async (hint) => {
  if (hint === 'local' && canUseLocal.value) {
    activeChannel.value = 'local'
    if (props.visible) {
      await loadLocalCaptcha()
    }
  }
})

watch(() => props.visible, async (vis) => {
  if (!vis) return
  await nextTick()
  if (showTurnstilePanel.value) {
    await renderTurnstile()
  } else if (canUseLocal.value && !imageBase64.value) {
    await loadLocalCaptcha()
  }
}, { immediate: true })

defineExpose({ refresh, switchToLocal })
</script>

<style scoped>
.challenge-box {
  margin: 10px 0 14px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
}

.captcha-img-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.captcha-img-btn {
  flex-shrink: 0;
  padding: 0;
  width: 132px;
  height: 44px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  overflow: hidden;
  background: #ffffff;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
}

.captcha-img {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.captcha-placeholder {
  font-size: 0.78rem;
  color: #64748b;
}

.captcha-input {
  flex: 1;
  min-width: 0;
}

.challenge-switch-row,
.challenge-hint-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 6px;
}

.challenge-hint {
  font-size: 0.75rem;
  color: #64748b;
}

.link-switch-btn {
  background: none;
  border: none;
  padding: 0;
  font-size: 0.75rem;
  color: #0284c7;
  cursor: pointer;
  text-decoration: underline;
}
</style>

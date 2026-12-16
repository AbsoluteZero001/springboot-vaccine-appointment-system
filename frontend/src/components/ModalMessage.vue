<template>
  <Teleport to="body">
    <div v-if="visible" class="modal-msg-overlay" @click.self="dismiss">
      <div :class="['modal-msg', type]">
        <div class="modal-msg-icon-wrap">
          <CheckCircle2 v-if="type === 'success'" :size="30" />
          <XCircle v-else :size="30" />
        </div>
        <p class="modal-msg-text">{{ message }}</p>
        <button class="modal-msg-close" @click="dismiss">知道了</button>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import {ref} from 'vue'
import {CheckCircle2, XCircle} from 'lucide-vue-next'

const visible = ref(false)
const message = ref('')
const type = ref('success')
let timer = null

function showModal(msg, t = 'success') {
  if (timer) clearTimeout(timer)
  message.value = msg
  type.value = t
  visible.value = true
  timer = setTimeout(() => {
    visible.value = false
  }, 3000)
}

function dismiss() {
  if (timer) clearTimeout(timer)
  visible.value = false
}

defineExpose({showModal})
</script>

<style scoped>
.modal-msg-overlay {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(3px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 9999;
}

.modal-msg {
  background: var(--bg-card);
  border-radius: 16px;
  border: 1px solid var(--border-color);
  padding: 28px 32px;
  text-align: center;
  max-width: 380px;
  width: 90%;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.18);
  animation: scaleIn 0.18s ease-out;
}

.modal-msg-icon-wrap {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  margin: 0 auto 14px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.success .modal-msg-icon-wrap {
  background: var(--success-soft);
  color: var(--success-color);
}

.error .modal-msg-icon-wrap {
  background: var(--danger-soft);
  color: var(--danger-color);
}

.modal-msg-text {
  font-size: 0.98rem;
  font-weight: 600;
  color: var(--dark-color);
  margin: 0 0 20px;
  line-height: 1.55;
}

.modal-msg-close {
  padding: 9px 28px;
  border-radius: 8px;
  border: none;
  cursor: pointer;
  font-size: 0.88rem;
  font-weight: 600;
  transition: var(--transition-fast);
  font-family: inherit;
  color: #FFFFFF;
}

.success .modal-msg-close {
  background: var(--primary-color);
}

.success .modal-msg-close:hover {
  background: var(--primary-dark);
}

.error .modal-msg-close {
  background: var(--danger-color);
}

.error .modal-msg-close:hover {
  background: #B91C1C;
}

@keyframes scaleIn {
  from { transform: scale(0.92); opacity: 0; }
  to { transform: scale(1); opacity: 1; }
}
</style>

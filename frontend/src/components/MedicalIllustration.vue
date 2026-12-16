<template>
  <div :class="['medical-illustration-wrap', size]" :style="{ width: width || 'auto', height: height || 'auto' }">
    <svg v-if="type === 'vaccine'" viewBox="0 0 120 160" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="42" y="30" width="36" height="55" rx="6" fill="#F0FDFA" stroke="#0D9488" stroke-width="2"/>
      <rect x="50" y="10" width="20" height="24" rx="4" fill="#CCFBF1" stroke="#0F766E" stroke-width="1.5"/>
      <rect x="54" y="14" width="12" height="16" rx="3" fill="#FFFFFF"/>
      <circle cx="60" cy="52" r="8" fill="#0F766E" opacity="0.22"/>
      <line x1="48" y1="70" x2="72" y2="70" stroke="#0D9488" stroke-width="1.5" stroke-linecap="round"/>
      <line x1="48" y1="78" x2="72" y2="78" stroke="#0D9488" stroke-width="1.5" stroke-linecap="round"/>
      <rect x="48" y="92" width="24" height="4" rx="2" fill="#0F766E" opacity="0.45"/>
      <rect x="50" y="100" width="20" height="3" rx="1.5" fill="#99F6E4"/>
    </svg>

    <svg v-else-if="type === 'syringe'" viewBox="0 0 200 100" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="20" y="42" width="120" height="12" rx="6" fill="#CCFBF1" stroke="#0D9488" stroke-width="1.5"/>
      <rect x="30" y="45" width="96" height="6" rx="3" fill="#0F766E" opacity="0.4"/>
      <rect x="140" y="40" width="20" height="16" rx="3" fill="#F0FDFA" stroke="#0D9488" stroke-width="1.5"/>
      <line x1="160" y1="48" x2="185" y2="48" stroke="#0F766E" stroke-width="2" stroke-linecap="round"/>
      <line x1="185" y1="48" x2="192" y2="48" stroke="#0284C7" stroke-width="3" stroke-linecap="round"/>
      <rect x="40" y="34" width="12" height="28" rx="2" fill="#99F6E4" opacity="0.6"/>
      <rect x="60" y="36" width="10" height="24" rx="2" fill="#99F6E4" opacity="0.6"/>
      <circle cx="96" cy="48" r="6" fill="white" stroke="#0D9488" stroke-width="1.5"/>
    </svg>

    <svg v-else-if="type === 'hospital'" viewBox="0 0 200 160" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="40" y="30" width="120" height="110" rx="10" fill="#F0FDFA" stroke="#99F6E4" stroke-width="2"/>
      <rect x="70" y="50" width="60" height="30" rx="4" fill="#CCFBF1"/>
      <rect x="75" y="55" width="22" height="20" rx="2" fill="white" stroke="#99F6E4" stroke-width="1"/>
      <rect x="103" y="55" width="22" height="20" rx="2" fill="white" stroke="#99F6E4" stroke-width="1"/>
      <rect x="90" y="90" width="20" height="50" rx="3" fill="#CCFBF1"/>
      <rect x="94" y="94" width="12" height="16" rx="2" fill="white" stroke="#99F6E4" stroke-width="1"/>
      <circle cx="100" cy="36" r="10" fill="#0F766E"/>
      <path d="M96 36h8M100 32v8" stroke="white" stroke-width="2.2" stroke-linecap="round"/>
    </svg>

    <svg v-else-if="type === 'shield'" viewBox="0 0 140 160" fill="none" xmlns="http://www.w3.org/2000/svg">
      <path d="M70 15 L130 40 L130 85 C130 120 70 148 70 148 C70 148 10 120 10 85 L10 40 Z" fill="#F0FDFA"
            stroke="#0F766E" stroke-width="2.5"/>
      <path d="M70 30 L115 48 L115 82 C115 110 70 132 70 132 C70 132 25 110 25 82 L25 48 Z" fill="#CCFBF1"/>
      <path d="M52 82 L65 95 L90 68" stroke="#0F766E" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/>
    </svg>

    <svg v-else-if="type === 'calendar'" viewBox="0 0 140 150" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="15" y="30" width="110" height="105" rx="10" fill="white" stroke="#99F6E4" stroke-width="2"/>
      <rect x="15" y="30" width="110" height="28" rx="10" fill="#F0FDFA"/>
      <rect x="30" y="68" width="14" height="10" rx="2" fill="#CCFBF1"/>
      <rect x="55" y="68" width="14" height="10" rx="2" fill="#CCFBF1"/>
      <rect x="80" y="68" width="14" height="10" rx="2" fill="#E0F2FE"/>
      <rect x="30" y="85" width="14" height="10" rx="2" fill="#0F766E"/>
      <rect x="55" y="85" width="14" height="10" rx="2" fill="#CCFBF1"/>
      <rect x="80" y="85" width="14" height="10" rx="2" fill="#E0F2FE"/>
    </svg>

    <svg v-else-if="type === 'doctor'" viewBox="0 0 140 160" fill="none" xmlns="http://www.w3.org/2000/svg">
      <circle cx="70" cy="45" r="25" fill="#F0FDFA" stroke="#0D9488" stroke-width="2"/>
      <circle cx="62" cy="40" r="3" fill="#0F766E"/>
      <circle cx="78" cy="40" r="3" fill="#0F766E"/>
      <path d="M62 52 Q70 58 78 52" stroke="#0F766E" stroke-width="2" stroke-linecap="round"/>
      <path d="M25 130 Q70 80 115 130" fill="#F0FDFA" stroke="#0D9488" stroke-width="2"/>
    </svg>

    <svg v-else-if="type === 'heartbeat'" viewBox="0 0 200 100" fill="none" xmlns="http://www.w3.org/2000/svg">
      <polyline points="10,50 40,50 55,50 63,20 71,80 79,50 95,50 130,50 145,50 153,20 161,80 169,50 190,50"
                fill="none" stroke="#0F766E" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/>
      <circle cx="40" cy="50" r="3.5" fill="#0D9488"/>
      <circle cx="95" cy="50" r="3.5" fill="#0284C7"/>
      <circle cx="190" cy="50" r="3.5" fill="#0F766E"/>
    </svg>

    <svg v-else-if="type === 'capsule'" viewBox="0 0 120 80" fill="none" xmlns="http://www.w3.org/2000/svg">
      <rect x="10" y="20" width="45" height="40" rx="20" fill="#E0F2FE" stroke="#0284C7" stroke-width="1.8"/>
      <rect x="65" y="20" width="45" height="40" rx="20" fill="#F0FDFA" stroke="#0F766E" stroke-width="1.8"/>
    </svg>

    <svg v-else-if="type === 'search'" viewBox="0 0 140 140" fill="none" xmlns="http://www.w3.org/2000/svg">
      <circle cx="55" cy="55" r="35" fill="none" stroke="#99F6E4" stroke-width="4"/>
      <circle cx="55" cy="55" r="24" fill="#F0FDFA"/>
      <line x1="80" y1="80" x2="116" y2="116" stroke="#0D9488" stroke-width="6" stroke-linecap="round"/>
    </svg>

    <div v-else class="default-placeholder">
      <Syringe :size="28" color="#0F766E" />
    </div>
  </div>
</template>

<script setup>
import {Syringe} from 'lucide-vue-next'

defineProps({
  type: { type: String, default: 'vaccine' },
  size: { type: String, default: 'md' },
  width: { type: String, default: '' },
  height: { type: String, default: '' }
})
</script>

<style scoped>
.medical-illustration-wrap {
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.medical-illustration-wrap svg {
  width: 100%;
  height: 100%;
}

.default-placeholder {
  width: 64px;
  height: 64px;
  border-radius: 16px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  display: flex;
  align-items: center;
  justify-content: center;
}
</style>

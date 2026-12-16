<template>
  <article class="vaccine-card-modern">
    <!-- Top: Category + Technique & Stock Pill -->
    <div class="vaccine-card-header">
      <div class="badge-group">
        <span v-if="vaccine.category" class="vaccine-badge category">{{ vaccine.category }}</span>
        <span v-if="vaccine.technique" class="vaccine-badge technique">{{ vaccine.technique }}</span>
      </div>
      <div class="stock-pill" :class="stockClass">
        <span class="stock-dot" :class="stockClass"></span>
        <span>{{ stockText }} · {{ vaccine.stockQuantity }}剂</span>
      </div>
    </div>

    <!-- Specimen Visual Strip (matches OpenPencil Card/Vaccine) -->
    <router-link :to="`/vaccines/${vaccine.id}`" class="specimen-strip" :class="tintTheme">
      <div class="specimen-info">
        <span class="specimen-eyebrow">预防适应症</span>
        <p class="specimen-disease">{{ vaccine.targetDisease || vaccine.category || '免疫预防接种' }}</p>
        <span v-if="vaccine.scheduleInfo" class="specimen-schedule">{{ truncate(vaccine.scheduleInfo, 26) }}</span>
      </div>
      <div class="specimen-media">
        <img v-if="vaccine.imageUrl" :src="vaccine.imageUrl" :alt="vaccine.name" class="vaccine-image" />
        <div v-else class="specimen-icon-box">
          <ShieldCheck v-if="illustrationType === 'shield'" :size="26" />
          <HeartPulse v-else-if="illustrationType === 'capsule'" :size="26" />
          <Syringe v-else :size="26" />
        </div>
      </div>
    </router-link>

    <!-- Title & Brand -->
    <div class="vaccine-card-body">
      <router-link :to="`/vaccines/${vaccine.id}`" class="vaccine-title-link">
        <h3>{{ vaccine.name || '未知疫苗' }}</h3>
      </router-link>
      <div class="brand">
        {{ [vaccine.brand, vaccine.manufacturer].filter(Boolean).join(' · ') || '正规医疗认证疫苗' }}
      </div>

      <!-- 3-Column Spec Strip -->
      <div class="spec-strip">
        <div class="spec-chip">
          <span class="spec-label"><Pill :size="12" /> 剂量</span>
          <strong class="spec-val">{{ vaccine.dosage || '标准剂量' }}</strong>
        </div>
        <div class="spec-chip">
          <span class="spec-label"><ClipboardList :size="12" /> 剂次</span>
          <strong class="spec-val">{{ vaccine.dosesRequired ? `共 ${vaccine.dosesRequired} 剂` : '按需接种' }}</strong>
        </div>
        <div class="spec-chip">
          <span class="spec-label"><Users :size="12" /> 适用</span>
          <strong class="spec-val">{{ vaccine.ageRange || '全年龄段' }}</strong>
        </div>
      </div>
    </div>

    <!-- Footer: Price & Dual Action -->
    <div class="vaccine-card-footer">
      <div class="price-block">
        <span class="price-label">参考费用</span>
        <span class="price-value" :class="{ free: isFree }">
          {{ isFree ? '免费' : `¥${Number(vaccine.price).toFixed(0)}` }}
        </span>
      </div>
      <div class="card-actions">
        <router-link :to="`/vaccines/${vaccine.id}`" class="btn btn-outline btn-small">
          详情
        </router-link>
        <button
          :disabled="!canBook"
          class="btn btn-small"
          @click="$emit('book', vaccine)"
        >
          <span>{{ canBook ? '立即预约' : '已缺货' }}</span>
          <ArrowRight v-if="canBook" :size="14" />
        </button>
      </div>
    </div>
  </article>
</template>

<script setup>
import {computed} from 'vue'
import {ArrowRight, ClipboardList, HeartPulse, Pill, ShieldCheck, Syringe, Users} from 'lucide-vue-next'

const props = defineProps({
  vaccine: { type: Object, required: true },
  staggerIndex: { type: Number, default: 0 }
})

defineEmits(['book'])

const canBook = computed(() => props.vaccine.stockQuantity > 0 && props.vaccine.available !== false)
const isFree = computed(() => props.vaccine.price == null || Number(props.vaccine.price) === 0)

const stockClass = computed(() =>
  props.vaccine.stockQuantity > 50 ? 'in-stock' : props.vaccine.stockQuantity > 0 ? 'low-stock' : 'out-of-stock'
)

const stockText = computed(() =>
  props.vaccine.stockQuantity > 50 ? '库存充足' : props.vaccine.stockQuantity > 0 ? '库存紧张' : '已缺货'
)

const illustrationType = computed(() => {
  const cat = (props.vaccine.category || '').toLowerCase()
  const name = (props.vaccine.name || '').toLowerCase()
  if (cat.includes('流感') || name.includes('流感')) return 'capsule'
  if (cat.includes('hpv') || name.includes('hpv')) return 'shield'
  return 'syringe'
})

const tintTheme = computed(() => {
  if (!canBook.value) return 'tint-muted'
  const cat = (props.vaccine.category || '').toLowerCase()
  if (cat.includes('hpv')) return 'tint-sky'
  if (cat.includes('带状疱疹')) return 'tint-amber'
  if (cat.includes('儿童') || cat.includes('卡介')) return 'tint-green'
  return 'tint-teal'
})

function truncate(text, len) {
  if (!text) return ''
  return text.length > len ? text.substring(0, len) + '...' : text
}
</script>

<style scoped>
.vaccine-card-modern {
  position: relative;
  overflow: hidden;
  background: var(--bg-card);
  border-radius: var(--border-radius-lg);
  border: 1px solid var(--border-color);
  box-shadow: var(--box-shadow);
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  transition: var(--transition);
}

.vaccine-card-modern::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
  transform: scaleX(0);
  transform-origin: left;
  transition: transform 0.28s cubic-bezier(0.22, 1, 0.36, 1);
}

.vaccine-card-modern:hover {
  transform: translateY(-5px);
  box-shadow: var(--box-shadow-hover);
  border-color: #99F6E4;
}

.vaccine-card-modern:hover::before {
  transform: scaleX(1);
}

.vaccine-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.badge-group {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;
}

.stock-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
  white-space: nowrap;
  flex-shrink: 0;
}

.stock-pill.in-stock { background: var(--success-soft); color: var(--success-color); }
.stock-pill.low-stock { background: var(--warning-soft); color: var(--warning-color); }
.stock-pill.out-of-stock { background: var(--danger-soft); color: var(--danger-color); }

.stock-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

.stock-dot.in-stock {
  background: var(--success-color);
  box-shadow: 0 0 0 3px rgba(22, 163, 74, 0.16);
}
.stock-dot.low-stock { background: var(--warning-color); }
.stock-dot.out-of-stock { background: var(--danger-color); }

.specimen-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 16px;
  border-radius: var(--border-radius);
  text-decoration: none;
  min-height: 102px;
  border: 1px solid transparent;
  transition: var(--transition);
}

.specimen-strip.tint-teal { background: linear-gradient(135deg, #F0FDFA 0%, #CCFBF1 100%); border-color: #99F6E4; color: #0F766E; }
.specimen-strip.tint-sky { background: linear-gradient(135deg, #F0F9FF 0%, #E0F2FE 100%); border-color: #BAE6FD; color: #0284C7; }
.specimen-strip.tint-amber { background: linear-gradient(135deg, #FFFBEB 0%, #FEF3C7 100%); border-color: #FDE68A; color: #B45309; }
.specimen-strip.tint-green { background: linear-gradient(135deg, #F0FDF4 0%, #DCFCE7 100%); border-color: #BBF7D0; color: #15803D; }
.specimen-strip.tint-muted { background: #F1F5F9; border-color: #E2E8F0; color: #64748B; }

.specimen-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.specimen-eyebrow {
  font-size: 0.72rem;
  font-weight: 600;
}

.specimen-disease {
  font-size: 0.85rem;
  font-weight: 600;
  color: var(--dark-color);
  margin: 0;
  line-height: 1.4;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.specimen-schedule {
  font-size: 0.74rem;
  color: var(--gray-color);
}

.specimen-media {
  flex-shrink: 0;
}

.specimen-icon-box {
  width: 54px;
  height: 54px;
  border-radius: 14px;
  background: #FFFFFF;
  border: 1px solid rgba(15, 23, 42, 0.06);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.25s cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.25s ease;
}

.vaccine-image {
  width: 64px;
  height: 64px;
  border-radius: 12px;
  object-fit: cover;
  border: 1px solid #FFFFFF;
  background: #FFFFFF;
  transition: transform 0.25s cubic-bezier(0.22, 1, 0.36, 1);
}

.vaccine-card-modern:hover .specimen-icon-box {
  transform: scale(1.08) rotate(-3deg);
  box-shadow: 0 6px 14px rgba(15, 118, 110, 0.14);
}

.vaccine-card-modern:hover .vaccine-image {
  transform: scale(1.06);
}

.vaccine-card-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: 1;
}

.vaccine-title-link {
  text-decoration: none;
  color: inherit;
}

.vaccine-title-link:hover h3 {
  color: var(--primary-color);
}

.vaccine-card-body h3 {
  font-size: 1rem;
  font-weight: 700;
  color: var(--dark-color);
  line-height: 1.4;
  margin: 0;
  transition: color 0.15s ease;
}

.brand {
  font-size: 0.78rem;
  color: var(--gray-light);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.spec-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.spec-chip {
  background: var(--bg-page);
  border-radius: var(--border-radius-sm);
  padding: 7px 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  transition: background 0.2s ease;
}

.vaccine-card-modern:hover .spec-chip {
  background: var(--primary-soft);
}

.spec-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 0.72rem;
  color: var(--gray-light);
}

.spec-val {
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--dark-color);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vaccine-card-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
}

.price-block {
  display: flex;
  flex-direction: column;
}

.price-label {
  font-size: 0.7rem;
  color: var(--gray-light);
}

.price-value {
  font-size: 1.25rem;
  font-weight: 800;
  color: var(--dark-color);
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}

.price-value.free {
  color: var(--success-color);
}

.card-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>

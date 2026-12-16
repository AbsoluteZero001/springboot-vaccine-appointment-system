<template>
  <div :class="['modal-overlay', { active: visible }]" @click.self="closeModal">
    <div class="modal-enhanced">
      <div class="modal-header">
        <div class="modal-header-left">
          <span class="modal-header-icon"><Calendar :size="17" /></span>
          <h3>在线预约接种</h3>
        </div>
        <button class="modal-close" type="button" @click="closeModal" title="关闭">
          <X :size="16" />
        </button>
      </div>

      <div class="modal-body">
        <!-- Selected Vaccine Summary Bar -->
        <div class="vaccine-summary-strip">
          <div class="summary-main">
            <strong>{{ vaccine?.name }}</strong>
            <span>{{ [vaccine?.brand, vaccine?.dosage, vaccine?.dosesRequired ? `共 ${vaccine.dosesRequired} 剂` : ''].filter(Boolean).join(' · ') }}</span>
          </div>
          <div class="summary-price" :class="{ free: isFree }">
            {{ isFree ? '免费' : `¥${Number(vaccine.price).toFixed(0)}` }}
          </div>
        </div>

        <div v-if="vaccine?.scheduleInfo" class="schedule-notice">
          <Clock :size="16" class="notice-icon" />
          <span>{{ vaccine.scheduleInfo }}</span>
        </div>

        <form @submit.prevent="submitBooking">
          <!-- Step 1: Recipient Selector Cards -->
          <div class="step-block">
            <label class="step-label">1. 选择接种对象</label>
            <div class="recipient-grid">
              <button
                type="button"
                :class="['recipient-card', { active: selectedFamilyMemberId === null }]"
                @click="selectedFamilyMemberId = null"
              >
                <strong>本人 ({{ selfName }})</strong>
                <span>{{ maskedSelfId }}</span>
              </button>
              <button
                v-for="m in familyMembers"
                :key="m.id"
                type="button"
                :class="['recipient-card', { active: selectedFamilyMemberId === m.id }]"
                @click="selectedFamilyMemberId = m.id"
              >
                <strong>{{ m.name }}（{{ m.relationship || '家属' }}）</strong>
                <span>{{ maskId(m.idCard) }}</span>
              </button>
            </div>
          </div>

          <!-- Step 2: Quick Date Strip + Full Date Picker -->
          <div class="step-block">
            <div class="step-header-row">
              <label class="step-label" style="margin-bottom:0;">2. 选择预约日期</label>
              <label class="custom-date-trigger">
                <span>其他日期</span>
                <input
                  v-model="selectedDate"
                  :min="today"
                  type="date"
                  class="hidden-date-input"
                  @change="updateTimeSlots"
                />
              </label>
            </div>
            <div class="date-strip">
              <button
                v-for="d in quickDates"
                :key="d.value"
                type="button"
                :disabled="d.isSunday"
                :class="['date-chip', { active: selectedDate === d.value, disabled: d.isSunday }]"
                @click="selectQuickDate(d.value)"
              >
                <span class="date-weekday">{{ d.weekday }}</span>
                <strong class="date-short">{{ d.short }}</strong>
              </button>
            </div>
          </div>

          <!-- Step 3: Interactive Time Slot Grid -->
          <div class="step-block">
            <label class="step-label">3. 选择接种时段</label>
            <div v-if="!selectedDate" class="slots-empty">请先在上方选择预约日期</div>
            <div v-else-if="isSelectedSunday" class="slots-empty sunday">周日门诊休息，请选择周一至周六的日期</div>
            <div v-else class="slots-grid">
              <button
                v-for="slot in timeSlots"
                :key="slot.value"
                type="button"
                :disabled="!slot.value"
                :class="['slot-chip', { active: selectedTime === slot.value }]"
                @click="selectedTime = slot.value"
              >
                {{ slot.text }}
              </button>
            </div>
          </div>

          <div v-if="selectedDate && selectedTime" class="booking-confirm-info">
            <CheckCircle2 :size="16" class="confirm-icon" />
            <span>已选：{{ recipientLabel }} · {{ selectedDate }} {{ selectedTime }}</span>
          </div>

          <button class="btn submit-booking-btn" type="submit" :disabled="!selectedDate || !selectedTime">
            <span>{{ !selectedDate || !selectedTime ? '请先选择日期与时段' : '确认预约并锁定号源' }}</span>
            <ArrowRight v-if="selectedDate && selectedTime" :size="16" />
          </button>
        </form>
      </div>
    </div>
  </div>
</template>

<script setup>
import {computed, ref, watch} from 'vue'
import {ArrowRight, Calendar, CheckCircle2, Clock, X} from 'lucide-vue-next'
import {useAuthStore} from '@/stores/auth'

const props = defineProps({
  visible: { type: Boolean, required: true },
  vaccine: { type: Object, default: null },
  familyMembers: { type: Array, default: () => [] }
})

const emit = defineEmits(['close', 'booked'])
const auth = useAuthStore()

const today = new Date().toISOString().split('T')[0]
const selectedDate = ref('')
const selectedTime = ref('')
const selectedFamilyMemberId = ref(null)
const timeSlots = ref([])

const isFree = computed(() => props.vaccine?.price == null || Number(props.vaccine.price) === 0)
const selfName = computed(() => auth.currentUser?.realName || auth.currentUser?.nickname || auth.currentUser?.username || '本人')
const maskedSelfId = computed(() => maskId(auth.currentUser?.idCard))
const isSelectedSunday = computed(() => {
  if (!selectedDate.value) return false
  return new Date(selectedDate.value).getDay() === 0
})

const recipientLabel = computed(() => {
  if (selectedFamilyMemberId.value === null) return `本人 (${selfName.value})`
  const found = props.familyMembers.find(m => m.id === selectedFamilyMemberId.value)
  return found ? `${found.name}（${found.relationship || '家属'}）` : '家属'
})

const quickDates = computed(() => {
  const days = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  const list = []
  for (let offset = 1; offset <= 4; offset++) {
    const dt = new Date()
    dt.setDate(dt.getDate() + offset)
    const iso = dt.toISOString().split('T')[0]
    const dayIdx = dt.getDay()
    list.push({
      value: iso,
      weekday: dayIdx === 6 ? '周六(上午)' : days[dayIdx],
      short: iso.slice(5),
      isSunday: dayIdx === 0
    })
  }
  return list
})

function maskId(c) {
  if (!c || c.length < 8) return '已实名建档'
  return c.substring(0, 3) + '***********' + c.substring(c.length - 4)
}

function selectQuickDate(iso) {
  selectedDate.value = iso
  updateTimeSlots()
}

function closeModal() {
  selectedDate.value = ''
  selectedTime.value = ''
  selectedFamilyMemberId.value = null
  timeSlots.value = []
  emit('close')
}

function updateTimeSlots() {
  selectedTime.value = ''
  const dateVal = selectedDate.value
  if (!dateVal) {
    timeSlots.value = []
    return
  }

  const date = new Date(dateVal)
  const day = date.getDay()

  if (day === 0) {
    timeSlots.value = []
  } else if (day === 6) {
    timeSlots.value = [
      { text: '08:00 - 08:30', value: '08:00' },
      { text: '08:30 - 09:00', value: '08:30' },
      { text: '09:00 - 09:30', value: '09:00' },
      { text: '09:30 - 10:00', value: '09:30' },
      { text: '10:00 - 10:30', value: '10:00' },
      { text: '10:30 - 11:00', value: '10:30' },
      { text: '11:00 - 11:30', value: '11:00' }
    ]
  } else {
    timeSlots.value = [
      { text: '08:00 - 08:30', value: '08:00' },
      { text: '08:30 - 09:00', value: '08:30' },
      { text: '09:00 - 09:30', value: '09:00' },
      { text: '09:30 - 10:00', value: '09:30' },
      { text: '10:00 - 10:30', value: '10:00' },
      { text: '10:30 - 11:00', value: '10:30' },
      { text: '11:00 - 11:30', value: '11:00' },
      { text: '14:00 - 14:30', value: '14:00' },
      { text: '14:30 - 15:00', value: '14:30' },
      { text: '15:00 - 15:30', value: '15:00' },
      { text: '15:30 - 16:00', value: '15:30' },
      { text: '16:00 - 16:30', value: '16:00' }
    ]
  }
}

watch(
  () => props.visible,
  (open) => {
    if (open && !selectedDate.value) {
      const firstOpen = quickDates.value.find(d => !d.isSunday)
      if (firstOpen) {
        selectedDate.value = firstOpen.value
        updateTimeSlots()
      }
    }
  }
)

function submitBooking() {
  if (!selectedDate.value || !selectedTime.value) return
  const date = new Date(selectedDate.value)
  if (date.getDay() === 0) return

  const appointmentTime = selectedDate.value + 'T' + selectedTime.value + ':00'
  emit('booked', appointmentTime, selectedFamilyMemberId.value)
}
</script>

<style scoped>
.vaccine-summary-strip {
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius);
  padding: 14px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.summary-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.summary-main strong {
  font-size: 0.94rem;
  font-weight: 700;
  color: var(--dark-color);
}

.summary-main span {
  font-size: 0.78rem;
  color: var(--primary-dark);
}

.summary-price {
  font-size: 1.2rem;
  font-weight: 800;
  color: var(--primary-color);
  flex-shrink: 0;
}

.summary-price.free {
  color: var(--success-color);
}

.schedule-notice {
  background: var(--warning-soft);
  border: 1px solid #FDE68A;
  border-radius: var(--border-radius-sm);
  padding: 10px 12px;
  margin-bottom: 16px;
  display: flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 0.8rem;
  color: #92400E;
}

.notice-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.step-block {
  margin-bottom: 16px;
}

.step-label {
  display: block;
  font-size: 0.84rem;
  font-weight: 700;
  color: var(--dark-color);
  margin-bottom: 8px;
}

.step-header-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.custom-date-trigger {
  position: relative;
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--primary-color);
  cursor: pointer;
}

.hidden-date-input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}

.recipient-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.recipient-card {
  text-align: left;
  padding: 10px 12px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-family: inherit;
  transition: var(--transition-fast);
}

.recipient-card strong {
  font-size: 0.84rem;
  color: var(--dark-color);
}

.recipient-card span {
  font-size: 0.72rem;
  color: var(--gray-light);
}

.recipient-card.active {
  background: var(--primary-soft);
  border-color: var(--primary-color);
  box-shadow: inset 0 0 0 1px var(--primary-color);
}

.recipient-card.active strong,
.recipient-card.active span {
  color: var(--primary-dark);
}

.date-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.date-chip {
  padding: 9px 6px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  cursor: pointer;
  font-family: inherit;
  transition: var(--transition-fast);
}

.date-weekday {
  font-size: 0.72rem;
  color: var(--gray-light);
}

.date-short {
  font-size: 0.84rem;
  color: var(--dark-color);
}

.date-chip.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
}

.date-chip.active .date-weekday,
.date-chip.active .date-short {
  color: #FFFFFF;
}

.date-chip.disabled {
  background: var(--bg-subtle);
  cursor: not-allowed;
  opacity: 0.65;
}

.slots-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.slot-chip {
  padding: 8px 6px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--ink-secondary);
  font-size: 0.76rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: var(--transition-fast);
}

.slot-chip:hover:not(:disabled) {
  border-color: var(--primary-tint);
  color: var(--primary-color);
}

.slot-chip.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  font-weight: 600;
}

.slots-empty {
  padding: 18px;
  text-align: center;
  border-radius: var(--border-radius-sm);
  background: var(--bg-page);
  color: var(--gray-light);
  font-size: 0.82rem;
}

.slots-empty.sunday {
  background: var(--warning-soft);
  color: #92400E;
}

.booking-confirm-info {
  background: var(--success-soft);
  border: 1px solid #BBF7D0;
  border-radius: var(--border-radius-sm);
  padding: 10px 12px;
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--success-color);
  margin-bottom: 14px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.submit-booking-btn {
  width: 100%;
  height: 44px;
}

@media (max-width: 520px) {
  .recipient-grid {
    grid-template-columns: 1fr;
  }

  .slots-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

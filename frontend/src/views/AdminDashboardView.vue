<template>
  <AdminLayout title="预约审核工作台" :pending-badge="counts[0]">
    <template #actions>
      <div class="topbar-search">
        <Search :size="15" class="search-icon" />
        <input
          v-model.trim="searchKeyword"
          type="text"
          class="topbar-search-input"
          placeholder="搜索姓名、手机号或疫苗名称..."
        />
        <button
          v-if="searchKeyword"
          type="button"
          class="search-clear"
          aria-label="清空搜索"
          @click="searchKeyword = ''"
        >
          <X :size="14" />
        </button>
      </div>
      <button type="button" class="btn btn-outline btn-sm" @click="refreshAll">
        刷新数据
      </button>
    </template>

    <LoadingOverlay :message="loadingMsg" />
    <ModalMessage ref="modalRef" />

    <!-- KPI Overview -->
    <section class="kpi-grid">
      <div class="kpi-card kpi-teal" @click="switchTab(0)">
        <div class="kpi-top">
          <span class="kpi-label">待核验 / 已预约</span>
          <span class="kpi-icon"><Clock :size="18" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ counts[0] }}</div>
        <div class="kpi-sub">等待门诊现场核销接种</div>
      </div>

      <div class="kpi-card kpi-amber" @click="switchTab(2)">
        <div class="kpi-top">
          <span class="kpi-label">未到场待补录</span>
          <span class="kpi-icon"><AlertTriangle :size="18" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ counts[2] }}</div>
        <div class="kpi-sub">逾期未核销，可补录或取消</div>
      </div>

      <div class="kpi-card kpi-green" @click="switchTab(1)">
        <div class="kpi-top">
          <span class="kpi-label">累计已完成接种</span>
          <span class="kpi-icon"><CheckCircle2 :size="18" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ counts[1] }}</div>
        <div class="kpi-sub">已归档生成接种电子凭证</div>
      </div>

      <div class="kpi-card kpi-slate" @click="switchTab(3)">
        <div class="kpi-top">
          <span class="kpi-label">已取消订单</span>
          <span class="kpi-icon"><XCircle :size="18" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ counts[3] }}</div>
        <div class="kpi-sub">用户或管理员取消的预约</div>
      </div>
    </section>

    <!-- Appointment Review Workspace -->
    <section class="panel-card">
      <div class="panel-header">
        <div class="tab-bar" role="tablist">
          <button
            v-for="tab in tabs"
            :key="tab.status"
            type="button"
            role="tab"
            :aria-selected="activeStatus === tab.status"
            :class="['status-tab', { active: activeStatus === tab.status }]"
            @click="switchTab(tab.status)"
          >
            <span>{{ tab.label }}</span>
            <span class="tab-count tabular-nums">{{ counts[tab.status] || 0 }}</span>
          </button>
        </div>

        <div class="panel-meta">
          共显示 <strong>{{ filteredAppointments.length }}</strong> 条记录
        </div>
      </div>

      <div v-if="filteredAppointments.length === 0" class="empty-state">
        <ClipboardList :size="36" class="empty-icon" />
        <p class="empty-title">当前分类暂无匹配预约记录</p>
        <p class="empty-desc">
          {{ searchKeyword ? '请尝试更换关键词或清空搜索条件。' : '切换到其他预约状态标签即可查看对应订单。' }}
        </p>
      </div>

      <div v-else class="review-list">
        <article
          v-for="a in filteredAppointments"
          :key="a.id"
          class="review-row"
        >
          <!-- Column 1: Recipient -->
          <div class="col-recipient">
            <div class="recipient-head">
              <span class="recipient-name">
                {{ a.familyMember ? a.familyMember.name : (a.user?.realName || a.user?.nickname || a.user?.username || '—') }}
              </span>
              <span v-if="a.familyMember" class="pill pill-info">家属</span>
              <span v-else class="pill pill-neutral">本人</span>
              <span class="order-id tabular-nums">#{{ a.id }}</span>
            </div>
            <div class="recipient-meta">
              <span>{{ genderLabel(a.familyMember?.gender || a.user?.gender) }}</span>
              <span>·</span>
              <span class="tabular-nums">{{ maskIdCard(a.familyMember?.idCard || a.user?.idCard) }}</span>
              <span>·</span>
              <span class="tabular-nums">{{ a.user?.phone || '未绑定手机' }}</span>
            </div>
            <div v-if="a.familyMember" class="guardian-note">
              下单账号：{{ a.user?.realName || a.user?.nickname || a.user?.username || '—' }}
              <span v-if="a.familyMember.relationship">（{{ a.familyMember.relationship }}）</span>
            </div>
          </div>

          <!-- Column 2: Vaccine & Payment -->
          <div class="col-vaccine">
            <div class="vaccine-title">{{ a.vaccine?.name || '未知疫苗' }}</div>
            <div class="vaccine-spec">
              <span>{{ specText(a.vaccine) }}</span>
              <span>·</span>
              <span class="price-text tabular-nums">¥{{ Number(a.vaccine?.price || 0).toFixed(2) }}</span>
              <span :class="['pill', a.paymentStatus === 1 ? 'pill-success' : 'pill-warning']">
                {{ a.paymentStatus === 1 ? '已支付' : '未支付' }}
              </span>
            </div>
          </div>

          <!-- Column 3: Schedule & Status -->
          <div class="col-schedule">
            <div class="schedule-time tabular-nums">
              <Calendar :size="14" />
              <span>{{ formatDate(a.appointmentTime) }}</span>
            </div>
            <div class="schedule-status">
              <span :class="['status-pill', statusClass(a.status)]">
                {{ statusLabel(a.status) }}
              </span>
              <span v-if="a.remark" class="remark-text" :title="a.remark">
                备注：{{ a.remark }}
              </span>
            </div>
          </div>

          <!-- Column 4: Actions -->
          <div class="col-actions">
            <template v-if="a.status === 0">
              <button type="button" class="btn btn-sm" @click="openActionModal('complete', a)">
                <Check :size="14" /> 确认接种
              </button>
              <button type="button" class="btn btn-danger-outline btn-sm" @click="openActionModal('cancel', a)">
                取消
              </button>
            </template>
            <template v-else-if="a.status === 2">
              <button type="button" class="btn btn-sm" @click="openActionModal('late', a)">
                <FileText :size="14" /> 补录接种
              </button>
              <button type="button" class="btn btn-danger-outline btn-sm" @click="openActionModal('cancel', a)">
                取消
              </button>
            </template>
            <template v-else>
              <span class="archived-label">已归档</span>
            </template>
          </div>
        </article>
      </div>
    </section>

    <!-- Completed Vaccination Records Archive -->
    <section class="panel-card archive-panel">
      <div class="panel-header">
        <div class="archive-title-group">
          <h2>已完成接种档案</h2>
          <span class="archive-count tabular-nums">共 {{ records.length }} 条</span>
        </div>
        <span class="panel-sub-note">来自已完成核销与补录生成的真实接种记录</span>
      </div>

      <div v-if="records.length === 0" class="empty-state compact">
        <p class="empty-desc">暂无已完成接种记录。</p>
      </div>

      <div v-else class="table-scroll">
        <table class="clinical-table">
          <thead>
            <tr>
              <th>记录编号</th>
              <th>受种人</th>
              <th>接种疫苗</th>
              <th>剂次规格</th>
              <th>接种/核销时间</th>
              <th>备注信息</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in records.slice(0, 20)" :key="r.id">
              <td class="tabular-nums muted-cell">#{{ r.id }}</td>
              <td>
                <div class="cell-strong">
                  {{ r.familyMember ? r.familyMember.name : (r.user?.realName || r.user?.nickname || r.user?.username || '—') }}
                </div>
                <div class="cell-sub tabular-nums">{{ r.user?.phone || '' }}</div>
              </td>
              <td class="cell-strong">{{ r.vaccine?.name || r.appointment?.vaccine?.name || '—' }}</td>
              <td>{{ specText(r.vaccine || r.appointment?.vaccine) }}</td>
              <td class="tabular-nums">{{ formatDate(r.vaccinationTime || r.vaccinatedAt || r.createdAt) }}</td>
              <td class="remark-cell">{{ r.notes || r.remark || '常规接种完成' }}</td>
              <td>
                <span class="status-pill status-completed">已完成</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Inline Action Confirm / Late-Record Notes Modal -->
    <Teleport to="body">
      <div v-if="actionDialog.visible" class="dialog-overlay" @click.self="closeActionModal">
        <div class="dialog-card">
          <div class="dialog-head">
            <h3>{{ dialogTitle }}</h3>
            <button type="button" class="dialog-close" aria-label="关闭" @click="closeActionModal">
              <X :size="18" />
            </button>
          </div>

          <div class="dialog-body">
            <p class="dialog-summary">{{ dialogDescription }}</p>
            <div v-if="actionDialog.target" class="dialog-target-box">
              <div><strong>受种人：</strong>{{ recipientName(actionDialog.target) }}</div>
              <div><strong>疫苗：</strong>{{ actionDialog.target.vaccine?.name || '—' }}</div>
              <div><strong>预约时间：</strong>{{ formatDate(actionDialog.target.appointmentTime) }}</div>
            </div>

            <div v-if="actionDialog.mode === 'late'" class="form-group dialog-notes">
              <label for="lateNotesInput">补录备注（可选）</label>
              <textarea
                id="lateNotesInput"
                v-model="actionDialog.notes"
                class="form-control"
                rows="3"
                placeholder="例如：受种人于当日下午现场补种第一剂，体征正常..."
              ></textarea>
            </div>
          </div>

          <div class="dialog-foot">
            <button type="button" class="btn btn-outline btn-sm" @click="closeActionModal">取消</button>
            <button
              type="button"
              :class="['btn btn-sm', actionDialog.mode === 'cancel' ? 'btn-danger' : '']"
              :disabled="submitting"
              @click="executeAction"
            >
              {{ submitting ? '处理中...' : dialogConfirmLabel }}
            </button>
          </div>
        </div>
      </div>
    </Teleport>
  </AdminLayout>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {
  AlertTriangle,
  Calendar,
  Check,
  CheckCircle2,
  ClipboardList,
  Clock,
  FileText,
  Search,
  X,
  XCircle
} from 'lucide-vue-next'
import AdminLayout from '@/components/AdminLayout.vue'
import LoadingOverlay from '@/components/LoadingOverlay.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import api from '@/services/api'

const tabs = [
  {status: 0, label: '已预约'},
  {status: 2, label: '未到场'},
  {status: 1, label: '已完成'},
  {status: 3, label: '已取消'}
]

const activeStatus = ref(0)
const counts = ref({0: 0, 1: 0, 2: 0, 3: 0})
const appointments = ref([])
const records = ref([])
const searchKeyword = ref('')
const loadingMsg = ref('正在加载门诊审核数据...')
const submitting = ref(false)
const modalRef = ref(null)

const actionDialog = reactive({
  visible: false,
  mode: 'complete',
  target: null,
  notes: ''
})

const filteredAppointments = computed(() => {
  const kw = searchKeyword.value.toLowerCase()
  if (!kw) return appointments.value
  return appointments.value.filter((a) => {
    const name = recipientName(a).toLowerCase()
    const phone = (a.user?.phone || '').toLowerCase()
    const vaccine = (a.vaccine?.name || '').toLowerCase()
    const idStr = String(a.id || '')
    return name.includes(kw) || phone.includes(kw) || vaccine.includes(kw) || idStr.includes(kw)
  })
})

const dialogTitle = computed(() => {
  if (actionDialog.mode === 'complete') return '确认完成现场接种'
  if (actionDialog.mode === 'late') return '补录未到场接种记录'
  return '确认取消该预约订单'
})

const dialogDescription = computed(() => {
  if (actionDialog.mode === 'complete') {
    return '核验受种人身份并完成接种后，系统将自动生成正式电子接种记录与凭证。'
  }
  if (actionDialog.mode === 'late') {
    return '为未在原定窗口核销的预约补录线下接种记录，并标记订单为已完成。'
  }
  return '取消后该预约将释放对应时段名额且无法恢复，请确认是否继续。'
})

const dialogConfirmLabel = computed(() => {
  if (actionDialog.mode === 'complete') return '确认已完成接种'
  if (actionDialog.mode === 'late') return '提交补录记录'
  return '确认取消预约'
})

function recipientName(a) {
  return a?.familyMember?.name || a?.user?.realName || a?.user?.nickname || a?.user?.username || '—'
}

function maskIdCard(id) {
  if (!id) return '未登记证件'
  const str = String(id).trim()
  if (str.length >= 10) {
    return `${str.slice(0, 6)}********${str.slice(-4)}`
  }
  return `${str.slice(0, 2)}****`
}

function genderLabel(g) {
  if (!g) return '—'
  const val = String(g).toUpperCase()
  if (val === 'M' || val === 'MALE' || val === '1' || val === '男') return '男'
  if (val === 'F' || val === 'FEMALE' || val === '2' || val === '女') return '女'
  return '—'
}

function specText(v) {
  if (!v) return '标准规格'
  const parts = []
  if (v.dosage) parts.push(v.dosage)
  if (v.dosesRequired) parts.push(`${v.dosesRequired}剂`)
  return parts.length ? parts.join(' / ') : '标准规格'
}

function formatDate(dt) {
  if (!dt) return '—'
  const d = new Date(dt)
  if (Number.isNaN(d.getTime())) return String(dt)
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${y}-${m}-${day} ${hh}:${mm}`
}

function statusLabel(s) {
  const map = {0: '已预约', 1: '已完成', 2: '未到场', 3: '已取消'}
  return map[s] ?? '未知状态'
}

function statusClass(s) {
  if (s === 0) return 'status-booked'
  if (s === 1) return 'status-completed'
  if (s === 2) return 'status-noshow'
  return 'status-cancelled'
}

async function loadStats() {
  try {
    const response = await api.get('/appointments')
    const data = Array.isArray(response.data) ? response.data : []
    const c = {0: 0, 1: 0, 2: 0, 3: 0}
    data.forEach((a) => {
      c[a.status] = (c[a.status] || 0) + 1
    })
    counts.value = c
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '统计计数加载失败', 'error')
  }
}

async function loadAppointments(status) {
  try {
    const response = await api.get(`/appointments/status/${status}`)
    appointments.value = Array.isArray(response.data) ? response.data : []
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '预约列表加载失败', 'error')
  }
}

async function loadRecords() {
  try {
    const response = await api.get('/vaccination-records/status/1')
    records.value = Array.isArray(response.data) ? response.data : []
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '接种档案加载失败', 'error')
  }
}

async function switchTab(status) {
  activeStatus.value = status
  await loadAppointments(status)
}

async function refreshAll() {
  await Promise.all([loadStats(), loadAppointments(activeStatus.value), loadRecords()])
}

function openActionModal(mode, target) {
  actionDialog.mode = mode
  actionDialog.target = target
  actionDialog.notes = ''
  actionDialog.visible = true
}

function closeActionModal() {
  actionDialog.visible = false
  actionDialog.target = null
  actionDialog.notes = ''
}

async function executeAction() {
  if (!actionDialog.target || submitting.value) return
  const id = actionDialog.target.id
  submitting.value = true
  try {
    if (actionDialog.mode === 'complete') {
      await completeAppt(id)
    } else if (actionDialog.mode === 'late') {
      await createLateRecord(id, actionDialog.notes)
    } else if (actionDialog.mode === 'cancel') {
      await cancelAppt(id)
    }
    closeActionModal()
  } finally {
    submitting.value = false
  }
}

async function completeAppt(id) {
  try {
    await api.post(`/appointments/${id}/complete`)
    modalRef.value?.showModal('已确认接种完成并生成接种记录', 'success')
    await refreshAll()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '核销操作失败', 'error')
  }
}

async function createLateRecord(id, notes) {
  try {
    await api.post(`/appointments/${id}/late-record`, {notes: notes || ''})
    modalRef.value?.showModal('补录接种记录成功', 'success')
    await refreshAll()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '补录操作失败', 'error')
  }
}

async function cancelAppt(id) {
  try {
    await api.post(`/appointments/${id}/cancel/admin`)
    modalRef.value?.showModal('预约已取消', 'success')
    await refreshAll()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '取消操作失败', 'error')
  }
}

onMounted(() => {
  refreshAll()
})
</script>

<style scoped>
.topbar-search {
  position: relative;
  display: flex;
  align-items: center;
  width: 280px;
}

.search-icon {
  position: absolute;
  left: 11px;
  color: var(--text-muted);
  pointer-events: none;
}

.topbar-search-input {
  width: 100%;
  height: 36px;
  padding: 0 30px 0 33px;
  border: 1px solid var(--border-color);
  border-radius: 8px;
  background: var(--bg-page);
  color: var(--text-main);
  font-size: 0.875rem;
  transition: border-color 0.15s ease, background 0.15s ease;
}

.topbar-search-input:focus {
  outline: none;
  background: var(--bg-card);
  border-color: var(--primary-color);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

.search-clear {
  position: absolute;
  right: 8px;
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  padding: 2px;
}

/* KPI Strip */
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 20px;
}

.kpi-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-top: 3px solid transparent;
  border-radius: 12px;
  padding: 18px 20px;
  cursor: pointer;
  transition: var(--transition);
}

.kpi-teal { border-top-color: var(--primary-color); }
.kpi-amber { border-top-color: var(--warning-color); }
.kpi-green { border-top-color: var(--success-color); }
.kpi-slate { border-top-color: #94A3B8; }

.kpi-card:hover {
  border-color: var(--primary-tint);
  border-top-color: var(--primary-color);
  box-shadow: var(--box-shadow-hover);
  transform: translateY(-4px);
}

.kpi-icon {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.2s ease;
}

.kpi-card:hover .kpi-icon {
  transform: scale(1.08);
}

.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.kpi-label {
  font-size: 0.85rem;
  font-weight: 600;
  color: var(--text-sub);
}

.kpi-teal .kpi-icon {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.kpi-amber .kpi-icon {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.kpi-green .kpi-icon {
  background: var(--success-soft);
  color: var(--success-color);
}

.kpi-slate .kpi-icon {
  background: var(--bg-subtle);
  color: var(--text-sub);
}

.kpi-value {
  font-size: 1.85rem;
  font-weight: 800;
  color: var(--text-main);
  line-height: 1.15;
}

.kpi-sub {
  margin-top: 6px;
  font-size: 0.78rem;
  color: var(--text-muted);
}

/* Main Panel */
.panel-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  overflow: hidden;
  margin-bottom: 24px;
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 14px 20px;
  border-bottom: 1px solid var(--border-color);
  background: var(--bg-page);
}

.tab-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.status-tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 7px 14px;
  border-radius: 8px;
  border: 1px solid var(--border-color);
  background: var(--bg-card);
  color: var(--text-sub);
  font-size: 0.875rem;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.15s ease;
}

.status-tab:hover {
  border-color: var(--primary-color);
  color: var(--primary-color);
}

.status-tab.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #ffffff;
}

.tab-count {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 0.75rem;
  background: var(--bg-subtle);
  color: var(--text-sub);
}

.status-tab.active .tab-count {
  background: rgba(255, 255, 255, 0.22);
  color: #ffffff;
}

.panel-meta {
  font-size: 0.84rem;
  color: var(--text-sub);
}

.panel-sub-note {
  font-size: 0.82rem;
  color: var(--text-muted);
}

/* Review Rows */
.review-list {
  display: flex;
  flex-direction: column;
}

.review-row {
  display: grid;
  grid-template-columns: minmax(220px, 1.35fr) minmax(190px, 1.15fr) minmax(180px, 1fr) auto;
  align-items: center;
  gap: 16px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
  transition: background 0.12s ease;
}

.review-row:last-child {
  border-bottom: none;
}

.review-row:hover {
  background: #F0FDFA;
  box-shadow: inset 3px 0 0 var(--primary-color);
}

.recipient-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.recipient-name {
  font-weight: 700;
  color: var(--text-main);
  font-size: 0.96rem;
}

.order-id {
  font-size: 0.76rem;
  color: var(--text-muted);
}

.recipient-meta {
  margin-top: 5px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 0.82rem;
  color: var(--text-sub);
}

.guardian-note {
  margin-top: 4px;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.vaccine-title {
  font-weight: 600;
  color: var(--text-main);
  font-size: 0.94rem;
}

.vaccine-spec {
  margin-top: 5px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 0.82rem;
  color: var(--text-sub);
}

.price-text {
  font-weight: 700;
  color: var(--primary-color);
}

.schedule-time {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--text-main);
}

.schedule-status {
  margin-top: 6px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.remark-text {
  font-size: 0.78rem;
  color: var(--text-muted);
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.col-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

.archived-label {
  font-size: 0.8rem;
  color: var(--text-muted);
  padding: 4px 10px;
  border-radius: 6px;
  background: var(--bg-subtle);
}

/* Pills & Status */
.pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
}

.pill-info {
  background: var(--info-soft);
  color: var(--info-color);
}

.pill-neutral {
  background: var(--bg-subtle);
  color: var(--text-sub);
}

.pill-success {
  background: var(--success-soft);
  color: var(--success-color);
}

.pill-warning {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.status-pill {
  display: inline-flex;
  align-items: center;
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 0.76rem;
  font-weight: 600;
}

.status-booked {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.status-completed {
  background: var(--success-soft);
  color: var(--success-color);
}

.status-noshow {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.status-cancelled {
  background: var(--bg-subtle);
  color: var(--text-muted);
}

/* Buttons */
.btn-danger-outline {
  background: var(--bg-card);
  color: var(--danger-color);
  border: 1px solid #fecaca;
}

.btn-danger-outline:hover {
  background: var(--danger-soft);
  border-color: var(--danger-color);
}

/* Archive Table */
.archive-title-group {
  display: flex;
  align-items: center;
  gap: 10px;
}

.archive-title-group h2 {
  margin: 0;
  font-size: 1rem;
  font-weight: 700;
  color: var(--text-main);
}

.archive-count {
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 0.76rem;
  font-weight: 600;
  background: var(--primary-soft);
  color: var(--primary-color);
}

.table-scroll {
  overflow-x: auto;
}

.clinical-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.875rem;
}

.clinical-table th {
  text-align: left;
  padding: 12px 16px;
  background: #f8fafc;
  color: var(--text-sub);
  font-weight: 600;
  font-size: 0.8rem;
  border-bottom: 1px solid var(--border-color);
  white-space: nowrap;
}

.clinical-table td {
  padding: 13px 16px;
  border-bottom: 1px solid var(--border-color);
  color: var(--text-main);
  vertical-align: middle;
}

.clinical-table tbody tr:last-child td {
  border-bottom: none;
}

.clinical-table tbody tr:hover {
  background: #f8fafc;
}

.muted-cell {
  color: var(--text-muted);
}

.cell-strong {
  font-weight: 600;
  color: var(--text-main);
}

.cell-sub {
  font-size: 0.76rem;
  color: var(--text-muted);
  margin-top: 2px;
}

.remark-cell {
  max-width: 240px;
  color: var(--text-sub);
}

/* Empty State */
.empty-state {
  padding: 48px 20px;
  text-align: center;
  color: var(--text-muted);
}

.empty-state.compact {
  padding: 28px 20px;
}

.empty-icon {
  margin: 0 auto 10px;
  opacity: 0.5;
}

.empty-title {
  font-size: 0.96rem;
  font-weight: 600;
  color: var(--text-sub);
  margin: 0 0 4px;
}

.empty-desc {
  font-size: 0.84rem;
  margin: 0;
}

/* Dialog */
.dialog-overlay {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.48);
  backdrop-filter: blur(3px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  z-index: 1200;
}

.dialog-card {
  width: 100%;
  max-width: 440px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.2);
  overflow: hidden;
}

.dialog-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
}

.dialog-head h3 {
  margin: 0;
  font-size: 1.02rem;
  font-weight: 700;
  color: var(--text-main);
}

.dialog-close {
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 4px;
  border-radius: 6px;
}

.dialog-close:hover {
  background: var(--bg-subtle);
  color: var(--text-main);
}

.dialog-body {
  padding: 18px 20px;
}

.dialog-summary {
  margin: 0 0 14px;
  font-size: 0.88rem;
  color: var(--text-sub);
  line-height: 1.55;
}

.dialog-target-box {
  background: var(--bg-page);
  border: 1px solid var(--border-color);
  border-radius: 10px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 0.84rem;
  color: var(--text-main);
}

.dialog-notes {
  margin-top: 14px;
  margin-bottom: 0;
}

.dialog-foot {
  padding: 14px 20px;
  border-top: 1px solid var(--border-color);
  background: var(--bg-page);
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

@media (max-width: 1120px) {
  .kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .review-row {
    grid-template-columns: 1fr 1fr;
    align-items: start;
  }

  .col-actions {
    justify-content: flex-start;
  }
}

@media (max-width: 680px) {
  .topbar-search {
    width: 100%;
  }

  .kpi-grid {
    grid-template-columns: 1fr;
  }

  .review-row {
    grid-template-columns: 1fr;
    gap: 10px;
  }
}
</style>

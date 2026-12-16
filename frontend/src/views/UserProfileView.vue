<template>
  <div>
    <SiteHeader active-nav="/profile" />

    <main class="homepage-main">
      <div class="container">
        <ModalMessage ref="modalRef" />

        <!-- Compact Light Banner -->
        <div class="dashboard-banner-enhanced">
          <div class="banner-content">
            <div class="banner-text">
              <h2>我的预约与接种档案</h2>
              <p class="banner-subtitle">管理本人与家庭成员预约订单、在线支付、改期与下载官方电子凭证</p>
            </div>
            <div class="banner-stats">
              <div class="banner-stat-card">
                <div class="banner-stat-info">
                  <h3 style="color:var(--warning-color);">{{ unpaidCount }}</h3>
                  <p>待支付</p>
                </div>
              </div>
              <div class="banner-stat-card">
                <div class="banner-stat-info">
                  <h3 style="color:var(--info-color);">{{ pendingCount }}</h3>
                  <p>待接种</p>
                </div>
              </div>
              <div class="banner-stat-card">
                <div class="banner-stat-info">
                  <h3 style="color:var(--success-color);">{{ completedCount }}</h3>
                  <p>已完成</p>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- Tabbed Clean Appointments & Records Card -->
        <div class="card">
          <div class="profile-toolbar">
            <div class="profile-tabs">
              <button
                type="button"
                :class="['tab-pill', { active: activeTab === 'appointments' }]"
                @click="activeTab = 'appointments'"
              >
                预约订单 ({{ appointments.length }})
              </button>
              <button
                type="button"
                :class="['tab-pill', { active: activeTab === 'records' }]"
                @click="activeTab = 'records'"
              >
                已完成接种记录 ({{ records.length }})
              </button>
              <button
                type="button"
                :class="['tab-pill', { active: activeTab === 'family' }]"
                @click="activeTab = 'family'"
              >
                家庭成员 ({{ familyMembers.length }})
              </button>
            </div>

            <div v-if="activeTab !== 'family'" class="search-mini">
              <Search :size="14" class="search-mini-icon" />
              <input v-model="filterQuery" type="text" placeholder="按疫苗名称筛选..." />
            </div>
            <button v-else type="button" class="btn btn-small" @click="openFamilyAdd">
              <Plus :size="14" /> 添加成员
            </button>
          </div>

          <!-- Appointments Table -->
          <div v-if="activeTab === 'appointments'" class="records-table-wrapper">
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>接种对象</th>
                  <th>疫苗名称与规格</th>
                  <th>费用</th>
                  <th>预约时间</th>
                  <th>支付</th>
                  <th>状态</th>
                  <th style="min-width:150px;">操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!filteredAppointments.length">
                  <td colspan="8" style="text-align:center; padding:36px; color:var(--gray-light);">
                    暂无预约记录
                  </td>
                </tr>
                <tr v-for="appt in filteredAppointments" :key="appt.id">
                  <td class="col-nowrap">#{{ appt.id }}</td>
                  <td class="col-nowrap">
                    {{ appt.familyMember ? `${appt.familyMember.name} (家属)` : '本人' }}
                  </td>
                  <td>
                    <strong>{{ appt.vaccine?.name || '—' }}</strong>
                    <div class="table-spec">{{ specText(appt.vaccine) }}</div>
                  </td>
                  <td class="col-nowrap" style="font-weight:700;">
                    {{ appt.vaccine?.price != null && Number(appt.vaccine.price) > 0 ? `¥${Number(appt.vaccine.price).toFixed(0)}` : '免费' }}
                  </td>
                  <td class="col-nowrap">{{ formatDate(appt.appointmentTime) }}</td>
                  <td class="col-nowrap">
                    <span v-if="appt.paymentStatus === 1" class="status-badge status-confirmed">已支付</span>
                    <button v-else-if="appt.status === 0" class="btn btn-small" @click="payAppointment(appt)">
                      去支付
                    </button>
                    <span v-else style="color:var(--gray-light);">—</span>
                  </td>
                  <td class="col-nowrap">
                    <span :class="['status-badge', statusBadgeClass(appt.status)]">{{ statusLabel(appt.status) }}</span>
                  </td>
                  <td class="col-nowrap">
                    <div class="action-btns">
                      <button v-if="appt.status === 0" class="btn btn-outline btn-small" @click="openReschedule(appt)">
                        改期
                      </button>
                      <button v-if="appt.status === 0" class="btn btn-danger btn-small" @click="cancelAppointment(appt.id)">
                        取消
                      </button>
                      <span v-else-if="appt.remark" style="font-size:0.78rem;color:var(--gray-light);">{{ appt.remark }}</span>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <!-- Vaccination Records Table -->
          <div v-else-if="activeTab === 'records'" class="records-table-wrapper">
            <table>
              <thead>
                <tr>
                  <th>编号</th>
                  <th>疫苗名称与规格</th>
                  <th>接种时间</th>
                  <th>状态</th>
                  <th>备注</th>
                  <th>电子凭证</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!filteredRecords.length">
                  <td colspan="6" style="text-align:center; padding:36px; color:var(--gray-light);">
                    暂无接种记录
                  </td>
                </tr>
                <tr v-for="rec in filteredRecords" :key="rec.id">
                  <td class="col-nowrap">#{{ rec.id }}</td>
                  <td>
                    <strong>{{ rec.vaccine?.name || '—' }}</strong>
                    <div class="table-spec">{{ specText(rec.vaccine) }}</div>
                  </td>
                  <td class="col-nowrap">{{ formatDate(rec.vaccinationTime) }}</td>
                  <td class="col-nowrap">
                    <span :class="['status-badge', rec.status === 0 ? 'status-warning' : 'status-confirmed']">
                      {{ rec.status === 0 ? '已安排' : '已接种' }}
                    </span>
                  </td>
                  <td>{{ rec.notes || '—' }}</td>
                  <td class="col-nowrap">
                    <router-link v-if="rec.status === 1" :to="`/records/${rec.id}/certificate`" class="btn btn-secondary btn-small">
                      <Award :size="14" /> 查看电子凭证
                    </router-link>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <!-- Family Members Grid inside Profile -->
          <div v-else>
            <div v-if="familyLoading" style="text-align:center;padding:24px;">
              <div class="loading"></div>
            </div>
            <div v-else-if="familyMembers.length === 0" class="family-empty">
              <p>暂无家庭成员，添加后可在预约时一键为其代约</p>
            </div>
            <div v-else class="family-grid">
              <div v-for="m in familyMembers" :key="m.id" class="family-card">
                <div class="family-card-body">
                  <div class="family-avatar">{{ (m.name || '?')[0] }}</div>
                  <div class="family-details">
                    <div class="family-name-row">
                      <strong>{{ m.name }}</strong>
                      <span v-if="m.relationship" class="family-rel">{{ m.relationship }}</span>
                    </div>
                    <span v-if="m.idCard">{{ maskIdCard(m.idCard) }}</span>
                    <span v-if="m.phone">手机：{{ maskPhone(m.phone) }}</span>
                    <span v-if="m.remark">{{ m.remark }}</span>
                  </div>
                </div>
                <div class="family-card-actions">
                  <button class="btn btn-outline btn-small" @click="openFamilyEdit(m)">编辑</button>
                  <button class="btn btn-danger btn-small" @click="deleteFamilyMember(m.id)">删除</button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </main>

    <!-- Family Modal -->
    <div :class="['modal-overlay', { active: showFamilyModal }]" @click.self="showFamilyModal = false">
      <div class="modal-enhanced" style="max-width:480px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><Users :size="16" /></span>
            <h3>{{ editingFamily ? '编辑' : '添加' }}家庭成员</h3>
          </div>
          <button class="modal-close" type="button" @click="showFamilyModal = false"><X :size="16" /></button>
        </div>
        <div class="modal-body">
          <form @submit.prevent="saveFamilyMember">
            <div class="form-group">
              <label>姓名 <span class="label-required">*</span></label>
              <input v-model="familyForm.name" class="form-control" required placeholder="请输入姓名" maxlength="50" />
            </div>
            <div class="form-group">
              <label>关系</label>
              <select v-model="familyForm.relationship" class="form-control">
                <option value="">请选择</option>
                <option value="配偶">配偶</option>
                <option value="子女">子女</option>
                <option value="父母">父母</option>
                <option value="其他">其他</option>
              </select>
            </div>
            <div class="form-group">
              <label>身份证号</label>
              <input v-model="familyForm.idCard" class="form-control" placeholder="选填" maxlength="18" />
            </div>
            <div class="form-group">
              <label>手机号</label>
              <input v-model="familyForm.phone" class="form-control" placeholder="选填" maxlength="20" />
            </div>
            <div class="form-group">
              <label>真实姓名</label>
              <input v-model="familyForm.realName" class="form-control" placeholder="选填" maxlength="50" />
            </div>
            <div class="form-group">
              <label>备注</label>
              <input v-model="familyForm.remark" class="form-control" placeholder="选填" maxlength="500" />
            </div>
            <button class="btn" type="submit" style="width:100%;">
              {{ editingFamily ? '保存修改' : '添加成员' }}
            </button>
          </form>
        </div>
      </div>
    </div>

    <!-- Reschedule Modal -->
    <div :class="['modal-overlay', { active: showReschedule }]" @click.self="showReschedule = false">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><Calendar :size="16" /></span>
            <h3>预约改期</h3>
          </div>
          <button class="modal-close" type="button" @click="showReschedule = false"><X :size="16" /></button>
        </div>
        <div class="modal-body">
          <div class="reschedule-summary">
            <div><span>预约疫苗</span><strong>{{ rescheduleAppt?.vaccine?.name || '—' }}</strong></div>
            <div><span>原预约时间</span><strong>{{ rescheduleAppt ? formatDate(rescheduleAppt.appointmentTime) : '—' }}</strong></div>
          </div>
          <form @submit.prevent="submitReschedule">
            <div class="form-group">
              <label>新预约时间 <span class="label-required">*</span></label>
              <input v-model="newAppointmentTime" type="datetime-local" class="form-control" required :min="minDateTime" />
            </div>
            <button class="btn" type="submit" style="width:100%;">确认改期</button>
          </form>
        </div>
      </div>
    </div>

    <!-- Payment Modal -->
    <div :class="['modal-overlay', { active: showPayModal }]" @click.self="closePayModal">
      <div class="modal-enhanced" style="max-width:440px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><CreditCard :size="16" /></span>
            <h3>确认在线支付</h3>
          </div>
          <button v-if="!isPaying && !paySuccess" class="modal-close" type="button" @click="closePayModal">
            <X :size="16" />
          </button>
        </div>
        <div class="modal-body" v-if="payingAppt">
          <div v-if="!isPaying && !paySuccess">
            <div class="pay-vaccine-info">
              <div class="pay-icon-box"><Syringe :size="20" /></div>
              <div>
                <h4>{{ payingAppt.vaccine?.name || '疫苗' }}</h4>
                <p>{{ specText(payingAppt.vaccine) }}</p>
              </div>
            </div>
            <div class="pay-info-grid">
              <div class="pay-info-row"><span>预约编号</span><strong>#{{ payingAppt.id }}</strong></div>
              <div class="pay-info-row"><span>预约时间</span><strong>{{ formatDate(payingAppt.appointmentTime) }}</strong></div>
              <div class="pay-info-row total">
                <span>应付金额</span>
                <strong class="pay-price">
                  {{ payingAppt.vaccine?.price != null ? `¥${Number(payingAppt.vaccine.price).toFixed(2)}` : '¥0.00' }}
                </strong>
              </div>
            </div>
            <button class="btn" style="width:100%;" @click="processPayment">
              <CreditCard :size="16" />
              <span>确认支付 {{ payingAppt.vaccine?.price != null ? `¥${Number(payingAppt.vaccine.price).toFixed(0)}` : '¥0' }}</span>
            </button>
          </div>
          <div v-else-if="isPaying" class="pay-state-box">
            <div class="loading"></div>
            <h4>正在处理支付...</h4>
            <p>请稍候，正在连接安全支付网关</p>
          </div>
          <div v-else-if="paySuccess" class="pay-state-box">
            <div class="pay-ok-badge"><CheckCircle2 :size="30" /></div>
            <h4>支付成功！</h4>
            <p>您的预约名额已锁定，请按时携带身份证前往接种</p>
            <button class="btn" style="width:100%;" @click="closePayModal">完成</button>
          </div>
        </div>
      </div>
    </div>

    <SiteFooter />
  </div>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import {Award, Calendar, CheckCircle2, CreditCard, Plus, Search, Syringe, Users, X} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)

const activeTab = ref('appointments')
const filterQuery = ref('')
const appointments = ref([])
const records = ref([])
const pendingCount = ref(0)
const completedCount = ref(0)
const unpaidCount = computed(() => appointments.value.filter(a => a.status === 0 && a.paymentStatus !== 1).length)

const showReschedule = ref(false)
const rescheduleAppt = ref(null)
const newAppointmentTime = ref('')
const minDateTime = computed(() => new Date(Date.now() + 3600000).toISOString().slice(0, 16))

const showPayModal = ref(false)
const payingAppt = ref(null)
const isPaying = ref(false)
const paySuccess = ref(false)

const familyMembers = ref([])
const familyLoading = ref(false)
const showFamilyModal = ref(false)
const editingFamily = ref(null)
const emptyFamilyForm = () => ({name: '', relationship: '', idCard: '', phone: '', realName: '', remark: ''})
const familyForm = reactive(emptyFamilyForm())

const filteredAppointments = computed(() => {
  const kw = filterQuery.value.trim().toLowerCase()
  if (!kw) return appointments.value
  return appointments.value.filter(a => (a.vaccine?.name || '').toLowerCase().includes(kw))
})

const filteredRecords = computed(() => {
  const kw = filterQuery.value.trim().toLowerCase()
  if (!kw) return records.value
  return records.value.filter(r => (r.vaccine?.name || '').toLowerCase().includes(kw))
})

function showAlert(message, type = 'success') {
  modalRef.value?.showModal(message, type)
}

function specText(vaccine) {
  if (!vaccine) return '—'
  return [vaccine.brand, vaccine.dosage].filter(Boolean).join(' · ') || '—'
}

const STATUS_LABELS = {0: '已预约', 1: '已完成', 2: '未到场', 3: '已取消'}
function statusLabel(status) { return STATUS_LABELS[status] || '未知' }
function statusBadgeClass(status) {
  if (status === 0) return 'status-pending'
  if (status === 1) return 'status-completed'
  if (status === 2) return 'status-danger'
  return 'status-cancelled'
}

function formatDate(dateStr) {
  return new Date(dateStr).toLocaleString('zh-CN')
}

async function loadAppointments() {
  try {
    const response = await api.get(`/appointments/user/${auth.currentUser.id}`)
    const data = response.data
    appointments.value = data
    let pending = 0, completed = 0
    data.forEach((a) => {
      if (a.status === 0) pending++
      if (a.status === 1) completed++
    })
    pendingCount.value = pending
    completedCount.value = completed
  } catch {
    showAlert('加载预约记录失败', 'error')
  }
}

async function loadRecords() {
  try {
    const response = await api.get(`/vaccination-records/user/${auth.currentUser.id}`)
    records.value = response.data
  } catch { /* silent */ }
}

async function cancelAppointment(appointmentId) {
  if (!confirm('确定要取消此预约吗？')) return
  try {
    await api.post(`/appointments/${appointmentId}/cancel`, {userId: auth.currentUser.id})
    showAlert('预约已取消', 'success')
    await loadAppointments()
  } catch (error) {
    showAlert(error.response?.data?.error || '取消失败', 'error')
  }
}

function payAppointment(appt) {
  payingAppt.value = appt
  isPaying.value = false
  paySuccess.value = false
  showPayModal.value = true
}

function closePayModal() {
  if (isPaying.value) return
  showPayModal.value = false
  payingAppt.value = null
}

async function processPayment() {
  if (!payingAppt.value) return
  isPaying.value = true
  try {
    await api.post(`/appointments/${payingAppt.value.id}/pay`, {userId: auth.currentUser.id, remark: ''})
    await new Promise(resolve => setTimeout(resolve, 1000))
    isPaying.value = false
    paySuccess.value = true
    await loadAppointments()
  } catch (error) {
    isPaying.value = false
    showAlert(error.response?.data?.error || '支付失败', 'error')
    showPayModal.value = false
  }
}

function openReschedule(appt) {
  rescheduleAppt.value = appt
  newAppointmentTime.value = ''
  showReschedule.value = true
}

async function submitReschedule() {
  if (!newAppointmentTime.value) {
    showAlert('请选择新时间', 'error')
    return
  }
  const dt = new Date(newAppointmentTime.value)
  if (dt.getDay() === 0) {
    showAlert('周日休息', 'error')
    return
  }
  try {
    await api.post(`/appointments/${rescheduleAppt.value.id}/reschedule`, {
      userId: auth.currentUser.id,
      newTime: newAppointmentTime.value + ':00'
    })
    showAlert('改期成功！')
    showReschedule.value = false
    await loadAppointments()
  } catch (error) {
    showAlert(error.response?.data?.error || '改期失败', 'error')
  }
}

function maskIdCard(c) {
  return c && c.length > 8 ? c.substring(0, 3) + '****' + c.substring(c.length - 4) : c || '—'
}

function maskPhone(p) {
  return p && p.length > 7 ? p.substring(0, 3) + '****' + p.substring(p.length - 4) : p || '—'
}

async function loadFamilyMembers() {
  familyLoading.value = true
  try {
    const res = await api.get(`/family-members/user/${auth.currentUser.id}`)
    familyMembers.value = res.data
  } catch { /* silent */ }
  finally {
    familyLoading.value = false
  }
}

function openFamilyAdd() {
  editingFamily.value = null
  Object.assign(familyForm, emptyFamilyForm())
  showFamilyModal.value = true
}

function openFamilyEdit(member) {
  editingFamily.value = member
  familyForm.name = member.name || ''
  familyForm.relationship = member.relationship || ''
  familyForm.idCard = member.idCard || ''
  familyForm.phone = member.phone || ''
  familyForm.realName = member.realName || ''
  familyForm.remark = member.remark || ''
  showFamilyModal.value = true
}

async function saveFamilyMember() {
  if (!familyForm.name.trim()) {
    showAlert('请填写姓名', 'error')
    return
  }
  try {
    const data = {
      userId: auth.currentUser.id,
      name: familyForm.name.trim(),
      relationship: familyForm.relationship,
      idCard: familyForm.idCard || null,
      phone: familyForm.phone || null,
      realName: familyForm.realName || null,
      remark: familyForm.remark || null
    }
    if (editingFamily.value) {
      await api.put(`/family-members/${editingFamily.value.id}`, data)
      showAlert('修改成功')
    } else {
      await api.post('/family-members', data)
      showAlert('添加成功')
    }
    showFamilyModal.value = false
    loadFamilyMembers()
  } catch (e) {
    showAlert(e.response?.data?.error || '操作失败', 'error')
  }
}

async function deleteFamilyMember(id) {
  if (!confirm('确定删除该家庭成员？')) return
  try {
    await api.delete(`/family-members/${id}?userId=${auth.currentUser.id}`)
    showAlert('已删除')
    loadFamilyMembers()
  } catch (e) {
    showAlert(e.response?.data?.error || '删除失败', 'error')
  }
}

onMounted(() => {
  if (!auth.isUser) {
    router.replace('/')
    return
  }
  loadAppointments()
  loadRecords()
  loadFamilyMembers()
})
</script>

<style scoped>
.profile-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 18px;
}

.profile-tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.tab-pill {
  padding: 7px 15px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-subtle);
  color: var(--ink-secondary);
  font-size: 0.84rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: var(--transition-fast);
}

.tab-pill.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  font-weight: 600;
}

.search-mini {
  position: relative;
  width: 240px;
}

.search-mini-icon {
  position: absolute;
  left: 11px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--gray-light);
}

.search-mini input {
  width: 100%;
  height: 36px;
  padding: 0 12px 0 32px;
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-sm);
  background: var(--bg-page);
  font-size: 0.82rem;
  font-family: inherit;
}

.action-btns {
  display: flex;
  gap: 6px;
}

.family-empty {
  text-align: center;
  padding: 28px;
  color: var(--gray-light);
  font-size: 0.88rem;
}

.family-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.family-card {
  background: var(--bg-page);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius);
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.family-card-body {
  display: flex;
  align-items: center;
  gap: 12px;
}

.family-avatar {
  width: 40px;
  height: 40px;
  border-radius: 50%;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  color: var(--primary-color);
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.family-details {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.family-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.family-details strong {
  font-size: 0.92rem;
  color: var(--dark-color);
}

.family-rel {
  background: var(--primary-soft);
  color: var(--primary-dark);
  font-size: 0.7rem;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
}

.family-details span {
  font-size: 0.76rem;
  color: var(--gray-light);
}

.family-card-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--border-color);
}

.reschedule-summary {
  background: var(--bg-page);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-sm);
  padding: 12px 14px;
  margin-bottom: 16px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 0.84rem;
}

.reschedule-summary div {
  display: flex;
  justify-content: space-between;
  gap: 12px;
}

.reschedule-summary span { color: var(--gray-light); }

.pay-vaccine-info {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius);
  margin-bottom: 16px;
}

.pay-icon-box {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: #FFFFFF;
  color: var(--primary-color);
  display: flex;
  align-items: center;
  justify-content: center;
}

.pay-vaccine-info h4 { margin: 0 0 2px; font-size: 0.95rem; }
.pay-vaccine-info p { margin: 0; font-size: 0.78rem; color: var(--gray-color); }

.pay-info-grid {
  background: var(--bg-page);
  border-radius: var(--border-radius-sm);
  padding: 12px 14px;
  margin-bottom: 18px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 0.85rem;
}

.pay-info-row {
  display: flex;
  justify-content: space-between;
}

.pay-info-row span { color: var(--gray-light); }
.pay-info-row.total {
  padding-top: 8px;
  border-top: 1px solid var(--border-color);
  font-size: 0.95rem;
}

.pay-price { color: var(--primary-color); font-size: 1.15rem; }

.pay-state-box {
  text-align: center;
  padding: 20px 8px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.pay-ok-badge {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: var(--success-soft);
  color: var(--success-color);
  display: flex;
  align-items: center;
  justify-content: center;
}

@media (max-width: 960px) {
  .family-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .family-grid {
    grid-template-columns: 1fr;
  }

  .search-mini {
    width: 100%;
  }
}
</style>

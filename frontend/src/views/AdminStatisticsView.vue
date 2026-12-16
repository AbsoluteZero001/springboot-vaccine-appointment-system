<template>
  <AdminLayout title="数据统计与安全监控">
    <template #actions>
      <button type="button" class="btn btn-outline btn-sm" @click="loadAll">刷新统计数据</button>
    </template>

    <LoadingOverlay :message="loadingMsg" />
    <ModalMessage ref="modalRef" />

    <!-- Appointment KPI Strip -->
    <section class="kpi-5-grid">
      <div class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">累计预约总量</span>
          <span class="kpi-icon icon-teal"><ClipboardList :size="17" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ stats.totalAppointments }}</div>
        <div class="kpi-sub">全平台历次预约订单</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">待接种预约</span>
          <span class="kpi-icon icon-sky"><Clock :size="17" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ stats.appointedCount }}</div>
        <div class="kpi-sub">等待门诊到场核销</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">已完成接种</span>
          <span class="kpi-icon icon-green"><CheckCircle2 :size="17" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ stats.completedCount }}</div>
        <div class="kpi-sub">已生成电子接种档案</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">未到场失约</span>
          <span class="kpi-icon icon-amber"><AlertTriangle :size="17" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ stats.noShowCount }}</div>
        <div class="kpi-sub">需关注随访或补录</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">已取消订单</span>
          <span class="kpi-icon icon-slate"><XCircle :size="17" /></span>
        </div>
        <div class="kpi-value tabular-nums">{{ stats.cancelledCount }}</div>
        <div class="kpi-sub">释放号源重新预约</div>
      </div>
    </section>

    <!-- Rates & Distribution -->
    <section class="charts-grid">
      <div class="panel-card">
        <div class="panel-header">
          <div>
            <h2>履约与接种完成率</h2>
            <p class="panel-sub">实时根据预约与核销总单计算</p>
          </div>
          <BarChart3 :size="18" class="header-icon" />
        </div>

        <div class="rings-row">
          <div class="ring-item">
            <div class="ring-wrapper">
              <svg viewBox="0 0 120 120" class="ring-svg" aria-label="预约履约率">
                <defs>
                  <linearGradient id="successRingGrad" x1="0%" y1="0%" x2="100%" y2="100%">
                    <stop offset="0%" stop-color="#0F766E" />
                    <stop offset="100%" stop-color="#14B8A6" />
                  </linearGradient>
                </defs>
                <circle cx="60" cy="60" r="52" class="ring-track" />
                <circle
                  cx="60"
                  cy="60"
                  r="52"
                  class="ring-progress"
                  stroke="url(#successRingGrad)"
                  :stroke-dasharray="circumference"
                  :stroke-dashoffset="successRateOffset"
                />
              </svg>
              <div class="ring-center">
                <span class="ring-pct tabular-nums">{{ formatPct(stats.appointmentSuccessRate) }}%</span>
              </div>
            </div>
            <div class="ring-label">预约有效率</div>
            <div class="ring-hint">未取消预约占比</div>
          </div>

          <div class="ring-item">
            <div class="ring-wrapper">
              <svg viewBox="0 0 120 120" class="ring-svg" aria-label="实际完成接种率">
                <defs>
                  <linearGradient id="vaxRingGrad" x1="0%" y1="0%" x2="100%" y2="100%">
                    <stop offset="0%" stop-color="#0284C7" />
                    <stop offset="100%" stop-color="#0D9488" />
                  </linearGradient>
                </defs>
                <circle cx="60" cy="60" r="52" class="ring-track" />
                <circle
                  cx="60"
                  cy="60"
                  r="52"
                  class="ring-progress"
                  stroke="url(#vaxRingGrad)"
                  :stroke-dasharray="circumference"
                  :stroke-dashoffset="vaxRateOffset"
                />
              </svg>
              <div class="ring-center">
                <span class="ring-pct tabular-nums">{{ formatPct(stats.vaccinationRate) }}%</span>
              </div>
            </div>
            <div class="ring-label">实际接种完成率</div>
            <div class="ring-hint">已完成核销占总订单</div>
          </div>
        </div>
      </div>

      <div class="panel-card">
        <div class="panel-header">
          <div>
            <h2>各状态订单分布</h2>
            <p class="panel-sub">按当前累计预约状态横向对比</p>
          </div>
          <Activity :size="18" class="header-icon" />
        </div>

        <div class="bar-list">
          <div v-for="item in barData" :key="item.label" class="bar-row">
            <div class="bar-label-row">
              <span class="bar-label">{{ item.label }}</span>
              <span class="bar-count tabular-nums">
                {{ item.value }} 单（{{ shareOfTotal(item.value) }}%）
              </span>
            </div>
            <div class="bar-track">
              <div
                class="bar-fill"
                :style="{ width: `${barWidth(item.value)}%`, background: item.color }"
              ></div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- Security & Anti-Abuse Telemetry -->
    <section class="panel-card security-panel">
      <div class="panel-header">
        <div>
          <h2>账号安全与防刷限流监控</h2>
          <p class="panel-sub">邮箱验证码发送、登录异常及高频 IP 访问监控</p>
        </div>
        <ShieldCheck :size="18" class="header-icon" />
      </div>

      <div class="sec-kpi-grid">
        <div class="sec-metric">
          <span class="sec-label">总注册用户</span>
          <strong class="sec-val tabular-nums">{{ secStats.totalUsers }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">邮箱已验证</span>
          <strong class="sec-val text-green tabular-nums">{{ secStats.emailVerifiedUsers }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">未验证账号</span>
          <strong class="sec-val text-muted tabular-nums">{{ secStats.unverifiedUsers }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">今日新增用户</span>
          <strong class="sec-val text-teal tabular-nums">{{ secStats.todayNewUsers }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">今日发码次数</span>
          <strong class="sec-val tabular-nums">{{ secStats.dailyEmailCodeSends }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">发码成功率</span>
          <strong class="sec-val text-teal tabular-nums">{{ formatPct(secStats.emailCodeSuccessRate) }}%</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">今日登录失败</span>
          <strong class="sec-val text-amber tabular-nums">{{ secStats.dailyLoginFailures }}</strong>
        </div>
        <div class="sec-metric">
          <span class="sec-label">触发限流拦截</span>
          <strong class="sec-val text-danger tabular-nums">{{ secStats.dailyRateLimitedRequests }}</strong>
        </div>
      </div>

      <div class="sec-tables-grid">
        <div class="sec-table-box">
          <div class="sec-table-head">
            <h3>异常 IP 访问监控</h3>
            <span class="pill pill-warning tabular-nums">
              异常请求 {{ secStats.anomalousIpRequestsCount }} 次
            </span>
          </div>
          <div v-if="anomalousIpList.length === 0" class="sec-empty">今日暂无高频异常 IP 记录</div>
          <table v-else class="clinical-table">
            <thead>
              <tr>
                <th>来源 IP</th>
                <th class="th-right">拦截/触发次数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in anomalousIpList" :key="row.key">
                <td class="tabular-nums">{{ row.key }}</td>
                <td class="th-right tabular-nums cell-strong">{{ row.count }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <div class="sec-table-box">
          <div class="sec-table-head">
            <h3>单邮箱发码频次排行</h3>
            <span class="pill pill-neutral tabular-nums">
              记录 {{ emailFreqList.length }} 项
            </span>
          </div>
          <div v-if="emailFreqList.length === 0" class="sec-empty">今日暂无高频发码邮箱记录</div>
          <table v-else class="clinical-table">
            <thead>
              <tr>
                <th>目标邮箱</th>
                <th class="th-right">发送次数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in emailFreqList" :key="row.key">
                <td>{{ row.key }}</td>
                <td class="th-right tabular-nums cell-strong">{{ row.count }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </section>
  </AdminLayout>
</template>

<script setup>
import {computed, onMounted, ref} from 'vue'
import {
  Activity,
  AlertTriangle,
  BarChart3,
  CheckCircle2,
  ClipboardList,
  Clock,
  ShieldCheck,
  XCircle
} from 'lucide-vue-next'
import AdminLayout from '@/components/AdminLayout.vue'
import LoadingOverlay from '@/components/LoadingOverlay.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import api from '@/services/api'

const loadingMsg = ref('正在汇总运行与安全统计...')
const modalRef = ref(null)

const stats = ref({
  totalAppointments: 0,
  appointedCount: 0,
  completedCount: 0,
  noShowCount: 0,
  cancelledCount: 0,
  appointmentSuccessRate: 0,
  vaccinationRate: 0
})

const secStats = ref({
  totalUsers: 0,
  emailVerifiedUsers: 0,
  unverifiedUsers: 0,
  todayNewUsers: 0,
  dailyEmailCodeSends: 0,
  emailCodeSuccessRate: 0,
  dailyLoginFailures: 0,
  dailyRateLimitedRequests: 0,
  anomalousIpRequestsCount: 0,
  anomalousIpStats: null,
  perEmailFrequency: null
})

const circumference = 2 * Math.PI * 52

const successRateOffset = computed(() => {
  const pct = clampPct(stats.value.appointmentSuccessRate)
  return circumference * (1 - pct / 100)
})

const vaxRateOffset = computed(() => {
  const pct = clampPct(stats.value.vaccinationRate)
  return circumference * (1 - pct / 100)
})

const barData = computed(() => [
  {label: '已预约待接种', value: Number(stats.value.appointedCount || 0), color: '#0284C7'},
  {label: '已完成接种', value: Number(stats.value.completedCount || 0), color: '#0F766E'},
  {label: '未到场失约', value: Number(stats.value.noShowCount || 0), color: '#D97706'},
  {label: '已取消订单', value: Number(stats.value.cancelledCount || 0), color: '#64748B'}
])

const maxBar = computed(() => Math.max(1, ...barData.value.map((d) => d.value)))

const anomalousIpList = computed(() => normalizeKeyCounts(secStats.value.anomalousIpStats, 'ip'))
const emailFreqList = computed(() => normalizeKeyCounts(secStats.value.perEmailFrequency, 'email'))

function clampPct(v) {
  const n = Number(v || 0)
  if (Number.isNaN(n)) return 0
  return Math.max(0, Math.min(100, n))
}

function formatPct(v) {
  const n = clampPct(v)
  return Number.isInteger(n) ? n : n.toFixed(1)
}

function shareOfTotal(val) {
  const total = Number(stats.value.totalAppointments || 0)
  if (total <= 0) return 0
  return Math.round((Number(val || 0) / total) * 100)
}

function barWidth(val) {
  if (!val) return 0
  return Math.max(4, Math.round((Number(val) / maxBar.value) * 100))
}

function normalizeKeyCounts(raw, keyField) {
  if (!raw) return []
  if (Array.isArray(raw)) {
    return raw.map((item, idx) => {
      if (typeof item === 'object' && item !== null) {
        return {
          key: item[keyField] || item.key || item.name || item.address || `#${idx + 1}`,
          count: Number(item.count ?? item.value ?? item.requests ?? 0)
        }
      }
      return {key: String(item), count: 1}
    })
  }
  if (typeof raw === 'object') {
    return Object.entries(raw).map(([k, v]) => ({key: k, count: Number(v || 0)}))
  }
  return []
}

async function loadStatistics() {
  try {
    const response = await api.get('/statistics')
    if (response.data) {
      stats.value = {...stats.value, ...response.data}
    }
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '业务统计加载失败', 'error')
  }
}

async function loadSecurityStats() {
  try {
    const response = await api.get('/statistics/security')
    if (response.data) {
      secStats.value = {...secStats.value, ...response.data}
    }
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '安全监控数据加载失败', 'error')
  }
}

async function loadAll() {
  await Promise.all([loadStatistics(), loadSecurityStats()])
}

onMounted(() => {
  loadAll()
})
</script>

<style scoped>
.kpi-5-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 20px;
}

.kpi-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: 16px 18px;
  transition: var(--transition);
}

.kpi-card:hover {
  transform: translateY(-3px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.kpi-label {
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--text-sub);
}

.kpi-icon {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.2s ease;
}

.kpi-card:hover .kpi-icon {
  transform: scale(1.08);
}

.icon-teal {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.icon-sky {
  background: var(--info-soft);
  color: var(--info-color);
}

.icon-green {
  background: var(--success-soft);
  color: var(--success-color);
}

.icon-amber {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.icon-slate {
  background: var(--bg-subtle);
  color: var(--text-sub);
}

.kpi-value {
  font-size: 1.7rem;
  font-weight: 800;
  color: var(--text-main);
  line-height: 1.15;
}

.kpi-sub {
  margin-top: 5px;
  font-size: 0.76rem;
  color: var(--text-muted);
}

.charts-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
  margin-bottom: 20px;
}

.panel-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  overflow: hidden;
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
  background: var(--bg-page);
}

.panel-header h2 {
  margin: 0;
  font-size: 1rem;
  font-weight: 700;
  color: var(--text-main);
}

.panel-sub {
  margin: 2px 0 0;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.header-icon {
  color: var(--primary-color);
}

.rings-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  padding: 24px 20px;
}

.ring-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.ring-wrapper {
  position: relative;
  width: 132px;
  height: 132px;
}

.ring-svg {
  width: 100%;
  height: 100%;
  transform: rotate(-90deg);
}

.ring-track {
  fill: none;
  stroke: var(--bg-subtle);
  stroke-width: 10;
}

.ring-progress {
  fill: none;
  stroke-width: 10;
  stroke-linecap: round;
  transition: stroke-dashoffset 0.5s ease;
}

.ring-center {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.ring-pct {
  font-size: 1.35rem;
  font-weight: 800;
  color: var(--text-main);
}

.ring-label {
  margin-top: 10px;
  font-size: 0.9rem;
  font-weight: 700;
  color: var(--text-main);
}

.ring-hint {
  margin-top: 2px;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.bar-list {
  padding: 22px 20px;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.bar-label-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 7px;
  font-size: 0.85rem;
}

.bar-label {
  font-weight: 600;
  color: var(--text-main);
}

.bar-count {
  color: var(--text-sub);
  font-weight: 600;
}

.bar-track {
  width: 100%;
  height: 10px;
  border-radius: 999px;
  background: var(--bg-subtle);
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.45s ease;
}

/* Security */
.sec-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  background: var(--border-color);
  border-bottom: 1px solid var(--border-color);
}

.sec-metric {
  background: var(--bg-card);
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sec-label {
  font-size: 0.8rem;
  color: var(--text-sub);
}

.sec-val {
  font-size: 1.4rem;
  font-weight: 800;
  color: var(--text-main);
}

.text-green {
  color: var(--success-color);
}

.text-teal {
  color: var(--primary-color);
}

.text-amber {
  color: var(--warning-color);
}

.text-danger {
  color: var(--danger-color);
}

.text-muted {
  color: var(--text-muted);
}

.sec-tables-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
  padding: 20px;
}

.sec-table-box {
  border: 1px solid var(--border-color);
  border-radius: 12px;
  overflow: hidden;
}

.sec-table-head {
  padding: 12px 16px;
  background: var(--bg-page);
  border-bottom: 1px solid var(--border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.sec-table-head h3 {
  margin: 0;
  font-size: 0.9rem;
  font-weight: 700;
}

.pill {
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
}

.pill-warning {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.pill-neutral {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.sec-empty {
  padding: 28px 16px;
  text-align: center;
  font-size: 0.84rem;
  color: var(--text-muted);
}

.clinical-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.85rem;
}

.clinical-table th {
  text-align: left;
  padding: 10px 16px;
  background: #f8fafc;
  color: var(--text-sub);
  font-size: 0.78rem;
  font-weight: 600;
  border-bottom: 1px solid var(--border-color);
}

.clinical-table td {
  padding: 11px 16px;
  border-bottom: 1px solid var(--border-color);
}

.clinical-table tbody tr:last-child td {
  border-bottom: none;
}

.th-right {
  text-align: right !important;
}

.cell-strong {
  font-weight: 700;
  color: var(--text-main);
}

@media (max-width: 1200px) {
  .kpi-5-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .sec-kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .charts-grid,
  .sec-tables-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .kpi-5-grid,
  .rings-row {
    grid-template-columns: 1fr;
  }
}
</style>

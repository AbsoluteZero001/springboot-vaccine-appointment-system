<template>
  <div>
    <SiteHeader active-nav="/profile" />

    <main class="homepage-main">
      <div class="container certificate-page">
        <div v-if="loading" style="text-align:center;padding:60px;">
          <div class="loading"></div>
          <p style="margin-top:14px;color:var(--gray-light);">正在加载接种凭证...</p>
        </div>

        <div v-else-if="!record" class="empty-state-enhanced">
          <MedicalIllustration type="search" size="md" width="110px" />
          <h3>记录未找到</h3>
          <p>接种记录不存在或无权访问</p>
          <router-link to="/profile" class="btn btn-small">返回我的预约</router-link>
        </div>

        <div v-else class="certificate-wrapper">
          <div class="certificate-actions no-print">
            <router-link to="/profile" class="btn btn-outline btn-small">返回记录列表</router-link>
            <button class="btn btn-small" @click="printCertificate">
              <Printer :size="14" /> 打印 / 导出 PDF 凭证
            </button>
          </div>

          <div class="certificate" ref="certRef">
            <div class="cert-header">
              <div class="cert-header-left">
                <div class="cert-emblem">
                  <ShieldCheck :size="26" />
                </div>
                <div>
                  <h1>国家免疫规划 · 电子疫苗接种凭证</h1>
                  <p class="cert-subtitle">ELECTRONIC VACCINATION CERTIFICATE · 凭证编号 VAC-{{ String(record.id).padStart(8, '0') }}</p>
                </div>
              </div>
              <div class="cert-header-right">
                <span :class="['status-badge', record.status === 1 ? 'status-confirmed' : 'status-warning']">
                  <CheckCircle2 v-if="record.status === 1" :size="13" />
                  {{ record.status === 1 ? '已完成接种 · 核验有效' : '待接种' }}
                </span>
                <div class="qr-box">
                  <QrCode :size="30" />
                </div>
              </div>
            </div>

            <div class="cert-two-col">
              <div class="cert-panel">
                <h3>受种者基本信息</h3>
                <div class="cert-row">
                  <span>受种人姓名</span>
                  <strong>{{ record.user?.realName || record.user?.nickname || record.user?.username || '—' }}</strong>
                </div>
                <div class="cert-row">
                  <span>证件号码</span>
                  <strong>{{ maskIdCard(record.user?.idCard) }}</strong>
                </div>
                <div class="cert-row">
                  <span>性别 / 联系电话</span>
                  <strong>{{ genderText(record.user?.gender) }} · {{ maskPhone(record.user?.phone) }}</strong>
                </div>
              </div>

              <div class="cert-panel">
                <h3>疫苗接种详情</h3>
                <div class="cert-row">
                  <span>接种疫苗</span>
                  <strong class="highlight">{{ record.vaccine?.name || '—' }}</strong>
                </div>
                <div class="cert-row">
                  <span>生产企业 / 规格</span>
                  <strong>{{ [record.vaccine?.manufacturer, record.vaccine?.dosage].filter(Boolean).join(' · ') || '—' }}</strong>
                </div>
                <div class="cert-row">
                  <span>接种日期 / 签发</span>
                  <strong>{{ formatDateTime(record.vaccinationTime) }}</strong>
                </div>
                <div v-if="record.doctor" class="cert-row">
                  <span>接种医生</span>
                  <strong>{{ record.doctor.realName || record.doctor.nickname || '—' }}</strong>
                </div>
              </div>
            </div>

            <div v-if="record.vaccine?.scheduleInfo || record.notes" class="cert-extra">
              <p v-if="record.vaccine?.scheduleInfo"><strong>接种程序：</strong>{{ record.vaccine.scheduleInfo }}</p>
              <p v-if="record.notes"><strong>接种备注：</strong>{{ record.notes }}</p>
            </div>

            <div class="cert-footer">
              <span>签发日期：{{ formatDate(record.vaccinationTime || record.createTime) }}</span>
              <span>此凭证由智苗云疫苗预约管理系统自动生成，如有疑问请联系接种门诊核实</span>
            </div>
          </div>
        </div>
      </div>
    </main>

    <SiteFooter />
  </div>
</template>

<script setup>
import {onMounted, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {CheckCircle2, Printer, QrCode, ShieldCheck} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import MedicalIllustration from '@/components/MedicalIllustration.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const certRef = ref(null)
const record = ref(null)
const loading = ref(true)

function formatDate(d) {
  return d ? new Date(d).toLocaleDateString('zh-CN', {year: 'numeric', month: 'long', day: 'numeric'}) : ''
}

function formatDateTime(d) {
  return d ? new Date(d).toLocaleString('zh-CN') : ''
}

function maskIdCard(card) {
  if (!card || card.length < 8) return '—'
  return card.substring(0, 3) + '***********' + card.substring(card.length - 4)
}

function maskPhone(phone) {
  if (!phone || phone.length < 7) return '—'
  return phone.substring(0, 3) + '****' + phone.substring(phone.length - 4)
}

function genderText(g) {
  return g === 1 ? '男' : g === 2 ? '女' : '未知'
}

function printCertificate() {
  window.print()
}

async function loadRecord() {
  loading.value = true
  try {
    const res = await api.get(`/vaccination-records/${route.params.id}`)
    record.value = res.data
    if (record.value && record.value.user?.id !== auth.currentUser?.id && !auth.isAdmin) {
      record.value = null
    }
  } catch {
    record.value = null
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  if (!auth.isLoggedIn) {
    router.replace('/')
    return
  }
  loadRecord()
})
</script>

<style scoped>
.certificate-page {
  max-width: 980px;
}

.certificate-actions {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;
  justify-content: flex-end;
}

.certificate {
  background: var(--bg-card);
  border: 2px solid var(--primary-tint);
  border-radius: var(--border-radius-lg);
  padding: 32px;
  box-shadow: var(--box-shadow);
}

.cert-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 20px;
  border-bottom: 1px solid var(--border-color);
  margin-bottom: 24px;
}

.cert-header-left {
  display: flex;
  align-items: center;
  gap: 14px;
}

.cert-emblem {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  color: var(--primary-color);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.cert-header h1 {
  font-size: 1.25rem;
  font-weight: 800;
  color: var(--dark-color);
  margin: 0 0 3px;
}

.cert-subtitle {
  font-size: 0.74rem;
  color: var(--gray-light);
  letter-spacing: 0.04em;
  margin: 0;
}

.cert-header-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.qr-box {
  width: 54px;
  height: 54px;
  border: 1px solid var(--border-color);
  border-radius: 10px;
  background: var(--bg-page);
  color: var(--dark-color);
  display: flex;
  align-items: center;
  justify-content: center;
}

.cert-two-col {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px;
}

.cert-panel {
  background: var(--bg-page);
  border-radius: var(--border-radius);
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.cert-panel h3 {
  font-size: 0.85rem;
  font-weight: 700;
  color: var(--primary-dark);
  margin: 0 0 4px;
}

.cert-row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: 0.84rem;
}

.cert-row span {
  color: var(--gray-light);
  flex-shrink: 0;
}

.cert-row strong {
  color: var(--dark-color);
  text-align: right;
}

.cert-row strong.highlight {
  color: var(--primary-color);
}

.cert-extra {
  margin-top: 16px;
  padding: 12px 16px;
  background: var(--primary-soft);
  border-radius: var(--border-radius-sm);
  font-size: 0.82rem;
  color: var(--ink-secondary);
}

.cert-extra p {
  margin: 2px 0;
}

.cert-footer {
  margin-top: 20px;
  padding-top: 14px;
  border-top: 1px dashed var(--border-color);
  display: flex;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 0.76rem;
  color: var(--gray-light);
}

@media print {
  .no-print, :deep(.site-header), :deep(.site-footer-clean) {
    display: none !important;
  }

  .certificate {
    border: 2px solid #0F172A;
    box-shadow: none;
  }
}

@media (max-width: 720px) {
  .cert-two-col {
    grid-template-columns: 1fr;
  }
}
</style>

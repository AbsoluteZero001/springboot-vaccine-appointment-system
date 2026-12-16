<template>
  <div>
    <SiteHeader active-nav="/dashboard" />

    <main class="homepage-main">
      <div class="container">
        <ModalMessage ref="modalRef" />

        <!-- Loading -->
        <div v-if="loading" class="detail-loading">
          <div class="skeleton-detail">
            <div class="skeleton skeleton-img"></div>
            <div class="skeleton skeleton-title" style="width:60%"></div>
            <div class="skeleton skeleton-sub" style="width:40%"></div>
            <div class="skeleton skeleton-text"></div>
          </div>
        </div>

        <!-- Detail Content -->
        <div v-else-if="vaccine" class="detail-layout">
          <div class="breadcrumb">
            <router-link to="/dashboard">疫苗大厅</router-link>
            <ChevronRight :size="14" class="breadcrumb-sep" />
            <span v-if="vaccine.category">{{ vaccine.category }}</span>
            <ChevronRight v-if="vaccine.category" :size="14" class="breadcrumb-sep" />
            <span class="breadcrumb-current">{{ vaccine.name }}</span>
          </div>

          <div class="detail-main-card">
            <div class="detail-visual-box">
              <img v-if="vaccine.imageUrl" :src="vaccine.imageUrl" :alt="vaccine.name" class="detail-image" />
              <div v-else class="detail-illustration-fallback">
                <div class="detail-icon-tile">
                  <ShieldCheck v-if="detailIllustration === 'shield'" :size="40" />
                  <HeartPulse v-else-if="detailIllustration === 'capsule'" :size="40" />
                  <Syringe v-else :size="40" />
                </div>
                <strong>{{ vaccine.category || '预防接种疫苗' }}</strong>
                <p>{{ vaccine.targetDisease || '科学免疫防护，守护健康屏障' }}</p>
              </div>
            </div>

            <div class="detail-info-section">
              <div class="detail-badges">
                <span v-if="vaccine.category" class="vaccine-badge category">{{ vaccine.category }}</span>
                <span class="status-badge" :class="stockBadgeClass">
                  {{ stockText }}（库存 {{ vaccine.stockQuantity }} 剂）
                </span>
                <span v-if="vaccine.available === false" class="vaccine-badge unavailable">已下架</span>
              </div>

              <h1>{{ vaccine.name }}</h1>

              <div class="detail-price-row">
                <strong class="detail-price" :class="{ free: isFree }">
                  {{ isFree ? '免费' : `¥${Number(vaccine.price).toFixed(0)}` }}
                </strong>
                <span class="price-unit">/ 剂（参考价格，按接种点公示结算）</span>
              </div>

              <div class="detail-specs-grid">
                <div class="spec-box" v-if="vaccine.brand">
                  <span>疫苗品牌</span>
                  <strong>{{ vaccine.brand }}</strong>
                </div>
                <div class="spec-box" v-if="vaccine.manufacturer">
                  <span>生产厂家</span>
                  <strong>{{ vaccine.manufacturer }}</strong>
                </div>
                <div class="spec-box" v-if="vaccine.dosage">
                  <span>剂型 / 规格</span>
                  <strong>{{ vaccine.dosage }}</strong>
                </div>
                <div class="spec-box" v-if="vaccine.technique">
                  <span>制备工艺</span>
                  <strong>{{ vaccine.technique }}</strong>
                </div>
                <div class="spec-box" v-if="vaccine.dosesRequired">
                  <span>接种剂次</span>
                  <strong>全程 {{ vaccine.dosesRequired }} 剂</strong>
                </div>
                <div class="spec-box" v-if="vaccine.ageRange">
                  <span>适用人群</span>
                  <strong>{{ vaccine.ageRange }}</strong>
                </div>
              </div>

              <div v-if="vaccine.scheduleInfo" class="schedule-callout">
                <Clock :size="15" />
                <span>接种程序：{{ vaccine.scheduleInfo }}</span>
              </div>

              <button :disabled="!canBook" class="btn detail-book-btn" @click="openBooking">
                <Calendar :size="16" />
                <span>{{ canBook ? '立即预约接种' : '暂不可约' }}</span>
              </button>
            </div>
          </div>

          <!-- Description & Reviews Split -->
          <div class="detail-bottom-grid">
            <div v-if="vaccine.description" class="card">
              <h3>疫苗介绍与接种说明</h3>
              <p class="detail-desc">{{ vaccine.description }}</p>
            </div>

            <div class="card">
              <div class="reviews-head">
                <h3 style="margin-bottom:0;">接种用户评价 ({{ reviews.length }})</h3>
                <span v-if="reviews.length" class="avg-rating-pill">★ {{ avgRating }} / 5.0</span>
              </div>

              <div v-if="reviews.length === 0" class="empty-reviews">
                <p>暂无用户评价</p>
              </div>
              <div v-else class="reviews-list">
                <div v-for="r in reviews" :key="r.id" class="review-item">
                  <div class="review-header">
                    <span class="review-user">{{ r.user?.nickname || r.user?.username || '匿名用户' }}</span>
                    <span class="review-stars">{{ '★'.repeat(r.rating) }}{{ '☆'.repeat(5 - r.rating) }}</span>
                    <span class="review-date">{{ formatDate(r.createTime) }}</span>
                  </div>
                  <p class="review-content" v-if="r.content">{{ r.content }}</p>
                </div>
              </div>

              <div v-if="canReview" class="review-form">
                <h4>发表评价</h4>
                <div class="star-rating">
                  <button
                    v-for="s in 5"
                    :key="s"
                    type="button"
                    class="star-btn"
                    :class="{ active: s <= reviewRating }"
                    @click="reviewRating = s"
                  >
                    {{ s <= reviewRating ? '★' : '☆' }}
                  </button>
                </div>
                <textarea v-model="reviewContent" class="form-control" placeholder="分享您的接种体验..." rows="3" maxlength="500"></textarea>
                <button class="btn btn-small" style="margin-top:10px;" @click="submitReview" :disabled="submittingReview">提交评价</button>
              </div>
            </div>
          </div>
        </div>

        <!-- Not Found -->
        <div v-else class="empty-state-enhanced">
          <MedicalIllustration type="search" size="md" width="110px" />
          <h3>疫苗未找到</h3>
          <p>该疫苗不存在或已被删除</p>
          <router-link to="/dashboard" class="btn btn-small">返回疫苗大厅</router-link>
        </div>
      </div>
    </main>

    <AppointmentModal
      :vaccine="selectedVaccine"
      :visible="showModal"
      :family-members="familyMembers"
      @booked="handleBooking"
      @close="showModal = false"
    />

    <!-- Verify Modal -->
    <div :class="['modal-overlay', { active: showVerifyModal }]" @click.self="showVerifyModal = false">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><ShieldCheck :size="17" /></span>
            <h3>实名认证</h3>
          </div>
          <button class="modal-close" type="button" @click="showVerifyModal = false"><X :size="16" /></button>
        </div>
        <div class="modal-body">
          <div class="verify-notice">
            <Lock :size="16" />
            <span>预约疫苗需要先完成实名认证，信息仅用于正规接种登记。</span>
          </div>
          <form @submit.prevent="submitVerify">
            <div class="form-group">
              <label>真实姓名 <span class="label-required">*</span></label>
              <input v-model="verifyForm.realName" class="form-control" placeholder="请输入真实姓名" required type="text" maxlength="50" />
            </div>
            <div class="form-group">
              <label>身份证号码 <span class="label-required">*</span></label>
              <input v-model="verifyForm.idCard" class="form-control" placeholder="请输入18位身份证号码" required type="text" maxlength="18" />
            </div>
            <button class="btn" type="submit" style="width:100%;">提交认证</button>
          </form>
        </div>
      </div>
    </div>

    <SiteFooter />
  </div>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {useRoute, useRouter} from 'vue-router'
import {Calendar, ChevronRight, Clock, HeartPulse, Lock, ShieldCheck, Syringe, X} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import MedicalIllustration from '@/components/MedicalIllustration.vue'
import AppointmentModal from '@/components/AppointmentModal.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)

const vaccine = ref(null)
const loading = ref(true)
const reviews = ref([])
const familyMembers = ref([])
const showModal = ref(false)
const showVerifyModal = ref(false)
const selectedVaccine = ref(null)
const canReview = ref(false)
const submittingReview = ref(false)
const reviewRating = ref(5)
const reviewContent = ref('')
const verifyForm = reactive({realName: '', idCard: ''})

const canBook = computed(() => vaccine.value && vaccine.value.stockQuantity > 0 && vaccine.value.available !== false)
const isFree = computed(() => vaccine.value?.price == null || Number(vaccine.value.price) === 0)
const stockText = computed(() =>
  vaccine.value?.stockQuantity > 50 ? '库存充足' : vaccine.value?.stockQuantity > 0 ? '库存紧张' : '已缺货'
)
const stockBadgeClass = computed(() =>
  vaccine.value?.stockQuantity > 50 ? 'status-completed' : vaccine.value?.stockQuantity > 0 ? 'status-warning' : 'status-danger'
)
const detailIllustration = computed(() => {
  const name = (vaccine.value?.name || '').toLowerCase()
  if (name.includes('流感')) return 'capsule'
  if (name.includes('hpv')) return 'shield'
  return 'syringe'
})
const avgRating = computed(() => {
  if (!reviews.value.length) return '5.0'
  const sum = reviews.value.reduce((acc, r) => acc + (r.rating || 5), 0)
  return (sum / reviews.value.length).toFixed(1)
})

function showAlert(msg, type = 'success') {
  modalRef.value?.showModal(msg, type)
}

function formatDate(d) {
  return d ? new Date(d).toLocaleDateString('zh-CN') : ''
}

async function loadVaccine() {
  loading.value = true
  try {
    const res = await api.get(`/vaccines/${route.params.id}`)
    vaccine.value = res.data
    loadReviews()
  } catch {
    vaccine.value = null
  } finally {
    loading.value = false
  }
}

async function loadFamilyMembers() {
  if (!auth.currentUser?.id) return
  try {
    const res = await api.get(`/family-members/user/${auth.currentUser.id}`)
    familyMembers.value = res.data
  } catch { /* silent */ }
}

async function loadReviews() {
  try {
    const res = await api.get(`/reviews/vaccine/${route.params.id}`)
    reviews.value = res.data
    const hasCompleted = reviews.value.some(r => r.user?.id === auth.currentUser?.id)
    if (!hasCompleted && auth.currentUser) {
      try {
        const recordsRes = await api.get(`/vaccination-records/user/${auth.currentUser.id}`)
        canReview.value = recordsRes.data.some(r => r.vaccine?.id === vaccine.value?.id && r.status === 1)
      } catch {
        canReview.value = false
      }
    }
  } catch { /* silent */ }
}

async function submitReview() {
  if (!reviewRating.value) return
  submittingReview.value = true
  try {
    await api.post('/reviews', {
      vaccineId: Number(route.params.id),
      userId: auth.currentUser.id,
      rating: reviewRating.value,
      content: reviewContent.value.trim()
    })
    showAlert('评价提交成功！')
    reviewContent.value = ''
    reviewRating.value = 5
    loadReviews()
  } catch (e) {
    showAlert(e.response?.data?.error || '评价失败', 'error')
  } finally {
    submittingReview.value = false
  }
}

function openBooking() {
  if (!auth.currentUser?.isVerified) {
    showVerifyModal.value = true
    return
  }
  selectedVaccine.value = vaccine.value
  showModal.value = true
}

async function submitVerify() {
  if (!verifyForm.realName.trim() || !verifyForm.idCard.trim()) {
    showAlert('请填写完整的实名信息', 'error')
    return
  }
  try {
    const res = await api.post(`/users/${auth.currentUser.id}/verify`, {
      realName: verifyForm.realName.trim(),
      idCard: verifyForm.idCard.trim()
    })
    if (auth.currentUser) {
      auth.currentUser.isVerified = 1
      auth.currentUser.realName = verifyForm.realName.trim()
      if (res.data.gender != null) auth.currentUser.gender = res.data.gender
      if (res.data.birthday) auth.currentUser.birthday = res.data.birthday
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showAlert('实名认证成功！')
    showVerifyModal.value = false
  } catch (e) {
    showAlert(e.response?.data?.error || '认证失败', 'error')
  }
}

async function handleBooking(appointmentTime, familyMemberId) {
  const date = new Date(appointmentTime)
  if (date.getDay() === 0) {
    showAlert('周日休息，请选择工作日预约', 'error')
    return
  }
  try {
    const payload = {
      userId: auth.currentUser.id,
      vaccineId: vaccine.value.id,
      appointmentTime
    }
    if (familyMemberId) payload.familyMemberId = familyMemberId
    await api.post('/appointments', payload)
    showAlert('预约成功！请按时前往接种')
    showModal.value = false
    loadVaccine()
  } catch (e) {
    showAlert(e.response?.data?.error || '预约失败', 'error')
  }
}

onMounted(() => {
  if (!auth.isLoggedIn) {
    router.replace('/')
    return
  }
  loadVaccine()
  loadFamilyMembers()
})
</script>

<style scoped>
.breadcrumb {
  margin-bottom: 18px;
  font-size: 0.85rem;
  color: var(--gray-light);
  display: flex;
  align-items: center;
  gap: 6px;
}

.breadcrumb a {
  color: var(--primary-color);
  text-decoration: none;
  font-weight: 500;
}

.breadcrumb-current {
  color: var(--dark-color);
  font-weight: 600;
}

.detail-main-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  box-shadow: var(--box-shadow);
  padding: 28px;
  display: grid;
  grid-template-columns: 300px 1fr;
  gap: 28px;
  margin-bottom: 24px;
}

.detail-visual-box {
  background: var(--info-soft);
  border: 1px solid #BAE6FD;
  border-radius: var(--border-radius);
  min-height: 290px;
  padding: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.detail-image {
  max-width: 100%;
  max-height: 250px;
  border-radius: var(--border-radius-sm);
  object-fit: contain;
}

.detail-illustration-fallback {
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
}

.detail-icon-tile {
  width: 84px;
  height: 84px;
  border-radius: 20px;
  background: #FFFFFF;
  color: var(--secondary-color);
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: var(--box-shadow-sm);
}

.detail-illustration-fallback strong {
  font-size: 0.95rem;
  color: var(--dark-color);
}

.detail-illustration-fallback p {
  font-size: 0.8rem;
  color: var(--ink-secondary);
  margin: 0;
}

.detail-info-section {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.detail-badges {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.detail-info-section h1 {
  font-size: 1.45rem;
  font-weight: 800;
  color: var(--dark-color);
  margin: 0;
}

.detail-price-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.detail-price {
  font-size: 1.85rem;
  font-weight: 800;
  color: var(--primary-color);
}

.detail-price.free {
  color: var(--success-color);
}

.price-unit {
  font-size: 0.82rem;
  color: var(--gray-light);
}

.detail-specs-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.spec-box {
  background: var(--bg-page);
  border-radius: var(--border-radius-sm);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.spec-box span {
  font-size: 0.74rem;
  color: var(--gray-light);
}

.spec-box strong {
  font-size: 0.84rem;
  color: var(--dark-color);
}

.schedule-callout {
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius-sm);
  padding: 10px 14px;
  color: var(--primary-dark);
  font-size: 0.84rem;
  display: flex;
  align-items: center;
  gap: 8px;
}

.detail-book-btn {
  height: 44px;
  width: 240px;
}

.detail-bottom-grid {
  display: grid;
  grid-template-columns: 1fr 1.3fr;
  gap: 20px;
  align-items: start;
}

.detail-desc {
  font-size: 0.9rem;
  color: var(--ink-secondary);
  line-height: 1.75;
  margin: 0;
}

.reviews-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}

.avg-rating-pill {
  background: var(--warning-soft);
  color: var(--warning-color);
  font-size: 0.78rem;
  font-weight: 700;
  padding: 4px 10px;
  border-radius: 999px;
}

.reviews-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.review-item {
  background: var(--bg-page);
  border-radius: var(--border-radius-sm);
  padding: 12px 14px;
}

.review-header {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 4px;
}

.review-user {
  font-weight: 600;
  font-size: 0.85rem;
}

.review-stars {
  color: var(--warning-color);
  font-size: 0.82rem;
}

.review-date {
  margin-left: auto;
  font-size: 0.75rem;
  color: var(--gray-light);
}

.review-content {
  margin: 0;
  font-size: 0.84rem;
  color: var(--ink-secondary);
}

.empty-reviews {
  color: var(--gray-light);
  font-size: 0.86rem;
}

.review-form {
  margin-top: 16px;
  padding-top: 16px;
  border-top: 1px solid var(--border-subtle);
}

.star-rating {
  display: flex;
  gap: 4px;
  margin: 8px 0 10px;
}

.star-btn {
  border: none;
  background: transparent;
  font-size: 1.3rem;
  color: #CBD5E1;
  cursor: pointer;
}

.star-btn.active {
  color: var(--warning-color);
}

.verify-notice {
  background: var(--warning-soft);
  border: 1px solid #FDE68A;
  border-radius: var(--border-radius-sm);
  padding: 10px 12px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 0.82rem;
  color: #92400E;
  margin-bottom: 16px;
}

.skeleton-detail {
  background: var(--bg-card);
  border-radius: var(--border-radius-lg);
  padding: 28px;
  border: 1px solid var(--border-color);
}

.skeleton-detail .skeleton { height: 18px; margin-bottom: 12px; }
.skeleton-detail .skeleton-img { height: 240px; }

@media (max-width: 900px) {
  .detail-main-card,
  .detail-bottom-grid {
    grid-template-columns: 1fr;
  }

  .detail-specs-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .detail-book-btn {
    width: 100%;
  }
}
</style>

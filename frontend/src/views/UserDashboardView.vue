<template>
  <div>
    <SiteHeader active-nav="/dashboard" />

    <main class="homepage-main">
      <div class="container">
        <ModalMessage ref="modalRef" />

        <!-- Compact Light Welcome Banner -->
        <div class="dashboard-banner-enhanced">
          <div class="banner-content">
            <div class="banner-text">
              <h2>
                <span>欢迎回来，{{ auth.currentUser?.nickname || auth.currentUser?.username || '用户' }}</span>
                <span v-if="auth.currentUser?.isVerified === 1" class="verify-pill verified">
                  <CheckCircle2 :size="13" /> 已实名认证
                </span>
                <button
                  v-else
                  type="button"
                  class="verify-pill unverified"
                  @click="showVerifyModal = true"
                >
                  <ShieldCheck :size="13" /> 待实名认证（点击认证）
                </button>
              </h2>
              <p class="banner-subtitle">
                <Calendar :size="14" />
                <span>{{ today }}</span>
                <span>·</span>
                <span>实时查看在库疫苗并预约合适接种时段</span>
              </p>
            </div>

            <div class="banner-stats">
              <div class="banner-stat-card">
                <div class="stat-icon-box teal">
                  <Syringe :size="18" />
                </div>
                <div class="banner-stat-info">
                  <h3>{{ allVaccines.length }}</h3>
                  <p>可用疫苗</p>
                </div>
              </div>
              <div class="banner-stat-card">
                <div class="stat-icon-box sky">
                  <Tag :size="18" />
                </div>
                <div class="banner-stat-info">
                  <h3>{{ categories.length }}</h3>
                  <p>免疫分类</p>
                </div>
              </div>
            </div>
          </div>
        </div>

        <!-- Compact Smart Filter Toolbar (Replaces 26-pill wall) -->
        <div class="smart-filter-card">
          <div class="filter-top-row">
            <div class="search-box-clean">
              <Search :size="16" class="search-icon" />
              <input
                v-model="searchKeyword"
                placeholder="搜索疫苗名称、生产品牌或预防疾病..."
                type="text"
              />
              <button v-if="searchKeyword" type="button" class="search-clear" @click="searchKeyword = ''">
                <X :size="13" />
              </button>
            </div>

            <div class="filter-right-controls">
              <button
                type="button"
                :class="['stock-toggle-btn', { active: inStockOnly }]"
                @click="inStockOnly = !inStockOnly"
              >
                <Check v-if="inStockOnly" :size="14" />
                <span>仅看有货疫苗</span>
              </button>

              <div class="sort-select-wrap">
                <SlidersHorizontal :size="14" class="sort-icon" />
                <select v-model="sortBy" class="sort-select" aria-label="排序方式">
                  <option value="default">默认排序</option>
                  <option value="price-asc">价格由低到高</option>
                  <option value="price-desc">价格由高到低</option>
                  <option value="stock-desc">库存充足优先</option>
                </select>
              </div>
            </div>
          </div>

          <div class="filter-bottom-row">
            <div class="category-pills-row">
              <button
                type="button"
                :class="['cat-pill', { active: activeCategory === 'all' }]"
                @click="filterByCategory('all')"
              >
                全部疫苗
              </button>
              <button
                v-for="cat in visibleCategories"
                :key="cat"
                type="button"
                :class="['cat-pill', { active: activeCategory === cat }]"
                @click="filterByCategory(cat)"
              >
                {{ cat }}
              </button>
            </div>

            <div v-if="extraCategories.length > 0" class="more-cat-wrap">
              <button
                type="button"
                :class="['more-cat-btn', { active: showMoreCategories || isExtraCategoryActive }]"
                @click="showMoreCategories = !showMoreCategories"
              >
                <span>{{ isExtraCategoryActive ? activeCategory : `更多分类 (${extraCategories.length})` }}</span>
                <ChevronDown :size="14" :class="{ rotated: showMoreCategories }" />
              </button>
            </div>
          </div>

          <div v-if="showMoreCategories && extraCategories.length > 0" class="extra-categories-drawer">
            <button
              v-for="cat in extraCategories"
              :key="cat"
              type="button"
              :class="['cat-pill', { active: activeCategory === cat }]"
              @click="selectExtraCategory(cat)"
            >
              {{ cat }}
            </button>
          </div>
        </div>

        <!-- Skeleton Loading -->
        <div v-if="isLoading" class="vaccine-grid-modern">
          <div v-for="i in 6" :key="'sk-' + i" class="skeleton-card">
            <div class="skeleton-card-header">
              <div class="skeleton skeleton-badge"></div>
              <div class="skeleton skeleton-badge" style="width:76px"></div>
            </div>
            <div class="skeleton" style="height:102px;width:100%;"></div>
            <div class="skeleton skeleton-title"></div>
            <div class="skeleton skeleton-subtitle"></div>
            <div class="skeleton-specs">
              <div class="skeleton skeleton-spec"></div>
              <div class="skeleton skeleton-spec"></div>
              <div class="skeleton skeleton-spec"></div>
            </div>
            <div class="skeleton-card-footer">
              <div class="skeleton skeleton-stock"></div>
              <div class="skeleton skeleton-btn"></div>
            </div>
          </div>
        </div>

        <!-- Vaccine Grid -->
        <div v-else-if="filteredVaccines.length" class="vaccine-grid-modern">
          <VaccineCard
            v-for="(vaccine, index) in filteredVaccines"
            :key="vaccine.id"
            :vaccine="vaccine"
            :stagger-index="index"
            @book="openBooking"
          />
        </div>

        <div v-else class="empty-state-enhanced">
          <MedicalIllustration type="search" size="md" width="110px" />
          <h3>未找到匹配的疫苗</h3>
          <p>请尝试其他搜索关键词或重置筛选条件</p>
          <button type="button" class="btn btn-small" @click="resetFilters">重置筛选</button>
        </div>
      </div>
    </main>

    <!-- Real-Name Verification Modal -->
    <div :class="['modal-overlay', { active: showVerifyModal }]" @click.self="showVerifyModal = false">
      <div class="modal-enhanced verify-modal">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><ShieldCheck :size="17" /></span>
            <h3>实名认证</h3>
          </div>
          <button class="modal-close" type="button" @click="showVerifyModal = false" title="关闭">
            <X :size="16" />
          </button>
        </div>
        <div class="modal-body">
          <div class="verify-notice">
            <Lock :size="18" class="notice-icon" />
            <div>
              <strong>预约疫苗需要先完成实名认证</strong>
              <p>根据《疫苗管理法》规定，接种疫苗须实名登记。您提交的信息仅用于正规医疗机构疫苗接种登记，不会对外泄露。</p>
            </div>
          </div>
          <form @submit.prevent="submitVerify">
            <div class="form-group">
              <label>真实姓名 <span class="label-required">*</span></label>
              <input v-model="verifyForm.realName" class="form-control" placeholder="请输入真实姓名" required type="text" maxlength="50" />
            </div>
            <div class="form-group">
              <label>身份证号码 <span class="label-required">*</span></label>
              <input v-model="verifyForm.idCard" class="form-control" placeholder="请输入18位身份证号码" required type="text" maxlength="18" />
              <p class="verify-hint">格式：前6位地区码 + 8位出生日期 + 3位顺序码 + 1位校验码</p>
            </div>
            <button class="btn" type="submit" style="width:100%;">提交认证</button>
          </form>
        </div>
      </div>
    </div>

    <!-- Appointment Modal -->
    <AppointmentModal
      :vaccine="selectedVaccine"
      :visible="showModal"
      :family-members="familyMembers"
      @booked="handleBooking"
      @close="showModal = false"
    />

    <SiteFooter />
  </div>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import {
  Calendar,
  Check,
  CheckCircle2,
  ChevronDown,
  Lock,
  Search,
  ShieldCheck,
  SlidersHorizontal,
  Syringe,
  Tag,
  X
} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import MedicalIllustration from '@/components/MedicalIllustration.vue'
import VaccineCard from '@/components/VaccineCard.vue'
import AppointmentModal from '@/components/AppointmentModal.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)

const today = new Date().toLocaleDateString('zh-CN', {year: 'numeric', month: 'long', day: 'numeric', weekday: 'long'})
const allVaccines = ref([])
const activeCategory = ref('all')
const searchKeyword = ref('')
const inStockOnly = ref(false)
const sortBy = ref('default')
const showMoreCategories = ref(false)
const showModal = ref(false)
const showVerifyModal = ref(false)
const selectedVaccine = ref(null)
const isLoading = ref(true)
const familyMembers = ref([])

const verifyForm = reactive({
  realName: '',
  idCard: ''
})

const PRIMARY_CAT_LIMIT = 7

const categories = computed(() => {
  return [...new Set(allVaccines.value.map(v => v.category).filter(Boolean))]
})

const visibleCategories = computed(() => categories.value.slice(0, PRIMARY_CAT_LIMIT))
const extraCategories = computed(() => categories.value.slice(PRIMARY_CAT_LIMIT))
const isExtraCategoryActive = computed(() => extraCategories.value.includes(activeCategory.value))

const filteredVaccines = computed(() => {
  let result = [...allVaccines.value]
  if (activeCategory.value !== 'all') {
    result = result.filter(v => v.category === activeCategory.value)
  }
  if (inStockOnly.value) {
    result = result.filter(v => (v.stockQuantity || 0) > 0 && v.available !== false)
  }
  const kw = searchKeyword.value.trim().toLowerCase()
  if (kw) {
    result = result.filter(v =>
      (v.name || '').toLowerCase().includes(kw) ||
      (v.brand || '').toLowerCase().includes(kw) ||
      (v.targetDisease || '').toLowerCase().includes(kw) ||
      (v.category || '').toLowerCase().includes(kw)
    )
  }
  if (sortBy.value === 'price-asc') {
    result.sort((a, b) => Number(a.price || 0) - Number(b.price || 0))
  } else if (sortBy.value === 'price-desc') {
    result.sort((a, b) => Number(b.price || 0) - Number(a.price || 0))
  } else if (sortBy.value === 'stock-desc') {
    result.sort((a, b) => Number(b.stockQuantity || 0) - Number(a.stockQuantity || 0))
  }
  return result
})

function filterByCategory(cat) {
  activeCategory.value = cat
}

function selectExtraCategory(cat) {
  activeCategory.value = cat
  showMoreCategories.value = false
}

function resetFilters() {
  activeCategory.value = 'all'
  searchKeyword.value = ''
  inStockOnly.value = false
  sortBy.value = 'default'
  showMoreCategories.value = false
}

function showAlert(message, type = 'success') {
  modalRef.value?.showModal(message, type)
}

async function loadVaccines() {
  isLoading.value = true
  try {
    const response = await api.get('/vaccines/available')
    allVaccines.value = response.data
  } catch {
    showAlert('加载疫苗数据失败', 'error')
  } finally {
    setTimeout(() => {
      isLoading.value = false
    }, 250)
  }
}

function openBooking(vaccine) {
  if (!auth.currentUser?.isVerified) {
    showVerifyModal.value = true
    return
  }
  selectedVaccine.value = vaccine
  showModal.value = true
}

async function submitVerify() {
  if (!verifyForm.realName.trim() || !verifyForm.idCard.trim()) {
    showAlert('请填写完整的实名信息', 'error')
    return
  }
  try {
    const response = await api.post(`/users/${auth.currentUser.id}/verify`, {
      realName: verifyForm.realName.trim(),
      idCard: verifyForm.idCard.trim()
    })
    if (auth.currentUser) {
      auth.currentUser.isVerified = 1
      auth.currentUser.realName = verifyForm.realName.trim()
      auth.currentUser.idCard = verifyForm.idCard.trim()
      if (response.data.gender != null) auth.currentUser.gender = response.data.gender
      if (response.data.birthday) auth.currentUser.birthday = response.data.birthday
      localStorage.setItem('user', JSON.stringify(auth.currentUser))
    }
    showAlert('实名认证成功！现在可以预约疫苗了', 'success')
    showVerifyModal.value = false
    verifyForm.realName = ''
    verifyForm.idCard = ''
  } catch (error) {
    showAlert(error.response?.data?.error || '实名认证失败', 'error')
  }
}

async function handleBooking(appointmentTime, familyMemberId) {
  if (!selectedVaccine.value) return
  const date = new Date(appointmentTime)
  if (date.getDay() === 0) {
    showAlert('周日休息，请选择工作日预约', 'error')
    return
  }
  try {
    const payload = {
      userId: auth.currentUser.id,
      vaccineId: selectedVaccine.value.id,
      appointmentTime
    }
    if (familyMemberId) payload.familyMemberId = familyMemberId
    await api.post('/appointments', payload)
    showAlert('预约成功！请按时前往接种', 'success')
    showModal.value = false
    await loadVaccines()
  } catch (error) {
    const msg = error.response?.data?.error || error.response?.data?.message || '预约失败，请稍后重试'
    showAlert(msg, 'error')
  }
}

async function loadFamilyMembers() {
  try {
    const res = await api.get(`/family-members/user/${auth.currentUser.id}`)
    familyMembers.value = res.data
  } catch { /* silent */ }
}

onMounted(() => {
  if (!auth.isUser) {
    router.replace('/')
    return
  }
  loadVaccines()
  loadFamilyMembers()
})
</script>

<style scoped>
.verify-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 0.75rem;
  font-weight: 600;
  font-family: inherit;
}

.verify-pill.verified {
  background: var(--success-soft);
  color: var(--success-color);
}

.verify-pill.unverified {
  background: var(--warning-soft);
  color: var(--warning-color);
  border: 1px solid #FDE68A;
  cursor: pointer;
}

.stat-icon-box {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.stat-icon-box.teal { background: var(--primary-soft); color: var(--primary-color); }
.stat-icon-box.sky { background: var(--info-soft); color: var(--info-color); }

/* Smart Filter Card */
.smart-filter-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 16px 20px;
  margin-bottom: 22px;
  box-shadow: var(--box-shadow-sm);
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.filter-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.search-box-clean {
  position: relative;
  flex: 1;
  min-width: 260px;
  max-width: 500px;
}

.search-box-clean .search-icon {
  position: absolute;
  left: 13px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--gray-light);
  pointer-events: none;
}

.search-box-clean input {
  width: 100%;
  height: 40px;
  padding: 0 36px 0 38px;
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-sm);
  background: var(--bg-page);
  color: var(--dark-color);
  font-size: 0.875rem;
  font-family: inherit;
  transition: var(--transition-fast);
}

.search-box-clean input:focus {
  outline: none;
  border-color: var(--primary-color);
  background: var(--bg-card);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.1);
}

.search-clear {
  position: absolute;
  right: 10px;
  top: 50%;
  transform: translateY(-50%);
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: none;
  background: var(--border-color);
  color: var(--ink-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.filter-right-controls {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.stock-toggle-btn {
  height: 38px;
  padding: 0 13px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--ink-secondary);
  font-size: 0.82rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  transition: var(--transition-fast);
}

.stock-toggle-btn.active {
  background: var(--primary-soft);
  border-color: var(--primary-tint);
  color: var(--primary-dark);
  font-weight: 600;
}

.sort-select-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
}

.sort-icon {
  position: absolute;
  left: 11px;
  color: var(--gray-light);
  pointer-events: none;
}

.sort-select {
  height: 38px;
  padding: 0 14px 0 32px;
  border-radius: var(--border-radius-sm);
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--ink-secondary);
  font-size: 0.82rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
}

.filter-bottom-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.category-pills-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  flex: 1;
}

.cat-pill {
  padding: 6px 14px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--ink-secondary);
  font-size: 0.8rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  white-space: nowrap;
  transition: var(--transition-fast);
}

.cat-pill:hover {
  border-color: var(--primary-tint);
  color: var(--primary-color);
}

.cat-pill.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  font-weight: 600;
}

.more-cat-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 13px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-subtle);
  color: var(--ink-secondary);
  font-size: 0.8rem;
  font-weight: 600;
  font-family: inherit;
  cursor: pointer;
  white-space: nowrap;
}

.more-cat-btn.active {
  background: var(--primary-soft);
  border-color: var(--primary-tint);
  color: var(--primary-dark);
}

.more-cat-btn svg {
  transition: transform 0.2s ease;
}

.more-cat-btn svg.rotated {
  transform: rotate(180deg);
}

.extra-categories-drawer {
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.verify-modal {
  max-width: 460px;
}

.verify-notice {
  background: var(--warning-soft);
  border: 1px solid #FDE68A;
  border-radius: var(--border-radius-sm);
  padding: 12px 14px;
  margin-bottom: 18px;
  display: flex;
  gap: 10px;
  font-size: 0.82rem;
  color: #92400E;
  line-height: 1.55;
}

.verify-notice strong {
  display: block;
  margin-bottom: 2px;
}

.verify-notice p {
  margin: 0;
}

.verify-notice .notice-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.verify-hint {
  font-size: 0.74rem;
  color: var(--gray-light);
  margin-top: 5px;
}

@media (max-width: 720px) {
  .search-box-clean {
    max-width: 100%;
    width: 100%;
  }
}
</style>

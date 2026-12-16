<template>
  <AdminLayout title="疫苗库管理">
    <template #actions>
      <button type="button" class="btn btn-sm" @click="openAddDrawer">
        <Plus :size="16" /> 新增疫苗
      </button>
    </template>

    <LoadingOverlay :message="loadingMsg" />
    <ModalMessage ref="modalRef" />

    <!-- Summary Strip -->
    <section class="summary-grid">
      <div class="summary-card">
        <div class="summary-icon icon-teal"><Syringe :size="18" /></div>
        <div>
          <div class="summary-label">疫苗总品种</div>
          <div class="summary-value tabular-nums">{{ vaccines.length }}</div>
        </div>
      </div>

      <div class="summary-card">
        <div class="summary-icon icon-green"><CheckCircle2 :size="18" /></div>
        <div>
          <div class="summary-label">在架可预约</div>
          <div class="summary-value tabular-nums">{{ availableCount }}</div>
        </div>
      </div>

      <div class="summary-card">
        <div class="summary-icon icon-amber"><AlertTriangle :size="18" /></div>
        <div>
          <div class="summary-label">低库存预警 (≤10)</div>
          <div class="summary-value tabular-nums">{{ lowStockCount }}</div>
        </div>
      </div>
    </section>

    <!-- Table Card -->
    <section class="panel-card">
      <div class="toolbar">
        <div class="toolbar-search">
          <Search :size="15" class="search-icon" />
          <input
            v-model.trim="searchKeyword"
            type="text"
            class="toolbar-input"
            placeholder="搜索疫苗名称、品牌、生产厂商或预防疾病..."
          />
        </div>

        <div class="toolbar-filters">
          <select v-model="selectedCategory" class="filter-select" aria-label="按分类筛选">
            <option value="">全部分类</option>
            <option v-for="cat in categories" :key="cat" :value="cat">{{ cat }}</option>
          </select>

          <select v-model="stockFilter" class="filter-select" aria-label="按状态与库存筛选">
            <option value="all">全部状态</option>
            <option value="available">仅看在架</option>
            <option value="unavailable">仅看已下架</option>
            <option value="low">低库存预警 (≤10)</option>
          </select>
        </div>
      </div>

      <div v-if="filteredVaccines.length === 0" class="empty-state">
        <Syringe :size="36" class="empty-icon" />
        <p class="empty-title">暂无符合条件的疫苗数据</p>
        <p class="empty-desc">可以调整筛选条件，或点击右上角“新增疫苗”录入新苗种。</p>
      </div>

      <div v-else class="table-scroll">
        <table class="clinical-table">
          <thead>
            <tr>
              <th>疫苗信息</th>
              <th>分类与工艺</th>
              <th>规格与适用人群</th>
              <th>单价</th>
              <th>库存余量</th>
              <th>上架状态</th>
              <th class="th-right">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="v in filteredVaccines" :key="v.id">
              <td>
                <div class="vaccine-info-cell">
                  <div class="vaccine-thumb">
                    <img v-if="v.imageUrl" :src="v.imageUrl" :alt="v.name" />
                    <Syringe v-else :size="18" />
                  </div>
                  <div>
                    <div class="cell-strong">{{ v.name }}</div>
                    <div class="cell-sub">{{ v.brand || v.manufacturer || '标准供应' }}</div>
                  </div>
                </div>
              </td>
              <td>
                <span class="pill pill-neutral">{{ v.category || '常规疫苗' }}</span>
                <div v-if="v.technique" class="cell-sub">{{ v.technique }}</div>
              </td>
              <td>
                <div class="spec-main">{{ specLabel(v) }}</div>
                <div class="cell-sub">{{ v.ageRange || '全年龄段按医嘱' }}</div>
              </td>
              <td class="price-cell tabular-nums">¥{{ Number(v.price || 0).toFixed(2) }}</td>
              <td>
                <div class="stock-cell">
                  <div class="stock-top">
                    <span :class="['stock-num tabular-nums', { 'low-stock': (v.stockQuantity ?? 0) <= 10 }]">
                      {{ v.stockQuantity ?? 0 }} 支
                    </span>
                  </div>
                  <div class="stock-track">
                    <div
                      class="stock-fill"
                      :class="{ low: (v.stockQuantity ?? 0) <= 10, empty: (v.stockQuantity ?? 0) <= 0 }"
                      :style="{ width: `${stockPercent(v.stockQuantity)}%` }"
                    ></div>
                  </div>
                </div>
              </td>
              <td>
                <span :class="['status-pill', v.available ? 'status-on' : 'status-off']">
                  {{ v.available ? '已上架' : '已下架' }}
                </span>
              </td>
              <td>
                <div class="row-actions">
                  <button type="button" class="icon-btn" title="编辑" @click="openEditModal(v.id)">
                    <Pencil :size="15" />
                    <span>编辑</span>
                  </button>
                  <button
                    type="button"
                    class="icon-btn"
                    @click="toggleAvailability(v.id, v.available)"
                  >
                    {{ v.available ? '下架' : '上架' }}
                  </button>
                  <button
                    type="button"
                    class="icon-btn danger"
                    title="删除"
                    @click="openDeleteModal(v)"
                  >
                    <Trash2 :size="15" />
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Slide-Over Add Vaccine Drawer -->
    <Teleport to="body">
      <div v-if="addDrawerOpen" class="drawer-overlay" @click.self="closeAddDrawer">
        <aside class="drawer-panel" role="dialog" aria-label="新增疫苗">
          <div class="drawer-head">
            <div class="drawer-title">
              <div class="drawer-icon"><Syringe :size="18" /></div>
              <div>
                <h3>新增疫苗品种</h3>
                <p>填写疫苗基础信息、库存与接种说明</p>
              </div>
            </div>
            <button type="button" class="dialog-close" aria-label="关闭抽屉" @click="closeAddDrawer">
              <X :size="18" />
            </button>
          </div>

          <form class="drawer-body" @submit.prevent="submitAdd">
            <div class="form-grid-2">
              <div class="form-group span-2">
                <label>疫苗名称 *</label>
                <input v-model.trim="addForm.name" class="form-control" required placeholder="例如：九价人乳头瘤病毒疫苗" />
              </div>

              <div class="form-group">
                <label>所属分类 *</label>
                <input v-model.trim="addForm.category" class="form-control" required placeholder="例如：HPV疫苗 / 流感疫苗" />
              </div>

              <div class="form-group">
                <label>单价 (¥) *</label>
                <input v-model.number="addForm.price" class="form-control" type="number" min="0" step="0.01" required placeholder="如：1318.00" />
              </div>

              <div class="form-group">
                <label>品牌名称</label>
                <input v-model.trim="addForm.brand" class="form-control" placeholder="如：佳达修9" />
              </div>

              <div class="form-group">
                <label>生产厂商</label>
                <input v-model.trim="addForm.manufacturer" class="form-control" placeholder="如：默沙东" />
              </div>

              <div class="form-group">
                <label>技术路线</label>
                <input v-model.trim="addForm.technique" class="form-control" placeholder="如：重组蛋白 / 灭活" />
              </div>

              <div class="form-group">
                <label>单剂规格</label>
                <input v-model.trim="addForm.dosage" class="form-control" placeholder="如：0.5ml/支" />
              </div>

              <div class="form-group">
                <label>建议剂次</label>
                <input v-model.number="addForm.dosesRequired" class="form-control" type="number" min="1" placeholder="如：3" />
              </div>

              <div class="form-group">
                <label>适用年龄</label>
                <input v-model.trim="addForm.ageRange" class="form-control" placeholder="如：9-45岁女性" />
              </div>

              <div class="form-group span-2">
                <label>预防疾病</label>
                <input v-model.trim="addForm.targetDisease" class="form-control" placeholder="如：高危型HPV感染引起的宫颈病变" />
              </div>

              <div class="form-group">
                <label>初始库存数量 *</label>
                <input v-model.number="addForm.stockQuantity" class="form-control" type="number" min="0" required />
              </div>

              <div class="form-group checkbox-cell">
                <label class="checkbox-label">
                  <input v-model="addForm.available" type="checkbox" />
                  <span>录入后立即上架开放预约</span>
                </label>
              </div>

              <div class="form-group span-2">
                <label>接种程序与间隔说明</label>
                <input v-model.trim="addForm.scheduleInfo" class="form-control" placeholder="如：第0、2、6月各接种1剂" />
              </div>

              <div class="form-group span-2">
                <label>疫苗详细说明</label>
                <textarea v-model.trim="addForm.description" class="form-control" rows="3" placeholder="注意事项、禁忌症或临床介绍..."></textarea>
              </div>

              <div class="form-group span-2">
                <label>疫苗展示图（可选）</label>
                <div class="upload-box" @click="triggerAddFileInput">
                  <input ref="addFileInputRef" type="file" accept="image/*" style="display:none" @change="onAddImageChange" />
                  <img v-if="addImagePreview" :src="addImagePreview" alt="预览" class="upload-preview" />
                  <div v-else class="upload-hint">
                    <Upload :size="20" />
                    <span>点击上传疫苗封面图</span>
                  </div>
                </div>
                <button v-if="addImagePreview" type="button" class="clear-img-btn" @click="clearAddImage">移除图片</button>
              </div>
            </div>

            <div class="drawer-foot">
              <button type="button" class="btn btn-outline" @click="closeAddDrawer">取消</button>
              <button type="submit" class="btn" :disabled="submitting">
                {{ submitting ? '正在保存...' : '确认新增疫苗' }}
              </button>
            </div>
          </form>
        </aside>
      </div>
    </Teleport>

    <!-- Delete Confirmation Dialog -->
    <Teleport to="body">
      <div v-if="deleteDialog.visible" class="dialog-overlay" @click.self="deleteDialog.visible = false">
        <div class="dialog-card">
          <div class="dialog-head">
            <h3>确认删除疫苗</h3>
            <button type="button" class="dialog-close" aria-label="关闭" @click="deleteDialog.visible = false">
              <X :size="18" />
            </button>
          </div>
          <div class="dialog-body">
            <p class="dialog-desc">
              确认永久删除 <strong>{{ deleteDialog.target?.name }}</strong> 吗？若该疫苗已有历史预约订单，建议优先改为“下架”以保留历史档案。
            </p>
          </div>
          <div class="dialog-foot">
            <button type="button" class="btn btn-outline btn-sm" @click="deleteDialog.visible = false">取消</button>
            <button type="button" class="btn btn-danger btn-sm" :disabled="submitting" @click="confirmDelete">
              {{ submitting ? '删除中...' : '确认删除' }}
            </button>
          </div>
        </div>
      </div>
    </Teleport>

    <!-- Existing Edit Modal -->
    <VaccineEditModal
      :vaccine="editingVaccine"
      :visible="editModalVisible"
      @close="editModalVisible = false"
      @saved="handleEditSave"
    />
  </AdminLayout>
</template>

<script setup>
import {computed, onMounted, reactive, ref} from 'vue'
import {AlertTriangle, CheckCircle2, Pencil, Plus, Search, Syringe, Trash2, Upload, X} from 'lucide-vue-next'
import AdminLayout from '@/components/AdminLayout.vue'
import LoadingOverlay from '@/components/LoadingOverlay.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import VaccineEditModal from '@/components/VaccineEditModal.vue'
import api from '@/services/api'

const vaccines = ref([])
const searchKeyword = ref('')
const selectedCategory = ref('')
const stockFilter = ref('all')
const loadingMsg = ref('正在加载疫苗库...')
const submitting = ref(false)
const modalRef = ref(null)

const addDrawerOpen = ref(false)
const addFileInputRef = ref(null)
const addImageFile = ref(null)
const addImagePreview = ref(null)

const editModalVisible = ref(false)
const editingVaccine = ref(null)

const deleteDialog = reactive({
  visible: false,
  target: null
})

const addForm = reactive({
  name: '',
  price: null,
  category: '',
  brand: '',
  dosage: '',
  technique: '',
  dosesRequired: null,
  ageRange: '',
  targetDisease: '',
  manufacturer: '',
  scheduleInfo: '',
  description: '',
  stockQuantity: 100,
  available: true
})

const categories = computed(() => {
  const set = new Set()
  vaccines.value.forEach((v) => {
    if (v.category) set.add(v.category)
  })
  return Array.from(set)
})

const availableCount = computed(() => vaccines.value.filter((v) => v.available).length)
const lowStockCount = computed(() => vaccines.value.filter((v) => (v.stockQuantity ?? 0) <= 10).length)

const filteredVaccines = computed(() => {
  const kw = searchKeyword.value.toLowerCase()
  return vaccines.value.filter((v) => {
    if (selectedCategory.value && v.category !== selectedCategory.value) return false
    if (stockFilter.value === 'available' && !v.available) return false
    if (stockFilter.value === 'unavailable' && v.available) return false
    if (stockFilter.value === 'low' && (v.stockQuantity ?? 0) > 10) return false
    if (!kw) return true
    return [v.name, v.brand, v.manufacturer, v.targetDisease, v.category]
      .filter(Boolean)
      .some((field) => String(field).toLowerCase().includes(kw))
  })
})

function specLabel(v) {
  const parts = []
  if (v.dosage) parts.push(v.dosage)
  if (v.dosesRequired) parts.push(`${v.dosesRequired}剂`)
  return parts.length ? parts.join(' · ') : '标准规格'
}

function stockPercent(qty) {
  const n = Number(qty || 0)
  if (n <= 0) return 0
  return Math.min(100, Math.round((n / 200) * 100))
}

function resetAddForm() {
  Object.assign(addForm, {
    name: '',
    price: null,
    category: '',
    brand: '',
    dosage: '',
    technique: '',
    dosesRequired: null,
    ageRange: '',
    targetDisease: '',
    manufacturer: '',
    scheduleInfo: '',
    description: '',
    stockQuantity: 100,
    available: true
  })
  clearAddImage()
}

function openAddDrawer() {
  addDrawerOpen.value = true
}

function closeAddDrawer() {
  addDrawerOpen.value = false
}

function triggerAddFileInput() {
  addFileInputRef.value?.click()
}

function onAddImageChange(e) {
  const file = e.target?.files?.[0]
  if (!file || !file.type.startsWith('image/')) return
  addImageFile.value = file
  const reader = new FileReader()
  reader.onload = (ev) => {
    addImagePreview.value = ev.target?.result || null
  }
  reader.readAsDataURL(file)
}

function clearAddImage() {
  addImageFile.value = null
  addImagePreview.value = null
  if (addFileInputRef.value) addFileInputRef.value.value = ''
}

async function loadVaccines() {
  try {
    const response = await api.get('/vaccines')
    vaccines.value = Array.isArray(response.data) ? response.data : []
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '疫苗数据加载失败', 'error')
  }
}

async function submitAdd() {
  if (submitting.value) return
  submitting.value = true
  try {
    const response = await api.post('/vaccines', {...addForm})
    const newVaccine = response.data
    if (addImageFile.value && newVaccine?.id) {
      const formData = new FormData()
      formData.append('file', addImageFile.value)
      await api.post(`/vaccines/${newVaccine.id}/upload-image`, formData, {
        headers: {'Content-Type': 'multipart/form-data'}
      })
    }
    modalRef.value?.showModal('新增疫苗成功', 'success')
    resetAddForm()
    closeAddDrawer()
    await loadVaccines()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '新增疫苗失败', 'error')
  } finally {
    submitting.value = false
  }
}

async function openEditModal(vaccineId) {
  try {
    const response = await api.get(`/vaccines/${vaccineId}`)
    editingVaccine.value = response.data
    editModalVisible.value = true
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '获取疫苗详情失败', 'error')
  }
}

async function handleEditSave(data, imageFile) {
  const editVaccineId = editingVaccine.value?.id
  if (!editVaccineId) return
  try {
    await api.put(`/vaccines/${editVaccineId}`, data)
    if (imageFile) {
      const formData = new FormData()
      formData.append('file', imageFile)
      await api.post(`/vaccines/${editVaccineId}/upload-image`, formData, {
        headers: {'Content-Type': 'multipart/form-data'}
      })
    }
    editModalVisible.value = false
    modalRef.value?.showModal('疫苗信息已更新', 'success')
    await loadVaccines()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '更新疫苗失败', 'error')
  }
}

async function toggleAvailability(vaccineId, current) {
  try {
    await api.patch(`/vaccines/${vaccineId}/availability`, {available: !current})
    modalRef.value?.showModal(!current ? '疫苗已上架' : '疫苗已下架', 'success')
    await loadVaccines()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '切换上架状态失败', 'error')
  }
}

function openDeleteModal(vaccine) {
  deleteDialog.target = vaccine
  deleteDialog.visible = true
}

async function confirmDelete() {
  if (!deleteDialog.target || submitting.value) return
  submitting.value = true
  try {
    await api.delete(`/vaccines/${deleteDialog.target.id}`)
    deleteDialog.visible = false
    deleteDialog.target = null
    modalRef.value?.showModal('疫苗已删除', 'success')
    await loadVaccines()
  } catch (err) {
    modalRef.value?.showModal(err.response?.data?.message || '删除失败，可能存在关联订单', 'error')
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  loadVaccines()
})
</script>

<style scoped>
.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 20px;
}

.summary-card {
  display: flex;
  align-items: center;
  gap: 14px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: 16px 20px;
  transition: var(--transition);
}

.summary-card:hover {
  transform: translateY(-3px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.summary-icon {
  width: 42px;
  height: 42px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: transform 0.2s ease;
}

.summary-card:hover .summary-icon {
  transform: scale(1.08);
}

.icon-teal {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.icon-green {
  background: var(--success-soft);
  color: var(--success-color);
}

.icon-amber {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.summary-label {
  font-size: 0.82rem;
  color: var(--text-sub);
  font-weight: 500;
}

.summary-value {
  font-size: 1.55rem;
  font-weight: 800;
  color: var(--text-main);
  line-height: 1.2;
}

.panel-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  overflow: hidden;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
  background: var(--bg-page);
}

.toolbar-search {
  position: relative;
  flex: 1;
  min-width: 240px;
  max-width: 380px;
}

.search-icon {
  position: absolute;
  left: 12px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--text-muted);
}

.toolbar-input {
  width: 100%;
  height: 38px;
  padding: 0 12px 0 36px;
  border: 1px solid var(--border-color);
  border-radius: 8px;
  background: var(--bg-card);
  font-size: 0.875rem;
  color: var(--text-main);
}

.toolbar-input:focus {
  outline: none;
  border-color: var(--primary-color);
}

.toolbar-filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-select {
  height: 38px;
  padding: 0 12px;
  border: 1px solid var(--border-color);
  border-radius: 8px;
  background: var(--bg-card);
  color: var(--text-main);
  font-size: 0.875rem;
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

.th-right {
  text-align: right !important;
}

.clinical-table td {
  padding: 14px 16px;
  border-bottom: 1px solid var(--border-color);
  vertical-align: middle;
}

.clinical-table tbody tr:last-child td {
  border-bottom: none;
}

.clinical-table tbody tr:hover {
  background: #f8fafc;
}

.vaccine-info-cell {
  display: flex;
  align-items: center;
  gap: 12px;
}

.vaccine-thumb {
  width: 40px;
  height: 40px;
  border-radius: 9px;
  background: var(--primary-soft);
  color: var(--primary-color);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  flex-shrink: 0;
}

.vaccine-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.cell-strong {
  font-weight: 600;
  color: var(--text-main);
}

.cell-sub {
  margin-top: 2px;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.spec-main {
  color: var(--text-main);
  font-weight: 500;
}

.price-cell {
  font-weight: 700;
  color: var(--primary-color);
  white-space: nowrap;
}

.stock-cell {
  min-width: 110px;
}

.stock-num {
  font-size: 0.84rem;
  font-weight: 600;
  color: var(--text-main);
}

.stock-num.low-stock {
  color: var(--danger-color);
}

.stock-track {
  margin-top: 5px;
  width: 100%;
  height: 6px;
  border-radius: 999px;
  background: var(--bg-subtle);
  overflow: hidden;
}

.stock-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--primary-color);
}

.stock-fill.low {
  background: var(--warning-color);
}

.stock-fill.empty {
  background: var(--danger-color);
}

.pill {
  display: inline-flex;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.75rem;
  font-weight: 600;
}

.pill-neutral {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.status-pill {
  display: inline-flex;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 0.76rem;
  font-weight: 600;
}

.status-on {
  background: var(--success-soft);
  color: var(--success-color);
}

.status-off {
  background: var(--bg-subtle);
  color: var(--text-muted);
}

.row-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}

.icon-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border-radius: 7px;
  border: 1px solid var(--border-color);
  background: var(--bg-card);
  color: var(--text-sub);
  font-size: 0.8rem;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.15s ease;
}

.icon-btn:hover {
  border-color: var(--primary-color);
  color: var(--primary-color);
}

.icon-btn.danger:hover {
  border-color: var(--danger-color);
  background: var(--danger-soft);
  color: var(--danger-color);
}

.empty-state {
  padding: 54px 20px;
  text-align: center;
  color: var(--text-muted);
}

.empty-icon {
  opacity: 0.5;
  margin-bottom: 8px;
}

.empty-title {
  margin: 0 0 4px;
  font-weight: 600;
  color: var(--text-sub);
}

.empty-desc {
  margin: 0;
  font-size: 0.84rem;
}

/* Slide-over Drawer */
.drawer-overlay {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(3px);
  display: flex;
  justify-content: flex-end;
  z-index: 1150;
}

.drawer-panel {
  width: min(560px, 100vw);
  height: 100vh;
  background: var(--bg-card);
  border-left: 1px solid var(--border-color);
  display: flex;
  flex-direction: column;
  box-shadow: -12px 0 40px rgba(15, 23, 42, 0.16);
}

.drawer-head {
  padding: 18px 22px;
  border-bottom: 1px solid var(--border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.drawer-title {
  display: flex;
  align-items: center;
  gap: 12px;
}

.drawer-icon {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: var(--primary-soft);
  color: var(--primary-color);
  display: flex;
  align-items: center;
  justify-content: center;
}

.drawer-title h3 {
  margin: 0;
  font-size: 1.05rem;
  font-weight: 700;
  color: var(--text-main);
}

.drawer-title p {
  margin: 2px 0 0;
  font-size: 0.8rem;
  color: var(--text-muted);
}

.drawer-body {
  padding: 20px 22px;
  overflow-y: auto;
  flex: 1;
}

.form-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.span-2 {
  grid-column: span 2;
}

.checkbox-cell {
  display: flex;
  align-items: flex-end;
  padding-bottom: 8px;
}

.checkbox-label {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  margin: 0;
  font-size: 0.88rem;
  color: var(--text-main);
}

.checkbox-label input {
  width: 16px;
  height: 16px;
  accent-color: var(--primary-color);
}

.upload-box {
  border: 1.5px dashed var(--border-color);
  border-radius: 10px;
  padding: 16px;
  text-align: center;
  cursor: pointer;
  background: var(--bg-page);
  transition: border-color 0.15s ease;
}

.upload-box:hover {
  border-color: var(--primary-color);
}

.upload-preview {
  max-height: 120px;
  border-radius: 8px;
  object-fit: contain;
}

.upload-hint {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  color: var(--text-muted);
  font-size: 0.84rem;
}

.clear-img-btn {
  margin-top: 6px;
  border: none;
  background: transparent;
  color: var(--danger-color);
  font-size: 0.8rem;
  cursor: pointer;
}

.drawer-foot {
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid var(--border-color);
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

/* Delete Dialog */
.dialog-overlay {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(3px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  z-index: 1200;
}

.dialog-card {
  width: 100%;
  max-width: 420px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  overflow: hidden;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.2);
}

.dialog-head {
  padding: 16px 20px;
  border-bottom: 1px solid var(--border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.dialog-head h3 {
  margin: 0;
  font-size: 1rem;
  font-weight: 700;
}

.dialog-close {
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  padding: 4px;
}

.dialog-body {
  padding: 18px 20px;
}

.dialog-desc {
  margin: 0;
  font-size: 0.9rem;
  color: var(--text-sub);
  line-height: 1.55;
}

.dialog-foot {
  padding: 14px 20px;
  background: var(--bg-page);
  border-top: 1px solid var(--border-color);
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

@media (max-width: 900px) {
  .summary-grid {
    grid-template-columns: 1fr;
  }

  .form-grid-2 {
    grid-template-columns: 1fr;
  }

  .span-2 {
    grid-column: span 1;
  }
}
</style>

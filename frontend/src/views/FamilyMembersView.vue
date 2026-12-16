<template>
  <div>
    <SiteHeader active-nav="/family" />

    <main class="homepage-main">
      <div class="container">
        <ModalMessage ref="modalRef" />

        <div class="card">
          <div class="family-section-header">
            <div>
              <h2 style="margin-bottom:4px;">家庭成员管理</h2>
              <p style="margin:0; font-size:0.84rem; color:var(--gray-light);">
                绑定亲属信息后，可在疫苗预约弹窗一键切换为家人代约接种
              </p>
            </div>
            <button class="btn btn-small" @click="openFamilyAdd">
              <Plus :size="15" /> 添加家庭成员
            </button>
          </div>

          <div v-if="familyLoading" style="text-align:center;padding:28px;">
            <div class="loading"></div>
          </div>
          <div v-else-if="familyMembers.length === 0" class="family-empty">
            <Users :size="36" style="color:var(--gray-light);margin-bottom:10px;" />
            <p>暂无家庭成员，添加后可为其预约接种</p>
          </div>
          <div v-else class="family-grid">
            <div v-for="m in familyMembers" :key="m.id" class="family-card">
              <div class="family-card-top">
                <div class="family-card-body">
                  <div class="family-avatar">{{ (m.name || '?')[0] }}</div>
                  <div class="family-details">
                    <strong>{{ m.name }}</strong>
                    <span v-if="m.idCard">{{ maskIdCard(m.idCard) }}</span>
                  </div>
                </div>
                <span v-if="m.relationship" class="family-rel">{{ m.relationship }}</span>
              </div>

              <div class="family-meta">
                <span v-if="m.phone">手机：{{ maskPhone(m.phone) }}</span>
                <span v-if="m.remark"> · {{ m.remark }}</span>
              </div>

              <div class="family-card-actions">
                <router-link to="/dashboard" class="quick-book-link">
                  为其预约疫苗 <ArrowRight :size="13" />
                </router-link>
                <div class="btn-pair">
                  <button class="btn btn-outline btn-small" @click="openFamilyEdit(m)">编辑</button>
                  <button class="btn btn-danger btn-small" @click="deleteFamilyMember(m.id)">删除</button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </main>

    <!-- Family Member Modal -->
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
              <label>身份证号 <span class="label-required">*</span></label>
              <input v-model="familyForm.idCard" class="form-control" required placeholder="请输入身份证号" maxlength="18" />
            </div>
            <div class="form-group">
              <label>手机号 <span class="label-required">*</span></label>
              <input v-model="familyForm.phone" class="form-control" required placeholder="请输入手机号" maxlength="20" />
            </div>
            <div class="form-group">
              <label>备注</label>
              <input v-model="familyForm.remark" class="form-control" placeholder="选填（如：子女 / 父母）" maxlength="500" />
            </div>
            <button class="btn" type="submit" style="width:100%;margin-top:4px;">
              {{ editingFamily ? '保存修改' : '确认添加' }}
            </button>
          </form>
        </div>
      </div>
    </div>

    <SiteFooter />
  </div>
</template>

<script setup>
import {onMounted, reactive, ref} from 'vue'
import {useRouter} from 'vue-router'
import {ArrowRight, Plus, Users, X} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import {useAuthStore} from '@/stores/auth'
import api from '@/services/api'

const router = useRouter()
const auth = useAuthStore()
const modalRef = ref(null)

const familyMembers = ref([])
const familyLoading = ref(false)
const showFamilyModal = ref(false)
const editingFamily = ref(null)
const emptyFamilyForm = () => ({name: '', idCard: '', phone: '', remark: ''})
const familyForm = reactive(emptyFamilyForm())

function showAlert(message, type = 'success') {
  modalRef.value?.showModal(message, type)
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
  familyForm.idCard = member.idCard || ''
  familyForm.phone = member.phone || ''
  familyForm.remark = member.remark || ''
  showFamilyModal.value = true
}

async function saveFamilyMember() {
  if (!familyForm.name.trim()) {
    showAlert('请填写姓名', 'error')
    return
  }
  if (!familyForm.idCard.trim()) {
    showAlert('请填写身份证号', 'error')
    return
  }
  if (!familyForm.phone.trim()) {
    showAlert('请填写手机号', 'error')
    return
  }
  try {
    const data = {
      userId: auth.currentUser.id,
      name: familyForm.name.trim(),
      idCard: familyForm.idCard.trim(),
      phone: familyForm.phone.trim(),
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
  loadFamilyMembers()
})
</script>

<style scoped>
.family-section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 20px;
}

.family-empty {
  text-align: center;
  padding: 40px 20px;
  color: var(--gray-light);
  font-size: 0.9rem;
}

.family-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.family-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  box-shadow: var(--box-shadow-sm);
  transition: var(--transition);
}

.family-card:hover {
  transform: translateY(-4px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.family-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.family-card-body {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.family-avatar {
  width: 42px;
  height: 42px;
  border-radius: 50%;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  color: var(--primary-color);
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: var(--transition);
}

.family-card:hover .family-avatar {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  transform: scale(1.06);
}

.family-details {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.family-details strong {
  color: var(--dark-color);
  font-size: 0.95rem;
}

.family-details span {
  color: var(--gray-light);
  font-size: 0.76rem;
}

.family-rel {
  background: var(--primary-soft);
  color: var(--primary-dark);
  font-size: 0.72rem;
  font-weight: 600;
  padding: 3px 10px;
  border-radius: 999px;
}

.family-meta {
  font-size: 0.8rem;
  color: var(--ink-secondary);
}

.family-card-actions {
  padding-top: 12px;
  border-top: 1px solid var(--border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.quick-book-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 0.8rem;
  font-weight: 600;
  color: var(--primary-color);
  text-decoration: none;
  transition: color 0.15s ease;
}

.quick-book-link svg {
  transition: transform 0.2s ease;
}

.quick-book-link:hover svg {
  transform: translateX(3px);
}

.btn-pair {
  display: flex;
  gap: 6px;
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
}
</style>

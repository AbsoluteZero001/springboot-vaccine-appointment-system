<template>
  <div :class="['edit-modal', { active: visible }]" @click.self="$emit('close')">
    <div class="edit-modal-content">
      <div class="edit-modal-header">
        <div class="modal-header-left">
          <span class="modal-header-icon"><Syringe :size="17" /></span>
          <h3>编辑疫苗档案</h3>
        </div>
        <button class="modal-close" type="button" @click="$emit('close')" title="关闭">
          <X :size="16" />
        </button>
      </div>
      <div class="edit-modal-body">
        <form @submit.prevent="handleSubmit">
          <div class="form-section-label">基本信息</div>
          <div class="form-group">
            <label>疫苗名称 <span class="label-required">*</span></label>
            <input v-model="form.name" class="form-control" required type="text" />
          </div>
          <div class="form-row">
            <div class="form-group">
              <label>分类</label>
              <input v-model="form.category" class="form-control" type="text" />
            </div>
            <div class="form-group">
              <label>品牌</label>
              <input v-model="form.brand" class="form-control" type="text" />
            </div>
          </div>
          <div class="form-row-3">
            <div class="form-group">
              <label>剂量规格</label>
              <input v-model="form.dosage" class="form-control" type="text" />
            </div>
            <div class="form-group">
              <label>制作工艺</label>
              <input v-model="form.technique" class="form-control" type="text" />
            </div>
            <div class="form-group">
              <label>剂次</label>
              <input v-model.number="form.dosesRequired" class="form-control" min="1" type="number" />
            </div>
          </div>
          <div class="form-row">
            <div class="form-group">
              <label>适用人群</label>
              <input v-model="form.ageRange" class="form-control" type="text" />
            </div>
            <div class="form-group">
              <label>预防疾病</label>
              <input v-model="form.targetDisease" class="form-control" type="text" />
            </div>
          </div>
          <div class="form-group">
            <label>生产厂家</label>
            <input v-model="form.manufacturer" class="form-control" type="text" />
          </div>

          <div class="form-section-label">详细信息</div>
          <div class="form-group">
            <label>接种时间安排</label>
            <textarea v-model="form.scheduleInfo" class="form-control" rows="2"></textarea>
          </div>
          <div class="form-group">
            <label>疫苗简介</label>
            <textarea v-model="form.description" class="form-control" rows="2"></textarea>
          </div>

          <div class="form-section-label">库存、价格与图片</div>
          <div class="form-row-3">
            <div class="form-group">
              <label>库存数量 <span class="label-required">*</span></label>
              <input v-model.number="form.stockQuantity" class="form-control" min="0" required type="number" />
            </div>
            <div class="form-group">
              <label>价格 (¥)</label>
              <input v-model.number="form.price" class="form-control" min="0" step="0.01" type="number" placeholder="如：128.00" />
            </div>
            <div class="form-group" style="display:flex; align-items:center; gap:10px; padding-top:26px;">
              <input id="editAvailable" v-model="form.available" style="width:17px;height:17px;accent-color:var(--primary-color);" type="checkbox" />
              <label for="editAvailable" style="margin:0; cursor:pointer;">上架可用</label>
            </div>
          </div>

          <div class="form-group">
            <label>疫苗图片</label>
            <div class="image-upload-area" @click="triggerFileInput">
              <input ref="fileInputRef" accept="image/*" style="display:none" type="file" @change="onImageSelected" />
              <img v-if="imagePreview" :src="imagePreview" alt="预览" class="image-preview-thumb" />
              <div v-else class="image-upload-placeholder">
                <Upload :size="24" />
                <span>点击上传或更换疫苗图片</span>
              </div>
            </div>
            <button v-if="imagePreview" class="btn-remove-image" type="button" @click.stop="removeImage">移除图片</button>
          </div>

          <div class="modal-footer-actions">
            <button class="btn btn-outline" type="button" @click="$emit('close')">取消</button>
            <button class="btn" type="submit">保存修改</button>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>

<script setup>
import {reactive, ref, watch} from 'vue'
import {Syringe, Upload, X} from 'lucide-vue-next'

const props = defineProps({
  visible: { type: Boolean, required: true },
  vaccine: { type: Object, default: null }
})

const emit = defineEmits(['close', 'saved'])

const fileInputRef = ref(null)
const selectedImageFile = ref(null)
const imagePreview = ref(null)

const form = reactive({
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
  stockQuantity: 0,
  available: true
})

watch(
  () => props.vaccine,
  (v) => {
    selectedImageFile.value = null
    imagePreview.value = null
    if (fileInputRef.value) fileInputRef.value.value = ''
    if (v) {
      form.name = v.name || ''
      form.price = v.price != null ? v.price : null
      form.category = v.category || ''
      form.brand = v.brand || ''
      form.dosage = v.dosage || ''
      form.technique = v.technique || ''
      form.dosesRequired = v.dosesRequired || null
      form.ageRange = v.ageRange || ''
      form.targetDisease = v.targetDisease || ''
      form.manufacturer = v.manufacturer || ''
      form.scheduleInfo = v.scheduleInfo || ''
      form.description = v.description || ''
      form.stockQuantity = v.stockQuantity || 0
      form.available = v.available
      if (v.imageUrl) imagePreview.value = v.imageUrl
    }
  }
)

function triggerFileInput() {
  fileInputRef.value?.click()
}

function onImageSelected(e) {
  const input = e.target
  if (input.files && input.files[0]) {
    const file = input.files[0]
    if (!file.type.startsWith('image/')) return
    selectedImageFile.value = file
    const reader = new FileReader()
    reader.onload = (ev) => {
      imagePreview.value = ev.target?.result
    }
    reader.readAsDataURL(file)
  }
}

function removeImage() {
  selectedImageFile.value = null
  if (fileInputRef.value) fileInputRef.value.value = ''
  imagePreview.value = props.vaccine?.imageUrl || null
}

function handleSubmit() {
  emit('saved', {...form}, selectedImageFile.value)
}
</script>

<style scoped>
.modal-footer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
}
</style>

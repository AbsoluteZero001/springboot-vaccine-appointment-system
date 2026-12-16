<template>
  <div>
    <SiteHeader />
    <main class="homepage-main">
      <div class="container">
        <div class="page-hero-clean">
          <div>
            <span class="hero-eyebrow">VACCINATION GUIDE · 预约流程</span>
            <h1>预约接种流程指南</h1>
            <p>六步完成从实名建档到获取官方电子接种凭证的全流程</p>
          </div>
          <router-link to="/dashboard" class="btn">
            <span>前往预约大厅</span>
            <ArrowRight :size="16" />
          </router-link>
        </div>

        <div class="steps-grid">
          <div class="step-card" v-for="(step, i) in steps" :key="step.title">
            <div class="step-number">{{ String(i + 1).padStart(2, '0') }}</div>
            <div class="step-content">
              <h3>{{ step.title }}</h3>
              <p>{{ step.desc }}</p>
            </div>
          </div>
        </div>

        <div class="faq-card">
          <h2>常见问题解答 (FAQ)</h2>
          <div class="faq-list">
            <div
              class="faq-item"
              :class="{ open: faq.open }"
              v-for="faq in faqs"
              :key="faq.q"
            >
              <button type="button" class="faq-q" @click="faq.open = !faq.open">
                <span>{{ faq.q }}</span>
                <ChevronDown v-if="faq.open" :size="17" class="faq-arrow" />
                <ChevronRight v-else :size="17" class="faq-arrow" />
              </button>
              <div class="faq-a" v-show="faq.open">{{ faq.a }}</div>
            </div>
          </div>
        </div>
      </div>
    </main>
    <SiteFooter />
  </div>
</template>

<script setup>
import {reactive} from 'vue'
import {ArrowRight, ChevronDown, ChevronRight} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'

const steps = [
  {
    title: '注册并实名认证',
    desc: '使用邮箱注册账号后，在预约前提交真实姓名与身份证号完成实名建档，信息仅用于正规接种登记。'
  },
  {
    title: '筛选目标疫苗',
    desc: '在疫苗大厅按分类或关键词检索疫苗，核对制作工艺、剂次、适用年龄与实时库存余量。'
  },
  {
    title: '选择接种人与时段',
    desc: '支持本人或已绑定的家庭成员代约，选择就诊日期并点选半小时精确接种时段。'
  },
  {
    title: '确认订单与支付',
    desc: '预约成功后在「我的预约」完成在线支付即锁定名额；国家免疫规划免费疫苗无需支付。'
  },
  {
    title: '按时到场核验',
    desc: '按照预约时段携带本人身份证前往接种点，家属预约需由家属本人携带证件到场。'
  },
  {
    title: '获取电子凭证',
    desc: '接种完成后管理员生成接种记录，在「我的预约」可随时查看并打印官方电子接种凭证。'
  }
]

const faqs = reactive([
  {
    q: '周日可以预约接种吗？',
    a: '周日为系统休诊日，不开放预约。周一至周六正常开放预约，周六仅开放上午 08:00 - 11:30 时段。',
    open: true
  },
  {
    q: '预约后可以改期或取消吗？',
    a: '在预约时间前，可以在「我的预约」页面申请改期或取消预约。取消后锁定的疫苗库存会自动释放。',
    open: false
  },
  {
    q: '可以为老人或孩子代约接种吗？',
    a: '可以。先在「家庭成员」页面添加家属信息（姓名、关系、身份证号、手机号），然后在预约弹窗直接切换接种对象即可。',
    open: false
  },
  {
    q: '忘记按时接种会怎样？',
    a: '预约时段过后未到场的，系统会自动标记为「未到场」并释放库存，如需接种请重新预约。',
    open: false
  },
  {
    q: '如何查看和打印电子接种凭证？',
    a: '在「我的预约」页面切换到「已完成接种记录」或下方记录列表，点击「查看凭证」即可查看或一键打印。',
    open: false
  },
  {
    q: '系统显示的疫苗价格是最终价格吗？',
    a: '系统中显示的价格为参考价格，实际费用以接种门诊公示为准。部分国家免疫规划疫苗享受免费接种。',
    open: false
  }
])
</script>

<style scoped>
.page-hero-clean {
  background: linear-gradient(125deg, #F0FDFA 0%, #FFFFFF 55%, #E0F2FE 100%);
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius-lg);
  padding: 28px 32px;
  margin-bottom: 28px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 20px;
  flex-wrap: wrap;
}

.hero-eyebrow {
  display: block;
  font-size: 0.74rem;
  font-weight: 700;
  color: var(--primary-color);
  letter-spacing: 0.06em;
  margin-bottom: 4px;
}

.page-hero-clean h1 {
  font-size: 1.65rem;
  font-weight: 800;
  color: var(--dark-color);
  margin: 0 0 6px;
}

.page-hero-clean p {
  font-size: 0.9rem;
  color: var(--ink-secondary);
  margin: 0;
}

.steps-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 28px;
}

.step-card {
  position: relative;
  overflow: hidden;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius);
  padding: 20px;
  display: flex;
  align-items: flex-start;
  gap: 14px;
  box-shadow: var(--box-shadow-sm);
  transition: var(--transition);
}

.step-card:hover {
  transform: translateY(-4px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.step-number {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  color: var(--primary-color);
  font-weight: 800;
  font-size: 0.9rem;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: var(--transition);
}

.step-card:hover .step-number {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  transform: scale(1.08);
  box-shadow: 0 6px 14px rgba(15, 118, 110, 0.24);
}

.step-content h3 {
  font-size: 0.98rem;
  font-weight: 700;
  color: var(--dark-color);
  margin: 0 0 6px;
}

.step-content p {
  font-size: 0.82rem;
  color: var(--ink-secondary);
  line-height: 1.65;
  margin: 0;
}

.faq-card {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 26px 28px;
  box-shadow: var(--box-shadow);
}

.faq-card h2 {
  font-size: 1.15rem;
  font-weight: 700;
  color: var(--dark-color);
  margin: 0 0 16px;
}

.faq-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.faq-item {
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-sm);
  background: var(--bg-page);
  transition: var(--transition-fast);
}

.faq-item:hover {
  border-color: var(--primary-tint);
  background: #FFFFFF;
}

.faq-item.open {
  background: var(--primary-soft);
  border-color: var(--primary-tint);
}

.faq-q {
  width: 100%;
  padding: 14px 18px;
  background: transparent;
  border: none;
  font-family: inherit;
  font-size: 0.92rem;
  font-weight: 600;
  color: var(--dark-color);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  cursor: pointer;
  text-align: left;
}

.faq-arrow {
  color: var(--gray-light);
  flex-shrink: 0;
}

.faq-item.open .faq-arrow {
  color: var(--primary-color);
}

.faq-a {
  padding: 0 18px 14px;
  font-size: 0.85rem;
  color: var(--ink-secondary);
  line-height: 1.65;
}

@media (max-width: 960px) {
  .steps-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .steps-grid {
    grid-template-columns: 1fr;
  }
}
</style>

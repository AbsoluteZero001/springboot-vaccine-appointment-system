<template>
  <div class="news-showcase" @mouseenter="pauseAutoPlay" @mouseleave="startAutoPlay">
    <!-- Main Featured Slide Card -->
    <div class="news-featured-card">
      <div class="news-featured-top">
        <div class="news-meta-left">
          <span :class="['news-pill', activeSlide.tagClass]">{{ activeSlide.tag }}</span>
          <span class="news-source-text">{{ activeSlide.source }} · {{ activeSlide.date }}</span>
        </div>
        <div class="news-dots">
          <button
            v-for="(slide, index) in slides"
            :key="slide.title"
            type="button"
            :class="['news-dot', { active: currentSlide === index }]"
            :title="slide.title"
            @click="goToSlide(index)"
          ></button>
        </div>
      </div>

      <div class="news-featured-body">
        <h3>{{ activeSlide.title }}</h3>
        <p>{{ activeSlide.desc }}</p>
      </div>

      <div class="news-featured-footer">
        <span class="news-origin">来源：{{ activeSlide.sourceFull }}</span>
        <div class="news-footer-actions">
          <div class="news-arrows">
            <button type="button" class="arrow-btn" title="上一条" @click="prevSlide">
              <ChevronLeft :size="15" />
            </button>
            <button type="button" class="arrow-btn" title="下一条" @click="nextSlide">
              <ChevronRight :size="15" />
            </button>
          </div>
          <router-link to="/news" class="read-more-link">
            阅读详情 <ArrowRight :size="14" />
          </router-link>
        </div>
      </div>
    </div>

    <!-- Side Quick Headlines -->
    <div class="news-side-list">
      <button
        v-for="(slide, index) in sideSlides"
        :key="slide.title"
        type="button"
        :class="['news-side-item', { active: currentSlide === slide.originalIndex }]"
        @click="goToSlide(slide.originalIndex)"
      >
        <div class="side-item-top">
          <span :class="['news-pill', slide.tagClass]">{{ slide.tag }}</span>
          <span class="side-item-meta">{{ slide.source }} · {{ slide.date }}</span>
        </div>
        <p class="side-item-title">{{ slide.title }}</p>
      </button>
    </div>
  </div>
</template>

<script setup>
import {computed, onMounted, onUnmounted, ref} from 'vue'
import {ArrowRight, ChevronLeft, ChevronRight} from 'lucide-vue-next'

const slides = [
  {
    tag: '热点公告',
    tagClass: 'hot',
    title: '新冠疫苗加强针接种工作通知',
    desc: '根据国家卫健委最新部署，即日起全面开展新冠疫苗加强针有序接种。建议已完成基础免疫满 6 个月的 18 岁以上人群尽早在线预约，系统支持查询各接种点实时余苗并提前提醒。',
    date: '2026-04-27',
    source: '国家卫健委',
    sourceFull: '国家卫生健康委员会免疫规划司'
  },
  {
    tag: '提醒',
    tagClass: 'new',
    title: '2026 秋冬季四价流感疫苗预约已全面开放',
    desc: '2026 年度流感疫苗预约接种已全面开放。老人、儿童及慢性病患者为重点推荐人群，建议在流感季来临前完成接种。',
    date: '2026-04-26',
    source: '疾控中心',
    sourceFull: '中国疾病预防控制中心'
  },
  {
    tag: '关注',
    tagClass: 'info',
    title: '九价 HPV 疫苗扩龄至 9-45 岁，支持家属代约',
    desc: '九价 HPV 疫苗接种年龄已正式扩展至 9-45 岁女性，建议适龄人群尽早预约，可在系统内按半小时精确锁定时段。',
    date: '2026-04-25',
    source: '药监局',
    sourceFull: '国家药品监督管理局'
  },
  {
    tag: '科普',
    tagClass: 'new',
    title: '儿童国家免疫规划疫苗接种时间表须知',
    desc: '按照国家免疫规划程序，儿童需按时完成卡介苗、乙肝疫苗、脊髓灰质炎疫苗等免费疫苗接种，家长可在线绑定成员代约。',
    date: '2026-04-24',
    source: '中国疾控',
    sourceFull: '中国疾控中心免疫规划中心'
  },
  {
    tag: '科普',
    tagClass: 'warn',
    title: '重组带状疱疹疫苗适用 50 岁以上人群，保护效力超 90%',
    desc: '重组带状疱疹疫苗适用于 50 岁及以上成人，临床保护效力超过 90%，建议中老年人积极接种预防带状疱疹后神经痛。',
    date: '2026-04-23',
    source: '健康报',
    sourceFull: '健康报科普专栏'
  }
]

const currentSlide = ref(0)
let autoPlayInterval = null

const activeSlide = computed(() => slides[currentSlide.value])

const sideSlides = computed(() =>
  slides
    .map((s, idx) => ({ ...s, originalIndex: idx }))
    .filter((s) => s.originalIndex !== currentSlide.value)
    .slice(0, 3)
)

function nextSlide() {
  currentSlide.value = (currentSlide.value + 1) % slides.length
}

function prevSlide() {
  currentSlide.value = (currentSlide.value - 1 + slides.length) % slides.length
}

function goToSlide(index) {
  currentSlide.value = index
  resetAutoPlay()
}

function startAutoPlay() {
  if (autoPlayInterval) clearInterval(autoPlayInterval)
  autoPlayInterval = setInterval(nextSlide, 3200)
}

function pauseAutoPlay() {
  if (autoPlayInterval) {
    clearInterval(autoPlayInterval)
    autoPlayInterval = null
  }
}

function resetAutoPlay() {
  pauseAutoPlay()
  startAutoPlay()
}

onMounted(() => startAutoPlay())
onUnmounted(() => pauseAutoPlay())
</script>

<style scoped>
.news-showcase {
  display: grid;
  grid-template-columns: 1.35fr 1fr;
  gap: 18px;
  margin-bottom: 12px;
}

.news-featured-card {
  position: relative;
  overflow: hidden;
  background: linear-gradient(180deg, #FFFFFF 0%, #FAFCFC 100%);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 24px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 18px;
  box-shadow: var(--box-shadow);
  transition: var(--transition);
}

.news-featured-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
}

.news-featured-card:hover {
  transform: translateY(-3px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.news-featured-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.news-meta-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.news-pill {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 0.72rem;
  font-weight: 600;
}

.news-pill.hot { background: var(--primary-soft); color: var(--primary-dark); }
.news-pill.new { background: var(--success-soft); color: var(--success-color); }
.news-pill.info { background: var(--info-soft); color: var(--info-color); }
.news-pill.warn { background: var(--warning-soft); color: var(--warning-color); }

.news-source-text,
.side-item-meta {
  font-size: 0.76rem;
  color: var(--gray-light);
}

.news-dots {
  display: flex;
  align-items: center;
  gap: 5px;
}

.news-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  border: none;
  background: var(--border-color);
  cursor: pointer;
  padding: 0;
  transition: all 0.2s ease;
}

.news-dot.active {
  width: 18px;
  background: var(--primary-color);
}

.news-featured-body h3 {
  font-size: 1.18rem;
  font-weight: 700;
  color: var(--dark-color);
  margin-bottom: 10px;
  line-height: 1.4;
}

.news-featured-body p {
  font-size: 0.88rem;
  color: var(--ink-secondary);
  line-height: 1.7;
  margin: 0;
}

.news-featured-footer {
  padding-top: 14px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.news-origin {
  font-size: 0.76rem;
  color: var(--gray-light);
}

.news-footer-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}

.news-arrows {
  display: flex;
  gap: 6px;
}

.arrow-btn {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--ink-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: var(--transition-fast);
}

.arrow-btn:hover {
  border-color: var(--primary-color);
  color: var(--primary-color);
  background: var(--primary-soft);
}

.read-more-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 0.84rem;
  font-weight: 600;
  color: var(--primary-color);
  text-decoration: none;
}

.read-more-link:hover {
  color: var(--primary-dark);
}

.read-more-link svg {
  transition: transform 0.2s ease;
}

.read-more-link:hover svg {
  transform: translateX(4px);
}

.news-side-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.news-side-item {
  text-align: left;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-left: 3px solid transparent;
  border-radius: var(--border-radius);
  padding: 15px 16px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-family: inherit;
  transition: var(--transition);
}

.news-side-item:hover {
  border-color: var(--primary-tint);
  border-left-color: var(--primary-color);
  background: linear-gradient(90deg, var(--primary-soft) 0%, #FFFFFF 100%);
  transform: translateX(4px);
  box-shadow: var(--box-shadow-sm);
}

.side-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.side-item-title {
  margin: 0;
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--dark-color);
  line-height: 1.45;
}

@media (max-width: 960px) {
  .news-showcase {
    grid-template-columns: 1fr;
  }
}
</style>

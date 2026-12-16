<template>
  <div>
    <SiteHeader />
    <main class="homepage-main">
      <div class="container">
        <div class="page-hero-clean">
          <div class="page-hero-copy">
            <span class="hero-eyebrow">PUBLIC HEALTH BULLETIN · 疫苗科普</span>
            <h1>疫苗资讯与科普专栏</h1>
            <p>了解权威免疫政策更新、最新获批适应症与重点季节防控建议</p>
          </div>
          <div class="filter-pills">
            <button
              v-for="tag in filterTags"
              :key="tag"
              type="button"
              :class="['tag-filter-btn', { active: activeTag === tag }]"
              @click="activeTag = tag"
            >
              {{ tag }}
            </button>
          </div>
        </div>

        <div class="news-grid">
          <article class="news-card" v-for="item in filteredNews" :key="item.title">
            <div class="news-card-banner" :class="item.theme">
              <span class="news-tag">{{ item.tag }}</span>
              <div class="news-icon-box">
                <component :is="item.icon" :size="24" />
              </div>
            </div>
            <div class="news-card-body">
              <h3>{{ item.title }}</h3>
              <p>{{ item.summary }}</p>
              <div class="news-card-foot">
                <span class="news-date">{{ item.date }}</span>
                <span class="news-source">{{ item.source }}</span>
              </div>
            </div>
          </article>
        </div>
      </div>
    </main>
    <SiteFooter />
  </div>
</template>

<script setup>
import {computed, ref} from 'vue'
import {Globe, HeartPulse, ShieldCheck, Syringe, Users} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'

const activeTag = ref('全部资讯')

const newsItems = [
  {
    icon: HeartPulse,
    theme: 'teal',
    tag: '流感防控',
    title: '2026年流感疫苗接种指南发布',
    summary: '中国疾控中心发布最新流感疫苗接种技术指南，建议重点人群在 10 月底前完成接种，优先推荐四价流感疫苗。',
    date: '2026-05-20',
    source: '中国疾控中心'
  },
  {
    icon: ShieldCheck,
    theme: 'sky',
    tag: 'HPV疫苗',
    title: '九价HPV疫苗男性适应症获批',
    summary: '国家药监局正式批准九价 HPV 疫苗用于 9-26 岁男性接种，可预防肛门癌、生殖器疣等相关疾病，支持在线统一预约。',
    date: '2026-05-15',
    source: '国家药监局'
  },
  {
    icon: Users,
    theme: 'green',
    tag: '儿童免疫',
    title: '国家免疫规划疫苗补种原则更新',
    summary: '卫健委发布新版《国家免疫规划疫苗儿童免疫程序》，明确了各类免费疫苗的补种年龄上限和补种间隔。',
    date: '2026-05-08',
    source: '国家卫健委'
  },
  {
    icon: Syringe,
    theme: 'teal',
    tag: '新冠疫苗',
    title: '新版新冠疫苗加强针研究进展',
    summary: '针对新变异株的新一代 mRNA 疫苗完成 III 期临床试验，保护效力超 85%，重点人群可按序在线预约接种。',
    date: '2026-05-01',
    source: '健康报'
  },
  {
    icon: ShieldCheck,
    theme: 'amber',
    tag: '老年健康',
    title: '带状疱疹疫苗保护效力研究发布',
    summary: '重组带状疱疹疫苗在 50 岁以上人群中保护效力达 97%，建议中老年人积极接种以预防带状疱疹后神经痛。',
    date: '2026-04-25',
    source: '中国疾控'
  },
  {
    icon: Globe,
    theme: 'sky',
    tag: '国际动态',
    title: 'WHO 发布 2030 全球疫苗行动计划',
    summary: '世界卫生组织提出新目标：到 2030 年实现全球基础疫苗接种率 90% 以上，缩小疫苗可预防疾病的地区差异。',
    date: '2026-04-18',
    source: 'WHO 官网'
  }
]

const filterTags = computed(() => ['全部资讯', ...new Set(newsItems.map(i => i.tag))])
const filteredNews = computed(() =>
  activeTag.value === '全部资讯' ? newsItems : newsItems.filter(i => i.tag === activeTag.value)
)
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

.page-hero-copy h1 {
  font-size: 1.65rem;
  font-weight: 800;
  color: var(--dark-color);
  margin: 0 0 6px;
}

.page-hero-copy p {
  font-size: 0.9rem;
  color: var(--ink-secondary);
  margin: 0;
}

.filter-pills {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.tag-filter-btn {
  padding: 7px 14px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-card);
  color: var(--ink-secondary);
  font-size: 0.82rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: var(--transition-fast);
}

.tag-filter-btn:hover {
  border-color: var(--primary-tint);
  background: var(--primary-soft);
  color: var(--primary-color);
  transform: translateY(-1px);
}

.tag-filter-btn.active {
  background: var(--primary-color);
  border-color: var(--primary-color);
  color: #FFFFFF;
  font-weight: 600;
}

.news-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
}

.news-card {
  position: relative;
  background: var(--bg-card);
  border-radius: var(--border-radius-lg);
  overflow: hidden;
  border: 1px solid var(--border-color);
  box-shadow: var(--box-shadow);
  transition: var(--transition);
  display: flex;
  flex-direction: column;
}

.news-card:hover {
  transform: translateY(-5px);
  box-shadow: var(--box-shadow-hover);
  border-color: var(--primary-tint);
}

.news-card-banner {
  height: 112px;
  padding: 0 22px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  transition: filter 0.2s ease;
}

.news-card-banner.teal { background: linear-gradient(135deg, #F0FDFA 0%, #CCFBF1 100%); color: #0F766E; }
.news-card-banner.sky { background: linear-gradient(135deg, #F0F9FF 0%, #E0F2FE 100%); color: #0284C7; }
.news-card-banner.green { background: linear-gradient(135deg, #F0FDF4 0%, #DCFCE7 100%); color: #16A34A; }
.news-card-banner.amber { background: linear-gradient(135deg, #FFFBEB 0%, #FEF3C7 100%); color: #D97706; }

.news-tag {
  background: #FFFFFF;
  padding: 4px 12px;
  border-radius: 999px;
  font-size: 0.74rem;
  font-weight: 600;
}

.news-icon-box {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  background: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: var(--box-shadow-sm);
  transition: transform 0.25s cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.25s ease;
}

.news-card:hover .news-icon-box {
  transform: scale(1.1) rotate(-4deg);
  box-shadow: 0 8px 18px rgba(15, 118, 110, 0.16);
}

.news-card-body {
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: 1;
}

.news-card-body h3 {
  font-size: 1.02rem;
  font-weight: 700;
  color: var(--dark-color);
  margin: 0;
  line-height: 1.45;
  transition: color 0.18s ease;
}

.news-card:hover .news-card-body h3 {
  color: var(--primary-color);
}

.news-card-body p {
  font-size: 0.85rem;
  color: var(--ink-secondary);
  line-height: 1.65;
  margin: 0;
  flex: 1;
}

.news-card-foot {
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 0.76rem;
  color: var(--gray-light);
}

.news-source {
  color: var(--primary-color);
  font-weight: 600;
}

@media (max-width: 980px) {
  .news-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .news-grid {
    grid-template-columns: 1fr;
  }
}
</style>

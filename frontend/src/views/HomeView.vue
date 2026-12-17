<template>
  <div class="home-page">
    <SiteHeader />

    <!-- Clean Clinical Split Hero + Auth Workspace -->
    <section class="hero-workspace">
      <div class="hero-inner">
        <!-- Left Value Proposition -->
        <div class="hero-left">
          <div class="hero-pill">
            <span class="hero-pill-dot"></span>
            <span>国家免疫规划信息服务平台 · 在线实名预约</span>
          </div>

          <h1>科学防疫，守护全生命周期健康</h1>
          <p class="hero-desc">
            覆盖儿童免疫规划、成人预防与家庭成员代约服务。实时查看在库疫苗库存与接种程序，30 秒在线锁定时段，接种完成后自动生成可核验电子接种凭证。
          </p>

          <div class="hero-cta-row">
            <button type="button" class="btn" @click="scrollToAuth">
              <span>立即登录预约</span>
              <ArrowRight :size="16" />
            </button>
            <router-link to="/guide" class="btn btn-outline">
              <BookOpen :size="16" />
              <span>查看预约流程指南</span>
            </router-link>
          </div>

          <div class="hero-metrics">
            <div class="metric-box">
              <strong class="metric-val teal">10万+</strong>
              <span>累计安全接种人次</span>
            </div>
            <div class="metric-box">
              <strong class="metric-val">50+</strong>
              <span>全年龄段在库疫苗</span>
            </div>
            <div class="metric-box">
              <strong class="metric-val green">99.2%</strong>
              <span>用户服务满意度</span>
            </div>
          </div>

          <!-- Auto-Rotating Clinical Poster Carousel -->
          <div
            class="hero-news-ticker"
            @mouseenter="pauseHeroCarousel"
            @mouseleave="startHeroCarousel"
          >
            <div class="ticker-head">
              <div class="ticker-badge-group">
                <span class="ticker-live-dot"></span>
                <span class="ticker-heading">疫苗咨询与公告海报</span>
                <span class="ticker-counter tabular-nums">
                  0{{ heroSlideIndex + 1 }} / 0{{ heroNewsSlides.length }}
                </span>
              </div>
              <div class="ticker-controls">
                <div class="ticker-dots">
                  <button
                    v-for="(item, idx) in heroNewsSlides"
                    :key="item.title"
                    type="button"
                    :class="['ticker-dot', { active: heroSlideIndex === idx }]"
                    :aria-label="`切换到第 ${idx + 1} 张海报`"
                    @click="goHeroSlide(idx)"
                  ></button>
                </div>
                <button type="button" class="ticker-arrow" aria-label="上一张海报" @click="prevHeroSlide">
                  <ChevronLeft :size="14" />
                </button>
                <button type="button" class="ticker-arrow" aria-label="下一张海报" @click="nextHeroSlide">
                  <ChevronRight :size="14" />
                </button>
              </div>
            </div>

            <div class="ticker-viewport">
              <div
                class="ticker-track"
                :style="{ transform: `translateX(-${heroSlideIndex * 100}%)` }"
              >
                <article
                  v-for="(item, idx) in heroNewsSlides"
                  :key="item.title"
                  :class="['ticker-slide', { 'is-active': heroSlideIndex === idx }]"
                >
                  <!-- Custom Clinical Visual Poster Banner -->
                  <div :class="['poster-banner', `poster-${item.posterTheme}`]">
                    <div class="poster-bg-grid" aria-hidden="true"></div>
                    <div class="poster-glow-orb orb-a" aria-hidden="true"></div>
                    <div class="poster-glow-orb orb-b" aria-hidden="true"></div>
                    <div class="poster-sheen" aria-hidden="true"></div>
                    <div class="poster-content">
                      <span class="poster-kicker">{{ item.posterBadge }}</span>
                      <h4 class="poster-headline">{{ item.posterTitle }}</h4>
                      <p class="poster-subline">{{ item.posterHighlight }}</p>
                      <div class="poster-meta-tags">
                        <span v-for="pt in item.posterPoints" :key="pt" class="poster-chip">
                          {{ pt }}
                        </span>
                      </div>
                    </div>

                    <!-- Right Bespoke Medical Vector Art -->
                    <div class="poster-art" aria-hidden="true">
                      <svg v-if="item.posterType === 'hpv'" viewBox="0 0 180 140" class="poster-svg">
                        <defs>
                          <linearGradient id="hpvShieldGrad" x1="0" y1="0" x2="1" y2="1">
                            <stop offset="0%" stop-color="#FFFFFF" stop-opacity="0.28" />
                            <stop offset="100%" stop-color="#FFFFFF" stop-opacity="0.08" />
                          </linearGradient>
                        </defs>
                        <circle cx="98" cy="70" r="56" fill="url(#hpvShieldGrad)" class="svg-breathe" />
                        <circle cx="98" cy="70" r="44" fill="none" stroke="rgba(255,255,255,0.34)" stroke-width="1.5" stroke-dasharray="5 5" class="svg-spin-slow" />
                        <g class="svg-float-main">
                          <path d="M98 24 L134 38 V68 C134 93 118 111 98 119 C78 111 62 93 62 68 V38 Z" fill="rgba(255,255,255,0.2)" stroke="#FFFFFF" stroke-width="2" />
                          <path d="M88 68 L95 75 L110 58" fill="none" stroke="#FFFFFF" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round" />
                        </g>
                        <g class="svg-float-pill">
                          <rect x="18" y="86" width="56" height="24" rx="12" fill="#FFFFFF" opacity="0.94" />
                          <text x="46" y="102" text-anchor="middle" font-size="11" font-weight="700" fill="#0F766E">9-45岁</text>
                        </g>
                      </svg>

                      <svg v-else-if="item.posterType === 'flu'" viewBox="0 0 180 140" class="poster-svg">
                        <circle cx="100" cy="70" r="54" fill="rgba(255,255,255,0.16)" class="svg-breathe" />
                        <circle cx="100" cy="70" r="46" fill="none" stroke="rgba(255,255,255,0.24)" stroke-dasharray="4 6" class="svg-spin-slow" />
                        <g class="svg-float-main">
                          <rect x="74" y="34" width="52" height="74" rx="10" fill="rgba(255,255,255,0.24)" stroke="#FFFFFF" stroke-width="2" />
                          <rect x="86" y="24" width="28" height="12" rx="4" fill="#FFFFFF" opacity="0.92" />
                          <rect x="82" y="54" width="36" height="26" rx="5" fill="#FFFFFF" opacity="0.94" />
                          <path d="M100 60 V74 M93 67 H107" stroke="#0284C7" stroke-width="3" stroke-linecap="round" />
                        </g>
                        <g class="svg-float-pill">
                          <rect x="16" y="84" width="60" height="24" rx="12" fill="#FFFFFF" opacity="0.94" />
                          <text x="46" y="100" text-anchor="middle" font-size="11" font-weight="700" fill="#0369A1">四价防护</text>
                        </g>
                      </svg>

                      <svg v-else-if="item.posterType === 'notice'" viewBox="0 0 180 140" class="poster-svg">
                        <circle cx="100" cy="70" r="54" fill="rgba(255,255,255,0.14)" class="svg-breathe" />
                        <g class="svg-float-main">
                          <rect x="68" y="26" width="64" height="86" rx="10" fill="rgba(255,255,255,0.2)" stroke="#FFFFFF" stroke-width="2" />
                          <rect x="86" y="20" width="28" height="12" rx="4" fill="#FEF3C7" />
                          <path d="M80 54 H120 M80 70 H116 M80 86 H108" stroke="#FFFFFF" stroke-width="2.5" stroke-linecap="round" opacity="0.92" />
                        </g>
                        <g class="svg-float-pill">
                          <circle cx="126" cy="96" r="18" fill="#F59E0B" stroke="#FFFFFF" stroke-width="2" />
                          <text x="126" y="100" text-anchor="middle" font-size="10" font-weight="800" fill="#FFFFFF">30分</text>
                        </g>
                      </svg>

                      <svg v-else viewBox="0 0 180 140" class="poster-svg">
                        <circle cx="98" cy="70" r="54" fill="rgba(255,255,255,0.16)" class="svg-breathe" />
                        <g class="svg-float-main">
                          <path d="M98 28 C82 28 66 38 66 58 C66 86 98 108 98 108 C98 108 130 86 130 58 C130 38 114 28 98 28 Z" fill="rgba(255,255,255,0.22)" stroke="#FFFFFF" stroke-width="2" />
                          <path d="M76 68 H90 L95 53 L103 81 L109 64 H122" fill="none" stroke="#FFFFFF" stroke-width="2.8" stroke-linecap="round" stroke-linejoin="round" class="svg-ecg-pulse" />
                        </g>
                        <g class="svg-float-pill">
                          <rect x="16" y="86" width="60" height="24" rx="12" fill="#FFFFFF" opacity="0.94" />
                          <text x="46" y="102" text-anchor="middle" font-size="11" font-weight="700" fill="#047857">&gt;90%效</text>
                        </g>
                      </svg>
                    </div>
                  </div>

                  <div class="ticker-body">
                    <div class="ticker-title-row">
                      <span :class="['ticker-tag', item.tagClass]">{{ item.tag }}</span>
                      <h3 class="ticker-title">{{ item.title }}</h3>
                    </div>
                    <p class="ticker-desc">{{ item.desc }}</p>
                  </div>

                  <div class="ticker-foot">
                    <span class="ticker-source">
                      <BellRing :size="13" />
                      <span>{{ item.source }} · {{ item.date }}</span>
                    </span>
                    <router-link :to="item.to" class="ticker-link">
                      <span>{{ item.actionText }}</span>
                      <ArrowRight :size="13" />
                    </router-link>
                  </div>
                </article>
              </div>
            </div>
          </div>
        </div>

        <!-- Right Clean White Auth Card -->
        <div id="auth-panel" class="auth-card">
          <div class="auth-card-head">
            <div>
              <h2>{{ activeTab === 'user-login' ? '欢迎使用预约服务' : '创建个人预约账号' }}</h2>
              <p>
                {{
                  activeTab === 'user-login'
                    ? '支持用户名、已验证邮箱或手机号登录'
                    : '实名与生日资料将在认证时按身份证自动补全'
                }}
              </p>
            </div>
            <div class="auth-head-badge">
              <ShieldCheck :size="20" />
            </div>
          </div>

          <!-- Segmented Control -->
          <div class="auth-segmented">
            <button
              type="button"
              :class="['seg-btn', { active: activeTab === 'user-login' }]"
              @click="activeTab = 'user-login'"
            >
              <User :size="14" />
              <span>用户登录</span>
            </button>
            <button
              type="button"
              :class="['seg-btn', { active: activeTab === 'user-register' }]"
              @click="activeTab = 'user-register'"
            >
              <Mail :size="14" />
              <span>用户注册</span>
            </button>
          </div>

          <!-- User Login -->
          <form v-if="activeTab === 'user-login'" class="auth-form" @submit.prevent="handleLogin">
            <div class="form-group">
              <label>登录账号</label>
              <div class="input-icon-wrap">
                <User :size="15" class="input-icon" />
                <input
                  v-model="loginForm.account"
                  autocomplete="username"
                  class="form-control"
                  maxlength="100"
                  placeholder="请输入用户名 / 邮箱 / 手机号"
                  required
                  type="text"
                />
              </div>
            </div>

            <div class="form-group">
              <div class="label-row">
                <label style="margin-bottom:0;">登录密码</label>
                <button class="link-btn" type="button" @click="openForgotModal">忘记密码？</button>
              </div>
              <div class="input-icon-wrap">
                <Lock :size="15" class="input-icon" />
                <input
                  v-model="loginForm.password"
                  autocomplete="current-password"
                  class="form-control input-has-right"
                  maxlength="72"
                  placeholder="请输入密码"
                  required
                  :type="showLoginPassword ? 'text' : 'password'"
                />
                <button
                  type="button"
                  class="input-toggle-eye"
                  :aria-label="showLoginPassword ? '隐藏密码' : '显示密码'"
                  @click="showLoginPassword = !showLoginPassword"
                >
                  <EyeOff v-if="showLoginPassword" :size="15" />
                  <Eye v-else :size="15" />
                </button>
              </div>
            </div>

            <HumanChallengeBox
              ref="loginChallengeRef"
              v-model:captchaCode="loginCaptchaCode"
              v-model:captchaId="loginCaptchaId"
              v-model:turnstileToken="loginTurnstileToken"
              :channel-hint="loginChannelHint"
              :security-config="securityConfig"
              :visible="showLoginChallenge"
            />

            <LoginMessage :data="loginMsgData" />

            <button class="btn auth-submit-btn" type="submit">
              <span>立即登录</span>
              <ArrowRight :size="16" />
            </button>

            <div class="auth-card-foot">
              <span class="security-note"><Lock :size="12" /> 等保加密传输 · 防爆破保护</span>
              <span class="switch-tip">
                新用户？
                <button class="link-btn" type="button" @click="activeTab = 'user-register'">去注册</button>
              </span>
            </div>

            <div class="login-trust-panel">
              <div class="trust-panel-head">平台预约保障与便捷服务</div>
              <div class="trust-list">
                <div class="trust-item">
                  <ShieldCheck :size="15" class="trust-icon" />
                  <div>
                    <strong>官方冷链可溯源</strong>
                    <span>全批次疫苗批签发可查，接种留观记录闭环归档</span>
                  </div>
                </div>
                <div class="trust-item">
                  <Calendar :size="15" class="trust-icon" />
                  <div>
                    <strong>分时段精准锁号</strong>
                    <span>支持本人及家庭成员同号代约，到期前自动消息提醒</span>
                  </div>
                </div>
                <div class="trust-item">
                  <Award :size="15" class="trust-icon" />
                  <div>
                    <strong>电子接种凭证核验</strong>
                    <span>接种核销后实时生成标准电子凭证，支持打印留档</span>
                  </div>
                </div>
              </div>
            </div>
          </form>

          <!-- User Register -->
          <form v-else class="auth-form" @submit.prevent="handleRegister">
            <div class="form-group">
              <label>用户名 <span class="label-required">*</span></label>
              <div class="input-icon-wrap">
                <User :size="15" class="input-icon" />
                <input
                  v-model="regForm.username"
                  autocomplete="off"
                  name="regUsername"
                  class="form-control"
                  maxlength="50"
                  placeholder="2-50位字母或数字，不含 @"
                  required
                  type="text"
                />
              </div>
            </div>

            <div class="form-group">
              <label>绑定邮箱 <span class="label-required">*</span></label>
              <div class="input-icon-wrap">
                <Mail :size="15" class="input-icon" />
                <input
                  v-model="regForm.email"
                  autocomplete="email"
                  name="regEmail"
                  class="form-control"
                  maxlength="100"
                  placeholder="请输入完整邮箱地址，例如 name@example.com"
                  required
                  type="email"
                />
              </div>
              <div v-if="showEmailDomainHints" class="email-domain-hints">
                <button
                  v-for="domain in emailDomains"
                  :key="domain"
                  type="button"
                  class="domain-chip"
                  @mousedown.prevent="applyEmailDomain(domain)"
                >
                  {{ regEmailPrefix }}{{ domain }}
                </button>
              </div>
            </div>

            <div class="form-group">
              <label>手机号 <span class="label-optional">（选填）</span></label>
              <div class="input-icon-wrap">
                <Phone :size="15" class="input-icon" />
                <input
                  v-model="regForm.phone"
                  autocomplete="tel"
                  class="form-control"
                  maxlength="20"
                  placeholder="用于接收预约与接种通知"
                  type="text"
                />
              </div>
            </div>

            <div class="form-group">
              <label>邮箱验证码 <span class="label-required">*</span></label>
              <div class="code-row">
                <input
                  v-model="regForm.emailCode"
                  autocomplete="one-time-code"
                  class="form-control"
                  inputmode="numeric"
                  maxlength="6"
                  placeholder="6 位数字验证码"
                  required
                  type="text"
                />
                <button :disabled="!canSendCode" class="btn-code" type="button" @click="handleSendCode">
                  {{ codeButtonText }}
                </button>
              </div>
              <p class="code-tip">6 位数字验证码 10 分钟内有效，未收到请检查垃圾邮件</p>
            </div>

            <div class="form-group">
              <label>设置密码 <span class="label-required">*</span></label>
              <div class="input-icon-wrap">
                <Lock :size="15" class="input-icon" />
                <input
                  v-model="regForm.password"
                  autocomplete="new-password"
                  class="form-control input-has-right"
                  maxlength="72"
                  minlength="6"
                  placeholder="请设置 6-72 位登录密码"
                  required
                  :type="showRegPassword ? 'text' : 'password'"
                />
                <button
                  type="button"
                  class="input-toggle-eye"
                  :aria-label="showRegPassword ? '隐藏密码' : '显示密码'"
                  @click="showRegPassword = !showRegPassword"
                >
                  <EyeOff v-if="showRegPassword" :size="15" />
                  <Eye v-else :size="15" />
                </button>
              </div>
            </div>

            <div class="form-group">
              <label>确认密码 <span class="label-required">*</span></label>
              <div class="input-icon-wrap">
                <Lock :size="15" class="input-icon" />
                <input
                  v-model="regForm.confirmPassword"
                  autocomplete="new-password"
                  class="form-control input-has-right"
                  maxlength="72"
                  minlength="6"
                  placeholder="请再次输入密码以确认"
                  required
                  :type="showRegConfirmPassword ? 'text' : 'password'"
                />
                <button
                  type="button"
                  class="input-toggle-eye"
                  :aria-label="showRegConfirmPassword ? '隐藏确认密码' : '显示确认密码'"
                  @click="showRegConfirmPassword = !showRegConfirmPassword"
                >
                  <EyeOff v-if="showRegConfirmPassword" :size="15" />
                  <Eye v-else :size="15" />
                </button>
              </div>
            </div>

            <HumanChallengeBox
              ref="regChallengeRef"
              v-model:captchaCode="regCaptchaCode"
              v-model:captchaId="regCaptchaId"
              v-model:turnstileToken="regTurnstileToken"
              :channel-hint="regChannelHint"
              :security-config="securityConfig"
              :visible="showRegChallenge"
            />

            <LoginMessage :data="regMsgData" />

            <button class="btn auth-submit-btn" type="submit">
              <span>完成注册并登录</span>
              <ArrowRight :size="16" />
            </button>
          </form>
        </div>
      </div>
    </section>

    <!-- Main Content Below Fold -->
    <main class="homepage-main">
      <div class="container">
        <!-- News Section -->
        <section class="home-section">
          <div class="section-title">
            <span class="section-icon-badge"><Newspaper :size="17" /></span>
            <h2>疫苗防控热点资讯</h2>
            <router-link class="more-link" to="/news">
              查看全部资讯 <ChevronRight :size="15" />
            </router-link>
          </div>
          <NewsCarousel />
        </section>

        <!-- Platform Core Services -->
        <section class="home-section">
          <div class="section-title">
            <span class="section-icon-badge"><Sparkles :size="17" /></span>
            <h2>平台核心服务</h2>
          </div>

          <div class="services-grid">
            <div class="service-card">
              <div class="service-icon teal">
                <Calendar :size="20" />
              </div>
              <h3>在线精准预约</h3>
              <p>足不出户查询余苗库存，按半小时精确锁定时段，减少现场等候。</p>
            </div>
            <div class="service-card">
              <div class="service-icon sky">
                <ShieldCheck :size="20" />
              </div>
              <h3>实名隐私保护</h3>
              <p>全链路加密传输并严格脱敏展示证件号，符合国家等保安全规范。</p>
            </div>
            <div class="service-card">
              <div class="service-icon green">
                <Award :size="20" />
              </div>
              <h3>电子接种凭证</h3>
              <p>完成接种自动归档接种记录，支持在线核验与高清凭证一键打印。</p>
            </div>
            <div class="service-card">
              <div class="service-icon amber">
                <BellRing :size="20" />
              </div>
              <h3>智能续种提醒</h3>
              <p>多剂次疫苗自动推算下针时间，接种前主动提醒避免遗漏。</p>
            </div>
          </div>
        </section>
      </div>
    </main>

    <SiteFooter />

    <!-- Forgot Password Modal -->
    <div v-if="showForgotModal" :class="['modal-overlay', { active: showForgotModal }]" @click.self="closeForgotModal">
      <div class="modal-enhanced" style="max-width:460px;">
        <div class="modal-header">
          <div class="modal-header-left">
            <span class="modal-header-icon"><Lock :size="16" /></span>
            <h3>找回密码（邮箱验证）</h3>
          </div>
          <button class="modal-close" type="button" @click="closeForgotModal" aria-label="关闭">
            <X :size="16" />
          </button>
        </div>
        <div class="modal-body">
          <div class="forgot-info-box">
            <Info :size="16" />
            <p>请输入账号绑定的已验证邮箱接收 6 位验证码，校验通过后即可直接设置新密码（暂未接入短信找回）。</p>
          </div>
          <form @submit.prevent="handleResetPassword">
            <div class="form-group">
              <label>绑定邮箱 <span class="label-required">*</span></label>
              <div class="input-icon-wrap">
                <Mail :size="15" class="input-icon" />
                <input
                  v-model="forgotForm.email"
                  autocomplete="email"
                  class="form-control"
                  maxlength="100"
                  placeholder="请输入注册或绑定的邮箱地址"
                  required
                  type="email"
                />
              </div>
            </div>
            <div class="form-group">
              <label>邮箱验证码 <span class="label-required">*</span></label>
              <div class="code-row">
                <input
                  v-model="forgotForm.emailCode"
                  class="form-control"
                  inputmode="numeric"
                  maxlength="6"
                  placeholder="6 位数字验证码"
                  required
                  type="text"
                />
                <button :disabled="!canSendForgotCode" class="btn-code" type="button" @click="handleSendForgotCode">
                  {{ forgotCodeButtonText }}
                </button>
              </div>
            </div>
            <div class="form-group">
              <label>新密码 <span class="label-required">*</span></label>
              <input
                v-model="forgotForm.newPassword"
                autocomplete="new-password"
                class="form-control"
                maxlength="72"
                minlength="6"
                placeholder="请设置新密码（6-72位）"
                required
                type="password"
              />
            </div>
            <div class="form-group">
              <label>确认新密码 <span class="label-required">*</span></label>
              <input
                v-model="forgotForm.confirmPassword"
                autocomplete="new-password"
                class="form-control"
                maxlength="72"
                minlength="6"
                placeholder="请再次输入新密码"
                required
                type="password"
              />
            </div>
            <HumanChallengeBox
              ref="forgotChallengeRef"
              v-model:captchaCode="forgotCaptchaCode"
              v-model:captchaId="forgotCaptchaId"
              v-model:turnstileToken="forgotTurnstileToken"
              :channel-hint="forgotChannelHint"
              :security-config="securityConfig"
              :visible="showForgotChallenge"
            />
            <LoginMessage :data="forgotMsgData" />
            <div class="forgot-actions">
              <button class="btn btn-outline" type="button" @click="closeForgotModal">取消</button>
              <button class="btn" type="submit" style="flex:1;">确认重置密码</button>
            </div>
          </form>
        </div>
      </div>
    </div>

    <ModalMessage ref="alertRef" />
  </div>
</template>

<script setup>
import {computed, nextTick, onMounted, onUnmounted, reactive, ref, watch} from 'vue'
import {useRouter} from 'vue-router'
import {
  ArrowRight,
  Award,
  BellRing,
  BookOpen,
  Calendar,
  ChevronLeft,
  ChevronRight,
  Eye,
  EyeOff,
  Info,
  Lock,
  Mail,
  Newspaper,
  Phone,
  ShieldCheck,
  Sparkles,
  User,
  X
} from 'lucide-vue-next'
import SiteHeader from '@/components/SiteHeader.vue'
import SiteFooter from '@/components/SiteFooter.vue'
import NewsCarousel from '@/components/NewsCarousel.vue'
import LoginMessage from '@/components/LoginMessage.vue'
import ModalMessage from '@/components/ModalMessage.vue'
import HumanChallengeBox from '@/components/HumanChallengeBox.vue'
import {useAuthStore} from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()
const alertRef = ref(null)

const activeTab = ref('user-login')
const showLoginPassword = ref(false)
const showRegPassword = ref(false)
const showRegConfirmPassword = ref(false)

const heroNewsSlides = [
  {
    tag: '疫苗咨询',
    tagClass: 'teal',
    posterType: 'hpv',
    posterTheme: 'teal',
    posterBadge: 'HPV 防护扩龄宣传',
    posterTitle: '九价 HPV 疫苗扩龄 9–45 岁',
    posterHighlight: '实名认证即可线上锁号 · 支持母亲与伴侣家庭代约',
    posterPoints: ['三剂免疫程序', '支持家属代约', '实时库存可查'],
    title: '九价 HPV 疫苗已正式扩龄至 9-45 岁女性接种',
    desc: '适龄人群可实名建档后在线锁定时段，支持绑定家庭成员一键代约，系统按剂次间隔提醒后续接种。',
    source: '国家药监局免疫科普',
    date: '2026-04-27',
    to: '/news',
    actionText: '了解接种条件'
  },
  {
    tag: '预约提醒',
    tagClass: 'sky',
    posterType: 'flu',
    posterTheme: 'sky',
    posterBadge: '季节性流感免疫专栏',
    posterTitle: '四价流感疫苗错峰早接种',
    posterHighlight: '一老一小重点防护 · 接种后约 2–4 周建立保护抗体',
    posterPoints: ['门诊余苗充足', '30秒快速锁号', '老人儿童优先'],
    title: '季节性四价流感疫苗库存充足，建议错峰早接种',
    desc: '老年人、儿童及慢性基础病患者建议在流感高发季前 2-4 周完成接种，有效降低重症感染风险。',
    source: '中国疾控中心',
    date: '2026-04-26',
    to: '/news',
    actionText: '查看余苗公告'
  },
  {
    tag: '接种须知',
    tagClass: 'amber',
    posterType: 'notice',
    posterTheme: 'slate',
    posterBadge: '临床安全核验指南',
    posterTitle: '接种前健康告知与禁忌须知',
    posterHighlight: '急性发热或过敏期请暂缓 · 接种后需现场留观满 30 分钟',
    posterPoints: ['携带身份证件', '避开饮酒熬夜', '30分钟留观'],
    title: '发热或急性病发作期建议暂缓接种，请留意禁忌告知',
    desc: '接种前 3 天避免饮酒与过度劳累；如对疫苗辅料、新霉素过敏或正在急性发作期，请先咨询医生。',
    source: '门诊咨询热线 12320',
    date: '2026-04-25',
    to: '/guide',
    actionText: '查看接种指南'
  },
  {
    tag: '中老年防护',
    tagClass: 'teal',
    posterType: 'zoster',
    posterTheme: 'emerald',
    posterBadge: '50 岁及以上成人免疫',
    posterTitle: '重组带状疱疹疫苗防护计划',
    posterHighlight: '临床保护效力超 90% · 两剂间隔 2–6 个月完成免疫',
    posterPoints: ['预防神经痛', '长效保护力', '两剂次程序'],
    title: '50 岁及以上成人推荐接种重组带状疱疹疫苗',
    desc: '临床研究显示其预防带状疱疹保护效力超过 90%，完成两剂免疫可显著降低后遗神经痛风险。',
    source: '健康中国专栏',
    date: '2026-04-24',
    to: '/news',
    actionText: '阅读健康科普'
  }
]

const heroSlideIndex = ref(0)
let heroCarouselTimer = null

function nextHeroSlide() {
  heroSlideIndex.value = (heroSlideIndex.value + 1) % heroNewsSlides.length
}

function prevHeroSlide() {
  heroSlideIndex.value = (heroSlideIndex.value - 1 + heroNewsSlides.length) % heroNewsSlides.length
}

function goHeroSlide(index) {
  heroSlideIndex.value = index
  startHeroCarousel()
}

function pauseHeroCarousel() {
  if (heroCarouselTimer) {
    clearInterval(heroCarouselTimer)
    heroCarouselTimer = null
  }
}

function startHeroCarousel() {
  pauseHeroCarousel()
  heroCarouselTimer = setInterval(nextHeroSlide, 2800)
}

const emailDomains = ['@qq.com', '@163.com', '@gmail.com', '@outlook.com', '@foxmail.com']

const loginForm = reactive({ account: '', password: '' })
const regForm = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  phone: '',
  email: '',
  emailCode: ''
})

const regEmailPrefix = computed(() => {
  const val = (regForm.email || '').trim()
  return val.split('@')[0] || ''
})

const showEmailDomainHints = computed(() => {
  const val = (regForm.email || '').trim()
  return val.length > 0 && !val.includes('@')
})

function applyEmailDomain(domain) {
  const prefix = regEmailPrefix.value
  if (!prefix) return
  regForm.email = `${prefix}${domain}`
}

const showForgotModal = ref(false)
const forgotForm = reactive({
  email: '',
  emailCode: '',
  newPassword: '',
  confirmPassword: ''
})

const loginMsgData = ref(null)
const regMsgData = ref(null)
const forgotMsgData = ref(null)

function scrollToAuth() {
  document.getElementById('auth-panel')?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

// ── 双通道人机验证（Turnstile + 本地图形验证码） ──────────────────
const securityConfig = reactive({
  turnstileEnabled: false,
  turnstileMode: 'off',
  turnstileSiteKey: '',
  localCaptchaEnabled: true,
  turnstileFallbackToLocal: true
})
const loginCaptchaTriggered = ref(false)
const regCaptchaTriggered = ref(false)
const forgotCaptchaTriggered = ref(false)
const loginChannelHint = ref('auto')
const regChannelHint = ref('auto')
const forgotChannelHint = ref('auto')
const loginTurnstileToken = ref('')
const regTurnstileToken = ref('')
const forgotTurnstileToken = ref('')
const loginCaptchaId = ref('')
const regCaptchaId = ref('')
const forgotCaptchaId = ref('')
const loginCaptchaCode = ref('')
const regCaptchaCode = ref('')
const forgotCaptchaCode = ref('')
const loginChallengeRef = ref(null)
const regChallengeRef = ref(null)
const forgotChallengeRef = ref(null)

const showLoginChallenge = computed(() =>
  loginCaptchaTriggered.value || (securityConfig.turnstileEnabled && securityConfig.turnstileMode === 'always')
)
const showRegChallenge = computed(() =>
  regCaptchaTriggered.value || (securityConfig.turnstileEnabled && securityConfig.turnstileMode === 'always')
)
const showForgotChallenge = computed(() =>
  forgotCaptchaTriggered.value || (securityConfig.turnstileEnabled && securityConfig.turnstileMode === 'always')
)

// ── 邮箱验证码 ───────────────────────────────────────────
const EMAIL_RE = /^[A-Za-z0-9._%+-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*\.(?:[A-Za-z]{2,}|xn--[A-Za-z0-9]+)$/
const PHONE_RE = /^1[3-9]\d{9}$/
const codeSending = ref(false)
const countdown = ref(0)
const codeSentEmail = ref('')
let countdownTimer = null

const forgotCodeSending = ref(false)
const forgotCountdown = ref(0)
const forgotSentEmail = ref('')
let forgotCountdownTimer = null

const emailChanged = computed(() => regForm.email.trim().toLowerCase() !== codeSentEmail.value)
const canSendCode = computed(() => !codeSending.value && (countdown.value <= 0 || emailChanged.value))
const codeButtonText = computed(() => {
  if (codeSending.value) return '发送中...'
  if (countdown.value > 0 && !emailChanged.value) return `已发送 (${countdown.value}s)`
  return '获取验证码'
})

const forgotEmailChanged = computed(() => forgotForm.email.trim().toLowerCase() !== forgotSentEmail.value)
const canSendForgotCode = computed(() => !forgotCodeSending.value && (forgotCountdown.value <= 0 || forgotEmailChanged.value))
const forgotCodeButtonText = computed(() => {
  if (forgotCodeSending.value) return '发送中...'
  if (forgotCountdown.value > 0 && !forgotEmailChanged.value) return `已发送 (${forgotCountdown.value}s)`
  return '获取验证码'
})

function clearCountdown() {
  if (countdownTimer) {
    clearInterval(countdownTimer)
    countdownTimer = null
  }
  countdown.value = 0
}

function startCountdown(seconds) {
  clearCountdown()
  countdown.value = Math.max(1, Math.ceil(seconds || 60))
  countdownTimer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) clearCountdown()
  }, 1000)
}

function clearForgotCountdown() {
  if (forgotCountdownTimer) {
    clearInterval(forgotCountdownTimer)
    forgotCountdownTimer = null
  }
  forgotCountdown.value = 0
}

function startForgotCountdown(seconds) {
  clearForgotCountdown()
  forgotCountdown.value = Math.max(1, Math.ceil(seconds || 60))
  forgotCountdownTimer = setInterval(() => {
    forgotCountdown.value -= 1
    if (forgotCountdown.value <= 0) clearForgotCountdown()
  }, 1000)
}

async function handleSendCode() {
  const email = regForm.email.trim()
  regMsgData.value = null
  if (!email) {
    regMsgData.value = {error: '请输入邮箱地址'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    regMsgData.value = {error: '邮箱格式不正确，请输入常见邮箱地址（如 QQ、163、Outlook、Gmail 等）'}
    return
  }
  codeSending.value = true
  let result
  try {
    result = await auth.sendEmailCode(email, 'REGISTER', {
      turnstileToken: regTurnstileToken.value,
      captchaId: regCaptchaId.value,
      captchaCode: regCaptchaCode.value
    })
  } finally {
    codeSending.value = false
  }

  if (result.error) {
    if (result.captchaRequired) {
      regCaptchaTriggered.value = true
      if (result.challengeChannel) regChannelHint.value = result.challengeChannel
      await nextTick()
      regChallengeRef.value?.refresh()
    }
    regMsgData.value = {error: result.error}
    if (result.retryAfter > 0) startCountdown(result.retryAfter)
    showAlert(result.error, 'error')
    return
  }

  regMsgData.value = null
  regTurnstileToken.value = ''
  regCaptchaId.value = ''
  regCaptchaCode.value = ''
  const minutes = Math.max(1, Math.round((result.expireSeconds || 600) / 60))
  codeSentEmail.value = email.toLowerCase()
  regForm.emailCode = ''
  showAlert(`验证码已发送至 ${result.maskedEmail}，${minutes} 分钟内有效`, 'success')
  startCountdown(result.resendAfter || 60)
}

async function handleSendForgotCode() {
  const email = forgotForm.email.trim()
  forgotMsgData.value = null
  if (!email) {
    forgotMsgData.value = {error: '请输入绑定邮箱地址'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    forgotMsgData.value = {error: '邮箱格式不正确'}
    return
  }
  forgotCodeSending.value = true
  let result
  try {
    result = await auth.sendEmailCode(email, 'PASSWORD_RESET', {
      turnstileToken: forgotTurnstileToken.value,
      captchaId: forgotCaptchaId.value,
      captchaCode: forgotCaptchaCode.value
    })
  } finally {
    forgotCodeSending.value = false
  }
  if (result.error) {
    if (result.captchaRequired) {
      forgotCaptchaTriggered.value = true
      if (result.challengeChannel) forgotChannelHint.value = result.challengeChannel
      await nextTick()
      forgotChallengeRef.value?.refresh()
    }
    forgotMsgData.value = {error: result.error}
    if (result.retryAfter > 0) startForgotCountdown(result.retryAfter)
    return
  }
  forgotTurnstileToken.value = ''
  forgotCaptchaId.value = ''
  forgotCaptchaCode.value = ''
  forgotSentEmail.value = email.toLowerCase()
  showAlert(`若邮箱已绑定有效账户，重置验证码已发送至 ${result.maskedEmail}`, 'success')
  startForgotCountdown(result.resendAfter || 60)
}

async function openForgotModal() {
  forgotMsgData.value = null
  if (loginForm.account.includes('@')) {
    forgotForm.email = loginForm.account.trim()
  }
  showForgotModal.value = true
  if (showForgotChallenge.value) {
    await nextTick()
    forgotChallengeRef.value?.refresh()
  }
}

function closeForgotModal() {
  showForgotModal.value = false
  forgotMsgData.value = null
}

async function handleResetPassword() {
  forgotMsgData.value = null
  if (!EMAIL_RE.test(forgotForm.email.trim())) {
    forgotMsgData.value = {error: '请输入有效的邮箱地址'}
    return
  }
  if (!/^\d{6}$/.test(forgotForm.emailCode.trim())) {
    forgotMsgData.value = {error: '请输入 6 位数字验证码'}
    return
  }
  if (forgotForm.newPassword.length < 6) {
    forgotMsgData.value = {error: '新密码长度至少 6 位'}
    return
  }
  if (forgotForm.newPassword !== forgotForm.confirmPassword) {
    forgotMsgData.value = {error: '两次输入的新密码不一致'}
    return
  }

  const result = await auth.resetPassword({
    email: forgotForm.email.trim(),
    emailCode: forgotForm.emailCode.trim(),
    newPassword: forgotForm.newPassword,
    confirmPassword: forgotForm.confirmPassword,
    turnstileToken: forgotTurnstileToken.value || undefined,
    captchaId: forgotCaptchaId.value || undefined,
    captchaCode: forgotCaptchaCode.value || undefined
  })
  if (result.error) {
    if (result.captchaRequired) {
      forgotCaptchaTriggered.value = true
      if (result.challengeChannel) forgotChannelHint.value = result.challengeChannel
      await nextTick()
      forgotChallengeRef.value?.refresh()
    }
    forgotMsgData.value = {error: result.error}
    return
  }
  showAlert('密码重置成功，请使用新密码登录', 'success')
  loginForm.account = forgotForm.email.trim()
  loginForm.password = ''
  forgotForm.email = ''
  forgotForm.emailCode = ''
  forgotForm.newPassword = ''
  forgotForm.confirmPassword = ''
  forgotTurnstileToken.value = ''
  forgotCaptchaId.value = ''
  forgotCaptchaCode.value = ''
  forgotCaptchaTriggered.value = false
  clearForgotCountdown()
  closeForgotModal()
  activeTab.value = 'user-login'
}

function showAlert(message, type = 'success') {
  alertRef.value?.showModal(message, type)
}

async function handleLogin() {
  const result = await auth.login(
    loginForm.account.trim(),
    loginForm.password,
    {
      turnstileToken: loginTurnstileToken.value,
      captchaId: loginCaptchaId.value,
      captchaCode: loginCaptchaCode.value
    }
  )
  if (!result.error && !result.frozen) {
    loginMsgData.value = null
    loginTurnstileToken.value = ''
    loginCaptchaId.value = ''
    loginCaptchaCode.value = ''
    loginCaptchaTriggered.value = false
    showAlert('登录成功！正在跳转...')
    setTimeout(() => {
      if (auth.isAdmin) router.push('/admin')
      else router.push('/dashboard')
    }, 800)
  } else {
    if (result.captchaRequired) {
      loginCaptchaTriggered.value = true
      if (result.challengeChannel) loginChannelHint.value = result.challengeChannel
      await nextTick()
      loginChallengeRef.value?.refresh()
    }
    loginMsgData.value = result
    if (result.frozen) {
      showAlert(`安全冷却中，请 ${result.freezeSeconds || 0} 秒后重试`, 'error')
    } else if (result.error) {
      showAlert(result.error, 'error')
    }
  }
}

async function handleRegister() {
  regMsgData.value = null
  const username = regForm.username.trim()
  if (!username || username.length < 2) {
    regMsgData.value = {error: '用户名至少需要 2 个字符'}
    return
  }
  if (username.includes('@')) {
    regMsgData.value = {error: '用户名不可包含 @ 符号'}
    return
  }
  const email = regForm.email.trim()
  if (!email) {
    regMsgData.value = {error: '邮箱不能为空'}
    return
  }
  if (!EMAIL_RE.test(email)) {
    regMsgData.value = {error: '邮箱格式不正确，请填写真实可收信的邮箱'}
    return
  }
  const rawPhone = regForm.phone.trim().replace(/[\s\-()]/g, '')
  if (rawPhone && !PHONE_RE.test(rawPhone.replace(/^(\+86|0086|86)/, ''))) {
    regMsgData.value = {error: '手机号格式不正确，请填写 11 位有效手机号或留空'}
    return
  }
  if (!/^\d{6}$/.test(regForm.emailCode.trim())) {
    regMsgData.value = {error: '请输入 6 位邮箱验证码'}
    return
  }
  if (regForm.password.length < 6) {
    regMsgData.value = {error: '密码长度至少 6 位'}
    return
  }
  if (regForm.password !== regForm.confirmPassword) {
    regMsgData.value = {error: '两次输入的密码不一致'}
    return
  }

  const payload = {
    username,
    password: regForm.password,
    confirmPassword: regForm.confirmPassword,
    email,
    emailCode: regForm.emailCode.trim()
  }
  if (rawPhone) payload.phone = rawPhone
  if (regTurnstileToken.value) payload.turnstileToken = regTurnstileToken.value
  if (regCaptchaId.value) payload.captchaId = regCaptchaId.value
  if (regCaptchaCode.value) payload.captchaCode = regCaptchaCode.value

  const result = await auth.registerUser(payload)
  if (!result.error) {
    regMsgData.value = null
    showAlert('注册成功！请使用用户名、邮箱或手机号登录', 'success')
    loginForm.account = username
    loginForm.password = ''
    activeTab.value = 'user-login'
    regForm.username = ''
    regForm.password = ''
    regForm.confirmPassword = ''
    regForm.phone = ''
    regForm.email = ''
    regForm.emailCode = ''
    regTurnstileToken.value = ''
    regCaptchaId.value = ''
    regCaptchaCode.value = ''
    regCaptchaTriggered.value = false
    codeSentEmail.value = ''
    clearCountdown()
  } else {
    if (result.captchaRequired) {
      regCaptchaTriggered.value = true
      if (result.challengeChannel) regChannelHint.value = result.challengeChannel
      await nextTick()
      regChallengeRef.value?.refresh()
    }
    regMsgData.value = result
  }
}

onMounted(async () => {
  startHeroCarousel()
  if (auth.isLoggedIn) {
    if (auth.isAdmin) router.replace('/admin')
    else router.replace('/dashboard')
    return
  }
  const cfg = await auth.getSecurityConfig()
  securityConfig.turnstileEnabled = Boolean(cfg.turnstileEnabled)
  securityConfig.turnstileMode = cfg.turnstileMode || 'off'
  securityConfig.turnstileSiteKey = cfg.turnstileSiteKey || ''
  securityConfig.localCaptchaEnabled = cfg.localCaptchaEnabled !== false
  securityConfig.turnstileFallbackToLocal = cfg.turnstileFallbackToLocal !== false
})

onUnmounted(() => {
  clearCountdown()
  clearForgotCountdown()
  pauseHeroCarousel()
})
</script>

<style scoped>
.hero-workspace {
  background: linear-gradient(135deg, #E6FFFA 0%, #F0FDFA 32%, #F8FAFC 70%, #E0F2FE 100%);
  border-bottom: 1px solid var(--border-color);
  padding: 26px 0 42px;
}

.hero-inner {
  max-width: 1320px;
  margin: 0 auto;
  padding: 0 28px;
  display: grid;
  grid-template-columns: 1fr 468px;
  gap: 44px;
  align-items: stretch;
}

.hero-left {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding-top: 2px;
  min-width: 0;
}

.hero-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  background: var(--bg-card);
  border: 1px solid var(--primary-tint);
  padding: 6px 14px;
  border-radius: 999px;
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--primary-dark);
  width: fit-content;
}

.hero-pill-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--primary-color);
}

.hero-left h1 {
  font-size: 2.4rem;
  font-weight: 800;
  color: var(--dark-color);
  line-height: 1.25;
  letter-spacing: -0.02em;
}

.hero-desc {
  font-size: 0.96rem;
  color: var(--ink-secondary);
  line-height: 1.75;
  max-width: 620px;
}

.hero-cta-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.hero-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  padding-top: 4px;
}

/* Hero Embedded Poster Carousel */
.hero-news-ticker {
  margin-top: auto;
  flex: 1;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 16px 18px;
  box-shadow: var(--shadow-sm);
  display: flex;
  flex-direction: column;
  gap: 12px;
  transition: border-color 0.2s ease;
  overflow: hidden;
}

.hero-news-ticker:hover {
  border-color: var(--primary-tint);
}

.ticker-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.ticker-badge-group {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ticker-live-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--primary-color);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.16);
  animation: liveBeacon 1.8s ease-out infinite;
}

.ticker-heading {
  font-size: 0.82rem;
  font-weight: 700;
  color: var(--dark-color);
}

.ticker-counter {
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--bg-subtle);
  color: var(--text-sub);
  font-size: 0.72rem;
  font-weight: 600;
}

.ticker-viewport {
  flex: 1;
  overflow: hidden;
  width: 100%;
  display: flex;
}

.ticker-track {
  display: flex;
  width: 100%;
  transition: transform 0.42s cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.ticker-slide {
  min-width: 100%;
  width: 100%;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

/* Custom Poster Banner inside Each Slide */
.poster-banner {
  position: relative;
  min-height: 156px;
  border-radius: 12px;
  padding: 18px 22px;
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  overflow: hidden;
}

.poster-teal {
  background: linear-gradient(120deg, #0F766E 0%, #0D9488 55%, #14B8A6 100%);
}

.poster-sky {
  background: linear-gradient(120deg, #0369A1 0%, #0284C7 55%, #0EA5E9 100%);
}

.poster-slate {
  background: linear-gradient(120deg, #0F172A 0%, #1E293B 60%, #0F766E 100%);
}

.poster-emerald {
  background: linear-gradient(120deg, #047857 0%, #059669 55%, #0D9488 100%);
}

.poster-bg-grid {
  position: absolute;
  inset: -16px;
  background-image: radial-gradient(rgba(255, 255, 255, 0.18) 1px, transparent 1px);
  background-size: 16px 16px;
  opacity: 0.55;
  pointer-events: none;
  animation: gridDrift 14s linear infinite;
}

.poster-glow-orb {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
  filter: blur(2px);
}

.orb-a {
  width: 180px;
  height: 180px;
  top: -70px;
  right: 40px;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.22) 0%, transparent 70%);
  animation: orbFloatA 6s ease-in-out infinite;
}

.orb-b {
  width: 140px;
  height: 140px;
  bottom: -65px;
  left: -30px;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.14) 0%, transparent 70%);
  animation: orbFloatB 7.5s ease-in-out infinite;
}

.poster-sheen {
  position: absolute;
  top: 0;
  left: -60%;
  width: 45%;
  height: 100%;
  background: linear-gradient(
    105deg,
    transparent 0%,
    rgba(255, 255, 255, 0.04) 35%,
    rgba(255, 255, 255, 0.18) 50%,
    rgba(255, 255, 255, 0.04) 65%,
    transparent 100%
  );
  transform: skewX(-18deg);
  pointer-events: none;
  animation: posterSheen 4.8s ease-in-out infinite;
}

.poster-content {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-width: 72%;
}

.poster-kicker,
.poster-headline,
.poster-subline,
.poster-meta-tags {
  opacity: 0.92;
  transform: translateY(4px);
  transition: opacity 0.4s ease, transform 0.45s cubic-bezier(0.22, 1, 0.36, 1);
}

.ticker-slide.is-active .poster-kicker {
  opacity: 1;
  transform: translateY(0);
  transition-delay: 0.04s;
}

.ticker-slide.is-active .poster-headline {
  opacity: 1;
  transform: translateY(0);
  transition-delay: 0.09s;
}

.ticker-slide.is-active .poster-subline {
  opacity: 1;
  transform: translateY(0);
  transition-delay: 0.14s;
}

.ticker-slide.is-active .poster-meta-tags {
  opacity: 1;
  transform: translateY(0);
  transition-delay: 0.19s;
}

.poster-svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}

.svg-breathe {
  transform-box: fill-box;
  transform-origin: center;
  animation: svgBreathe 3.4s ease-in-out infinite;
}

.svg-spin-slow {
  transform-box: fill-box;
  transform-origin: center;
  animation: svgSpin 18s linear infinite;
}

.svg-float-main {
  animation: floatY 3.6s ease-in-out infinite;
}

.svg-float-pill {
  animation: floatPillY 3s ease-in-out infinite reverse;
}

.svg-ecg-pulse {
  stroke-dasharray: 90;
  stroke-dashoffset: 0;
  animation: ecgTrace 2.4s ease-in-out infinite;
}

@keyframes liveBeacon {
  0% {
    box-shadow: 0 0 0 0 rgba(15, 118, 110, 0.38);
  }
  70% {
    box-shadow: 0 0 0 7px rgba(15, 118, 110, 0);
  }
  100% {
    box-shadow: 0 0 0 0 rgba(15, 118, 110, 0);
  }
}

@keyframes gridDrift {
  0% {
    transform: translate3d(0, 0, 0);
  }
  100% {
    transform: translate3d(16px, 16px, 0);
  }
}

@keyframes orbFloatA {
  0%, 100% {
    transform: translate3d(0, 0, 0) scale(1);
  }
  50% {
    transform: translate3d(-18px, 14px, 0) scale(1.08);
  }
}

@keyframes orbFloatB {
  0%, 100% {
    transform: translate3d(0, 0, 0) scale(1);
  }
  50% {
    transform: translate3d(16px, -10px, 0) scale(1.06);
  }
}

@keyframes posterSheen {
  0%, 35% {
    left: -65%;
  }
  65%, 100% {
    left: 135%;
  }
}

@keyframes svgBreathe {
  0%, 100% {
    transform: scale(0.95);
    opacity: 0.85;
  }
  50% {
    transform: scale(1.06);
    opacity: 1;
  }
}

@keyframes svgSpin {
  from {
    transform: rotate(0deg);
  }
  to {
    transform: rotate(360deg);
  }
}

@keyframes floatY {
  0%, 100% {
    transform: translateY(0px);
  }
  50% {
    transform: translateY(-4px);
  }
}

@keyframes floatPillY {
  0%, 100% {
    transform: translateY(0px);
  }
  50% {
    transform: translateY(-5px);
  }
}

@keyframes ecgTrace {
  0% {
    stroke-dashoffset: 90;
  }
  55%, 100% {
    stroke-dashoffset: 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ticker-live-dot,
  .poster-bg-grid,
  .poster-glow-orb,
  .poster-sheen,
  .svg-breathe,
  .svg-spin-slow,
  .svg-float-main,
  .svg-float-pill,
  .svg-ecg-pulse {
    animation: none;
  }
}

.poster-kicker {
  display: inline-flex;
  width: fit-content;
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
  border: 1px solid rgba(255, 255, 255, 0.25);
  font-size: 0.72rem;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.poster-headline {
  margin: 0;
  font-size: 1.24rem;
  font-weight: 800;
  line-height: 1.25;
  color: #ffffff;
}

.poster-subline {
  margin: 0;
  font-size: 0.8rem;
  color: rgba(255, 255, 255, 0.9);
  line-height: 1.45;
}

.poster-meta-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}

.poster-chip {
  padding: 2px 8px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.16);
  font-size: 0.72rem;
  font-weight: 600;
  color: #ffffff;
}

.poster-art {
  position: relative;
  z-index: 1;
  flex-shrink: 0;
  width: 152px;
  height: 118px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.ticker-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.ticker-tag {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.72rem;
  font-weight: 600;
  flex-shrink: 0;
}

.ticker-tag.teal {
  background: var(--primary-soft);
  color: var(--primary-color);
}

.ticker-tag.sky {
  background: var(--info-soft);
  color: var(--info-color);
}

.ticker-tag.amber {
  background: var(--warning-soft);
  color: var(--warning-color);
}

.ticker-controls {
  display: flex;
  align-items: center;
  gap: 6px;
}

.ticker-dots {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-right: 4px;
}

.ticker-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  border: none;
  padding: 0;
  background: var(--border-color);
  cursor: pointer;
  transition: all 0.2s ease;
}

.ticker-dot.active {
  width: 18px;
  background: var(--primary-color);
}

.ticker-arrow {
  width: 26px;
  height: 26px;
  border-radius: 7px;
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--text-sub);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: var(--transition-fast);
}

.ticker-arrow:hover {
  border-color: var(--primary-color);
  color: var(--primary-color);
  background: var(--primary-soft);
}

.ticker-title {
  margin: 0;
  font-size: 0.96rem;
  font-weight: 700;
  color: var(--dark-color);
  line-height: 1.35;
}

.ticker-desc {
  margin: 0;
  font-size: 0.83rem;
  color: var(--text-sub);
  line-height: 1.55;
}

.ticker-foot {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.ticker-source {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.ticker-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 0.8rem;
  font-weight: 600;
  color: var(--primary-color);
  text-decoration: none;
}

.ticker-link:hover {
  text-decoration: underline;
}

.metric-box {
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius);
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  position: relative;
  overflow: hidden;
  transition: var(--transition);
}

.metric-box::after {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
  opacity: 0;
  transition: opacity 0.22s ease;
}

.metric-box:hover {
  transform: translateY(-4px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.metric-box:hover::after {
  opacity: 1;
}

.metric-val {
  font-size: 1.5rem;
  font-weight: 800;
  color: var(--dark-color);
  line-height: 1.2;
}

.metric-val.teal { color: var(--primary-color); }
.metric-val.green { color: var(--success-color); }

.metric-box span {
  font-size: 0.78rem;
  color: var(--gray-color);
}

/* Auth Card */
.auth-card {
  background: var(--bg-card);
  border-radius: var(--border-radius-lg);
  border: 1px solid var(--border-color);
  box-shadow: 0 16px 40px rgba(15, 23, 42, 0.08);
  padding: 24px;
  display: flex;
  flex-direction: column;
  gap: 15px;
  transition: var(--transition);
}

.auth-card:hover,
.auth-card:focus-within {
  border-color: var(--primary-tint);
  box-shadow: 0 20px 48px rgba(15, 118, 110, 0.11), 0 6px 16px rgba(15, 23, 42, 0.05);
}

.auth-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.auth-card-head h2 {
  font-size: 1.2rem;
  font-weight: 700;
  color: var(--dark-color);
  margin: 0 0 3px;
}

.auth-card-head p {
  font-size: 0.78rem;
  color: var(--gray-light);
  margin: 0;
}

.auth-head-badge {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: var(--primary-soft);
  color: var(--primary-color);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.auth-segmented {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  padding: 4px;
  background: var(--bg-subtle);
  border-radius: 10px;
}

.seg-btn {
  height: 36px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--gray-color);
  font-size: 0.85rem;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  transition: var(--transition-fast);
}

.seg-btn.active {
  background: var(--bg-card);
  color: var(--dark-color);
  font-weight: 600;
  box-shadow: var(--box-shadow-sm);
}

.auth-form {
  display: flex;
  flex-direction: column;
  flex: 1;
}

.login-trust-panel {
  margin-top: auto;
  padding-top: 16px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.trust-panel-head {
  font-size: 0.78rem;
  font-weight: 700;
  color: var(--text-muted);
  letter-spacing: 0.02em;
}

.trust-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.trust-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 9px 12px;
  border-radius: 10px;
  background: var(--bg-page);
  border: 1px solid var(--border-subtle);
  transition: var(--transition-fast);
}

.trust-item:hover {
  background: var(--primary-soft);
  border-color: var(--primary-tint);
  transform: translateX(4px);
}

.trust-icon {
  color: var(--primary-color);
  margin-top: 2px;
  flex-shrink: 0;
  transition: transform 0.2s ease;
}

.trust-item:hover .trust-icon {
  transform: scale(1.12);
}

.trust-item strong {
  display: block;
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--text-main);
  margin-bottom: 1px;
}

.trust-item span {
  display: block;
  font-size: 0.75rem;
  color: var(--text-muted);
  line-height: 1.4;
}

.auth-form .form-group {
  margin-bottom: 12px;
}

.email-domain-hints {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 7px;
}

.domain-chip {
  padding: 3px 9px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-page);
  color: var(--text-sub);
  font-size: 0.74rem;
  cursor: pointer;
  transition: all 0.15s ease;
}

.domain-chip:hover {
  border-color: var(--primary-color);
  background: var(--primary-soft);
  color: var(--primary-color);
}

.input-icon-wrap {
  position: relative;
}

.input-icon {
  position: absolute;
  left: 12px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--gray-light);
  pointer-events: none;
}

.input-icon-wrap .form-control {
  padding-left: 36px;
}

.input-has-right {
  padding-right: 38px;
}

.input-toggle-eye {
  position: absolute;
  right: 10px;
  top: 50%;
  transform: translateY(-50%);
  border: none;
  background: transparent;
  color: var(--gray-light);
  cursor: pointer;
  padding: 4px;
  display: inline-flex;
}

.label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 6px;
}

.link-btn {
  background: none;
  border: none;
  padding: 0;
  color: var(--primary-color);
  font-family: inherit;
  font-size: 0.8rem;
  font-weight: 600;
  cursor: pointer;
}

.link-btn:hover {
  text-decoration: underline;
}

.code-row {
  display: flex;
  gap: 8px;
}

.code-row .form-control {
  flex: 1;
  min-width: 0;
  letter-spacing: 1px;
}

.btn-code {
  min-width: 110px;
  padding: 0 12px;
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius-sm);
  background: var(--primary-soft);
  color: var(--primary-dark);
  font-family: inherit;
  font-size: 0.8rem;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: var(--transition-fast);
}

.btn-code:hover:not(:disabled) {
  background: var(--primary-color);
  color: #FFFFFF;
}

.btn-code:disabled {
  background: var(--bg-subtle);
  border-color: var(--border-color);
  color: var(--gray-light);
  cursor: not-allowed;
}

.code-tip {
  margin: 5px 0 0;
  font-size: 0.74rem;
  color: var(--gray-light);
}

.auth-submit-btn {
  width: 100%;
  height: 44px;
  margin-top: 4px;
}

.auth-card-foot {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 0.75rem;
  color: var(--gray-light);
}

.security-note {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--gray-color);
}

.switch-tip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.turnstile-box {
  display: flex;
  justify-content: center;
}

/* Home Sections */
.home-section {
  margin-bottom: 36px;
}

.section-icon-badge {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: var(--primary-soft);
  color: var(--primary-color);
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.services-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 18px;
}

.service-card {
  position: relative;
  overflow: hidden;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  border-radius: var(--border-radius-lg);
  padding: 22px;
  box-shadow: var(--box-shadow);
  transition: var(--transition);
}

.service-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, var(--primary-color), var(--secondary-color));
  transform: scaleX(0);
  transform-origin: left;
  transition: transform 0.28s cubic-bezier(0.22, 1, 0.36, 1);
}

.service-card:hover {
  transform: translateY(-5px);
  border-color: var(--primary-tint);
  box-shadow: var(--box-shadow-hover);
}

.service-card:hover::before {
  transform: scaleX(1);
}

.service-icon {
  width: 44px;
  height: 44px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 14px;
  transition: transform 0.25s cubic-bezier(0.22, 1, 0.36, 1), box-shadow 0.25s ease;
}

.service-card:hover .service-icon {
  transform: scale(1.08) translateY(-2px);
  box-shadow: 0 6px 14px rgba(15, 118, 110, 0.14);
}

.service-icon.teal { background: var(--primary-soft); color: var(--primary-color); }
.service-icon.sky { background: var(--info-soft); color: var(--info-color); }
.service-icon.green { background: var(--success-soft); color: var(--success-color); }
.service-icon.amber { background: var(--warning-soft); color: var(--warning-color); }

.service-card h3 {
  font-size: 1rem;
  font-weight: 700;
  color: var(--dark-color);
  margin-bottom: 6px;
  transition: color 0.2s ease;
}

.service-card:hover h3 {
  color: var(--primary-color);
}

.service-card p {
  font-size: 0.84rem;
  color: var(--ink-secondary);
  line-height: 1.65;
  margin: 0;
}

/* Forgot Password Box */
.forgot-info-box {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 12px 14px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-tint);
  border-radius: var(--border-radius-sm);
  color: var(--primary-dark);
  font-size: 0.8rem;
  line-height: 1.55;
  margin-bottom: 16px;
}

.forgot-info-box p {
  margin: 0;
}

.forgot-actions {
  display: flex;
  gap: 10px;
  margin-top: 8px;
}

@media (max-width: 1040px) {
  .hero-inner {
    grid-template-columns: 1fr;
    gap: 32px;
  }

  .services-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .hero-workspace {
    padding: 28px 0 32px;
  }

  .hero-inner {
    padding: 0 16px;
  }

  .hero-left h1 {
    font-size: 1.75rem;
  }

  .hero-metrics,
  .services-grid {
    grid-template-columns: 1fr;
  }

  .poster-banner {
    padding: 16px;
  }

  .poster-content {
    max-width: 100%;
  }

  .poster-art {
    display: none;
  }
}
</style>

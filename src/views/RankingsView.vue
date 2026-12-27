<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useDialog, useMessage } from 'naive-ui'
import { ArrowDownWideNarrow, Download, Gauge, Medal, RefreshCw, Search, Trophy, Zap } from '@lucide/vue'
import { api } from '../api'
import {
  refreshDashboard,
  regionDisplayName,
  regionSortPosition,
  state,
} from '../store'
import AppSelect from '../components/AppSelect.vue'
import RegionFlag from '../components/RegionFlag.vue'
import type { ScanResult, TestRound } from '../types'

const message = useMessage()
const dialog = useDialog()
const region = ref('all')
const sortMode = ref('score')
const sortOptions = [
  { label: '综合评分', value: 'score' },
  { label: '延迟优先', value: 'latency' },
  { label: '速度优先', value: 'speed' },
  { label: '丢包率优先', value: 'loss' },
]
const search = ref('')
const loading = ref(false)
const rows = ref<ScanResult[]>([])
const detail = ref<ScanResult | null>(null)
const detailRounds = ref<TestRound[]>([])
const retesting = ref('')
const batchRunning = ref(false)
const batchDone = ref(0)
const batchTotal = ref(0)
const MAX_BATCH_RETESTS = 12
const PAGE_SIZE = 80
const visibleLimit = ref(PAGE_SIZE)

const regionLabel = computed(() => {
  if (region.value === 'global') return '全球其他地区'
  return regionDisplayName(region.value)
})
const regionTabs = computed(() => {
  const preferred = state.regions.map((item) => ({ key: item.key, name: item.name }))
  const seen = new Set(preferred.map((item) => item.key))
  const extras: Array<{ key: string; name: string }> = []
  for (const row of rows.value) {
    const key = (row.region || 'unknown').trim().toLowerCase()
    if (!key || seen.has(key) || key === 'global' || key === 'unknown') continue
    seen.add(key)
    extras.push({ key, name: regionDisplayName(key) })
  }
  extras.sort((left, right) => regionSortPosition(left.key) - regionSortPosition(right.key))
  return [
    { key: 'all', name: '全部' },
    ...preferred,
    ...extras,
    { key: 'global', name: '全球其他' },
    { key: 'unknown', name: '未知地区' },
  ]
})
function inRegionGroup(row: ScanResult) {
  if (region.value === 'all') return true
  if (region.value === 'global') {
    return row.region !== 'unknown' && !state.regions.some((item) => item.key === row.region)
  }
  if (region.value === 'unknown') return row.region === 'unknown'
  return row.region === region.value
}
const filtered = computed(() => {
  const query = search.value.trim().toLowerCase()
  const list = rows.value.filter((row) =>
    (!query ||
      row.ip.includes(query) ||
      row.colo.toLowerCase().includes(query) ||
      row.regionName.toLowerCase().includes(query) ||
      row.source.toLowerCase().includes(query)) &&
    inRegionGroup(row),
  )
  return list.sort((a, b) => {
    // 正式通过的结果永远排在参考结果之前，再按当前排序方式从最好到最差。
    const passA = a.status === 'passed' ? 0 : 1
    const passB = b.status === 'passed' ? 0 : 1
    if (passA !== passB) return passA - passB
    if (sortMode.value === 'latency') return a.latency - b.latency
    if (sortMode.value === 'speed') return b.speedMbS - a.speedMbS
    if (sortMode.value === 'loss') return a.loss - b.loss
    const byScore = score(b) - score(a)
    if (Math.abs(byScore) > 0.0001) return byScore
    return b.speedMbS - a.speedMbS || a.latency - b.latency
  })
})
const visibleRows = computed(() => filtered.value.slice(0, visibleLimit.value))
const hiddenCount = computed(() => Math.max(0, filtered.value.length - visibleRows.value.length))

function score(row: ScanResult) {
  const speedScore = Math.min(100, row.speedMbS * 3.2)
  const latencyScore = Math.max(0, 100 - row.latency / 3)
  return speedScore * 0.60 + latencyScore * 0.30 + Math.max(0, 100 - row.loss * 5) * 0.10
}

function nodeKey(row: ScanResult) {
  return `${row.ip}:${row.port}`
}

function parseServerTime(value?: string) {
  const text = value?.trim()
  if (!text) return null
  const parsed = new Date(text.replace(' ', 'T')).getTime()
  return Number.isFinite(parsed) ? parsed : null
}

function latestTestTime(row: ScanResult) {
  return parseServerTime(row.retestedAt) || parseServerTime(row.testedAt)
}

function isStale(row: ScanResult) {
  const tested = latestTestTime(row)
  if (!tested) return false
  return Date.now() - tested >= 24 * 60 * 60 * 1000
}

function needsRetest(row: ScanResult) {
  return row.status === 'passed' && (row.retestStatus === 'degraded' || isStale(row))
}

function statusLabel(row: ScanResult) {
  if (row.status === 'passed') return '完整通过'
  if (row.status === 'latency_below') return '未达延迟'
  if (row.status === 'speed_below') return '速度偏低'
  if (row.status === 'latency_unstable') return '延迟不稳'
  if (row.status === 'speed_unstable') return '速度不稳'
  if (row.status === 'download_failed') return '下载失败'
  if (row.status === 'quota_full') return '超出配额'
  if (row.status === 'latency_failed') return '延迟失败'
  if (row.status === 'https_failed') return 'HTTPS 失败'
  return row.status || '参考'
}

function formatDelta(value?: number | null) {
  if (value == null || !Number.isFinite(value)) return ''
  return `${value > 0 ? '+' : ''}${value.toFixed(0)}%`
}

function shortSource(source: string) {
  const parts = source.split('/').map((part) => part.trim()).filter(Boolean)
  if (parts.length <= 1) return source || '—'
  return `${parts[0]} +${parts.length - 1}`
}

const passedCount = computed(() => filtered.value.filter((row) => row.status === 'passed').length)
const attentionTargets = computed(() => filtered.value.filter(needsRetest).slice(0, MAX_BATCH_RETESTS))
const attentionCount = computed(() => filtered.value.filter(needsRetest).length)
const sortLabel = computed(() => {
  if (sortMode.value === 'latency') return '延迟优先'
  if (sortMode.value === 'speed') return '速度优先'
  if (sortMode.value === 'loss') return '丢包率优先'
  return '综合评分'
})
const sortHint = computed(() => {
  if (sortMode.value === 'latency') return '按真连接平均延迟从低到高'
  if (sortMode.value === 'speed') return '按真实下载速度从高到低'
  if (sortMode.value === 'loss') return '按丢包率从低到高'
  return '下载速度 60% + 真连接延迟 30% + 丢包率 10%'
})

async function load() {
  loading.value = true
  try {
    const scanId = state.selectedScanId || state.dashboard.latestScanId || undefined
    rows.value = await api.getResults(scanId, undefined)
  } catch (error) {
    message.error(String(error))
  } finally {
    loading.value = false
  }
}

async function refreshAll() {
  await refreshDashboard()
  await load()
}

function openDetail(row: ScanResult) {
  detail.value = row
  detailRounds.value = row.rounds?.length ? row.rounds : [
    {
      phase: 'latency',
      round: 1,
      latencyMs: row.latency,
      speedMbS: null,
      ok: true,
      message: `数据库记录：平均真连接延迟 ${row.latency.toFixed(1)} ms，抖动 ${row.jitter.toFixed(1)} ms，丢包 ${row.loss.toFixed(1)}%`,
    },
    {
      phase: 'download',
      round: 1,
      latencyMs: null,
      speedMbS: row.speedMbS,
      ok: true,
      message: `数据库记录：实际下载 ${row.speedMbS.toFixed(2)} MB/s（${row.speedMbps.toFixed(1)} Mbps）`,
    },
  ]
}

async function retest(row: ScanResult) {
  const key = nodeKey(row)
  retesting.value = key
  try {
    const scanId = state.selectedScanId || state.dashboard.latestScanId || undefined
    const outcome = await api.retestIp(row.ip, row.port, scanId)
    row.rounds = outcome.rounds
    if (outcome.result) {
      Object.assign(row, outcome.result, { rounds: outcome.rounds })
      if (detail.value && nodeKey(detail.value) === key) {
        detail.value = row
        detailRounds.value = outcome.rounds
      }
      await refreshAll()
      if (detail.value) {
        detail.value =
          rows.value.find((item) => nodeKey(item) === key) || detail.value
      }
      if (outcome.ok) message.success(outcome.message)
      else message.warning(outcome.message)
    } else {
      message.warning(outcome.message)
    }
  } catch (error) {
    message.error(String(error))
  } finally {
    retesting.value = ''
  }
}

function batchRetest() {
  const hasAttentionTargets = attentionTargets.value.length > 0
  const targets = hasAttentionTargets
    ? [...attentionTargets.value]
    : filtered.value
        .filter((row) => row.status === 'passed')
        .slice(0, MAX_BATCH_RETESTS)
  if (!targets.length) {
    message.info('当前筛选下没有可复测的正式通过结果')
    return
  }
  dialog.warning({
    title: '批量复测确认',
    content: hasAttentionTargets
      ? `将依次复测 ${targets.length} 个降速或超过 24 小时未复测的 IP。每条都会重新执行 HTTPS 真连接、多轮延迟、连接稳定性以及两次完整下载测试，避免同时测速互相抢带宽。按当前设置可能持续约 3–8 分钟。`
      : `当前没有降速或过期节点，将对排名靠前的 ${targets.length} 个正式结果依次执行两次完整下载复测。按当前设置可能持续约 3–8 分钟。`,
    positiveText: '开始复测',
    negativeText: '取消',
    onPositiveClick: async () => {
      batchRunning.value = true
      batchDone.value = 0
      batchTotal.value = targets.length
      let passed = 0
      let failed = 0
      try {
        const scanId = state.selectedScanId || state.dashboard.latestScanId || undefined
        for (const row of targets) {
          try {
            const outcome = await api.retestIp(row.ip, row.port, scanId)
            row.rounds = outcome.rounds
            if (outcome.result) {
              Object.assign(row, outcome.result, { rounds: outcome.rounds })
            }
            if (outcome.ok) passed += 1
            else failed += 1
          } catch {
            failed += 1
          } finally {
            batchDone.value += 1
          }
        }
        await refreshAll()
        message.success(`批量复测完成：通过 ${passed}，未通过或已降级 ${failed}`)
      } finally {
        batchRunning.value = false
      }
    },
  })
}

onMounted(load)
watch(
  () => [state.selectedScanId, state.dashboard.latestScanId],
  () => void load(),
)
watch([region, search, sortMode], () => {
  visibleLimit.value = PAGE_SIZE
})
</script>

<template>
  <div class="page rankings-page">
    <header class="page-header">
      <div>
        <h2>地区排名</h2>
        <p>按实际 colo 归到国家与城市；日本显示东京/大阪，美国显示具体机房城市。</p>
      </div>
      <div class="header-actions">
        <button class="btn-ghost" :disabled="batchRunning || retesting !== ''" @click="batchRetest">
          <RefreshCw :size="14" :class="{ spinning: batchRunning }" />
          {{
            batchRunning
              ? `复测中 ${batchDone}/${batchTotal}`
              : attentionCount
                ? `复测降速/过期 (${attentionCount})`
                : '批量复测'
          }}
        </button>
        <button class="btn-ghost" @click="refreshAll"><RefreshCw :size="14" />刷新</button>
        <button class="btn-primary" @click="state.activeView = 'export'"><Download :size="14" />导出结果</button>
      </div>
    </header>

    <section class="rank-top">
      <div class="glass-card rank-summary">
        <div class="rank-medal"><Trophy :size="24" /></div>
        <div><span>当前结果</span><strong>{{ filtered.length }} <small>条（正式 {{ passedCount }} 条）</small></strong></div>
      </div>
      <div class="glass-card rank-summary">
        <div class="rank-medal blue"><Gauge :size="24" /></div>
        <div><span>最低延迟</span><strong>{{ filtered.length ? Math.min(...filtered.map(r => r.latency)).toFixed(1) : '—' }} <small>ms</small></strong></div>
      </div>
      <div class="glass-card rank-summary">
        <div class="rank-medal violet"><Zap :size="24" /></div>
        <div><span>最高下载</span><strong>{{ filtered.length ? Math.max(...filtered.map(r => r.speedMbS)).toFixed(2) : '—' }} <small>MB/s</small></strong></div>
      </div>
      <div class="glass-card rank-summary">
        <div class="rank-medal green"><Medal :size="24" /></div>
        <div><span>平均丢包率</span><strong>{{ filtered.length ? (filtered.reduce((a, r) => a + r.loss, 0) / filtered.length).toFixed(1) : '—' }} <small>%</small></strong></div>
      </div>
    </section>

    <section class="glass-card rank-body">
      <div class="rank-toolbar">
        <div class="region-tabs">
          <button
            v-for="item in regionTabs"
            :key="item.key"
            class="region-tab"
            :class="{ active: region === item.key }"
            @click="region = item.key"
          ><RegionFlag :code="item.key" :width="17" /> {{ item.name }}</button>
        </div>
        <div class="rank-tools">
          <div class="search-box"><Search :size="13" /><input v-model="search" placeholder="搜索 IP / 城市 / colo" /></div>
          <div class="sort-select" title="排序方式"><ArrowDownWideNarrow :size="13" />
            <AppSelect v-model="sortMode" :options="sortOptions" plain aria-label="排序方式" />
          </div>
        </div>
      </div>

      <div class="rank-caption">
        <span class="caption-main">{{ regionLabel }} · Top {{ filtered.length }} · 正式 {{ passedCount }} / 参考 {{ filtered.length - passedCount }}</span>
        <span v-if="attentionCount" class="attention-badge">
          <i></i>{{ attentionCount }} 条降速或超过 24h 未复测
        </span>
        <span class="sort-badge">
          <i></i>当前排序 · <strong>{{ sortLabel }}</strong><em>{{ sortHint }}</em>
        </span>
      </div>
      <div class="rank-note">正式通过的结果始终排在参考结果之前；延迟为真实 HTTPS 请求完整响应耗时（参考 v2rayN RealPing，每轮固定候选 IP 与正确 SNI），国家/城市由 CF-RAY 与 trace 一致的真实入口 colo 推导，多轮 colo 漂移自动排除，不按 IP 段猜测。复测会执行两次完整下载取均值并要求一致率 ≥ 60%，较上次下降 ≥ 30% 标记为降速；未达标 IP 仅展示，不进入正式导出。</div>

      <div class="table-wrap">
        <div class="rank-row table-head">
          <span>#</span><span>IP</span><span>端口</span><span>国家 / 城市</span><span>colo</span><span>延迟</span><span>下载 / 复测</span><span>下载 Mbps</span><span>丢包率</span><span>来源</span><span>状态</span><span>操作</span>
        </div>
        <div
          v-for="(row, index) in visibleRows"
          :key="row.id"
          class="rank-row"
          :class="{ degraded: row.retestStatus === 'degraded' || isStale(row) }"
        >
          <span class="rank-index" :class="{ top: index < 3 }">{{ String(index + 1).padStart(2, '0') }}</span>
          <span class="ip mono" :title="row.ip">{{ row.ip }}</span>
          <span class="mono">{{ row.port }}</span>
          <span><span class="region-tag" :title="row.regionName">{{ row.regionName }}</span></span>
          <span class="colo">{{ row.colo || '—' }}</span>
          <span class="latency">{{ row.latency.toFixed(1) }} ms</span>
          <span class="speed-cell">
            <strong class="speed">{{ row.speedMbS.toFixed(2) }}</strong>
            <em
              v-if="row.speedDeltaPct != null"
              :class="row.speedDeltaPct <= -30 ? 'delta-down' : row.speedDeltaPct >= 20 ? 'delta-up' : 'delta-flat'"
            >较上次 {{ formatDelta(row.speedDeltaPct) }}</em>
            <em v-else-if="row.downloadStability > 0" class="delta-flat">一致率 {{ row.downloadStability.toFixed(0) }}%</em>
          </span>
          <span class="mbps">{{ row.speedMbps.toFixed(1) }}</span>
          <span :class="{ warn: row.loss > 5 }">{{ row.loss.toFixed(1) }}%</span>
          <span class="source" :title="row.source">{{ shortSource(row.source) }}</span>
          <span class="status-stack">
            <span class="status" :class="{ ref: row.status !== 'passed' }">
              <i></i>{{ statusLabel(row) }}
            </span>
            <em v-if="row.retestStatus === 'degraded'" class="retest-tag down">
              降速 {{ formatDelta(row.speedDeltaPct) }}
            </em>
            <em v-else-if="row.status === 'passed' && isStale(row)" class="retest-tag stale">超过 24h</em>
            <em v-else-if="row.retestCount > 0" class="retest-tag">
              已复测 {{ row.retestCount }} 次
            </em>
          </span>
          <span class="row-actions">
            <button class="link-btn" @click="openDetail(row)">详情</button>
            <button class="link-btn accent" :disabled="retesting !== '' || batchRunning" @click="retest(row)">
              {{ retesting === nodeKey(row) ? '测速中' : '复测' }}
            </button>
          </span>
        </div>
        <div v-if="!filtered.length" class="empty-state">
          <Trophy :size="30" />
          <span>{{ loading ? '加载中…' : '该地区暂无完整测速通过的结果' }}</span>
          <small>只有真实完成下载测速并达到阈值的 IP 才会出现在这里。</small>
        </div>
        <div v-else-if="hiddenCount > 0" class="rank-load-more">
          <span>已显示 {{ visibleRows.length }} / {{ filtered.length }} 条，分段渲染以保持滚动流畅</span>
          <button class="btn-ghost" @click="visibleLimit += PAGE_SIZE">
            再显示 {{ Math.min(PAGE_SIZE, hiddenCount) }} 条
          </button>
        </div>
      </div>
    </section>

    <div v-if="detail" class="detail-mask" @click.self="detail = null">
      <section class="detail-card glass-card">
        <header class="detail-head">
          <div>
            <div class="detail-kicker">IP DETAIL · 真实测速记录</div>
            <h3 class="mono">{{ detail.ip }}:{{ detail.port }}</h3>
            <p>{{ detail.regionName }} · {{ detail.colo || 'colo 未知' }} · 来源 {{ detail.source }}</p>
          </div>
          <button class="detail-close" @click="detail = null">×</button>
        </header>
        <div class="detail-metrics">
          <div><span>平均延迟</span><strong>{{ detail.latency.toFixed(1) }} ms</strong></div>
          <div><span>抖动</span><strong>{{ detail.jitter.toFixed(1) }} ms</strong></div>
          <div><span>连接稳定性</span><strong>{{ detail.stability.toFixed(0) }} %</strong></div>
          <div><span>实际下载</span><strong>{{ detail.speedMbS.toFixed(2) }} MB/s</strong></div>
          <div><span>下载一致率</span><strong>{{ detail.downloadStability > 0 ? `${detail.downloadStability.toFixed(0)} %` : '—' }}</strong></div>
          <div><span>较上次速度</span><strong>{{ detail.speedDeltaPct != null ? formatDelta(detail.speedDeltaPct) : '—' }}</strong></div>
          <div><span>换算 Mbps</span><strong>{{ detail.speedMbps.toFixed(1) }} Mbps</strong></div>
          <div><span>丢包率</span><strong>{{ detail.loss.toFixed(1) }} %</strong></div>
          <div><span>综合评分</span><strong>{{ score(detail).toFixed(1) }}</strong></div>
        </div>
        <div class="detail-retest-line">
          <span
            class="retest-state"
            :class="{ degraded: detail.retestStatus === 'degraded', improved: detail.retestStatus === 'improved' }"
          >
            复测状态：
            {{
              detail.retestStatus === 'degraded'
                ? '已降速'
                : detail.retestStatus === 'improved'
                  ? '已提速'
                  : detail.retestStatus === 'stable'
                    ? '稳定'
                    : detail.retestStatus === 'failed'
                      ? '复测未通过'
                      : detail.retestStatus === 'fresh'
                        ? '本轮新测'
                        : '未复测'
            }}
          </span>
          <span v-if="detail.retestedAt">最近复测：{{ detail.retestedAt }}（第 {{ detail.retestCount }} 次）</span>
          <span v-if="detail.previousSpeedMbS != null">上次下载：{{ detail.previousSpeedMbS.toFixed(2) }} MB/s</span>
        </div>
        <div class="detail-section-title">逐轮测试记录</div>
        <div class="round-list">
          <div v-for="(round, index) in detailRounds" :key="index" class="round-row" :class="{ fail: !round.ok }">
            <span class="round-phase">{{ round.phase }}</span>
            <span class="round-no">#{{ round.round }}</span>
            <span class="round-value">{{ round.latencyMs != null ? `${round.latencyMs.toFixed(1)} ms` : round.speedMbS != null ? `${round.speedMbS.toFixed(2)} MB/s` : '—' }}</span>
            <span class="round-message">{{ round.message }}</span>
          </div>
          <div v-if="!detailRounds.length" class="empty-note">暂无逐轮记录，请点击“复测”重新执行完整测试。</div>
        </div>
        <div class="detail-rule">
          <strong>复测与评分规则</strong>
          <span>速度 60% · 延迟 30% · 丢包 10%。复测要求延迟达标、连接稳定性 ≥ 50%、两次完整下载均达标且一致率 ≥ 60%，两次速度取均值；较上次下降 ≥ 30% 会标记降速。</span>
        </div>
        <footer class="detail-actions">
          <button class="btn-ghost" @click="detail = null">关闭</button>
          <button class="btn-primary" :disabled="retesting !== '' || batchRunning" @click="detail && retest(detail)">
            {{ detail && retesting === nodeKey(detail) ? '正在重新测速…' : '重新测速' }}
          </button>
        </footer>
      </section>
    </div>
  </div>
</template>

<style scoped>
.rankings-page { gap: 14px; }
.header-actions { display: flex; gap: 8px; }
.rank-top { display: grid; grid-template-columns: repeat(4, 1fr); gap: 11px; }
.rank-summary { display: flex; align-items: center; gap: 13px; padding: 14px 16px; }
.rank-medal { display: grid; place-items: center; width: 39px; height: 39px; border-radius: 10px; color: #e7bd69; background: rgba(211, 165, 72, 0.13); }
.rank-medal.blue { color: #7e9dff; background: rgba(91, 123, 232, 0.14); }
.rank-medal.violet { color: #b083ff; background: rgba(145, 90, 237, 0.13); }
.rank-medal.green { color: #5bdc9b; background: rgba(46, 183, 120, 0.13); }
.rank-summary div:last-child { display: flex; flex-direction: column; gap: 4px; }
.rank-summary span { color: #7180a1; font-size: 11.5px; }
.rank-summary strong { color: #eaf0ff; font-size: 22px; line-height: 1; }
.rank-summary small { color: #607092; font-size: 11px; font-weight: 400; }
.rank-body { padding: 14px; }
.rank-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.region-tabs { display: flex; gap: 4px; flex-wrap: wrap; }
.region-tab { height: 30px; border: 1px solid transparent; border-radius: 6px; background: transparent; color: #7282a6; font-size: 11.5px; padding: 0 10px; cursor: pointer; }
.region-tab:hover { color: #b8c8ec; }
.region-tab.active { border-color: rgba(108, 139, 255, 0.35); background: rgba(70, 99, 213, 0.16); color: #cfdbfa; }
.rank-tools { display: flex; align-items: center; gap: 7px; }
.search-box { display: flex; align-items: center; gap: 5px; height: 31px; padding: 0 9px; border: 1px solid var(--line); border-radius: 6px; color: #667897; }
.search-box input { width: 130px; border: 0; outline: 0; background: transparent; color: #c8d5f1; font-size: 11.5px; }
.sort-select { display: flex; align-items: center; gap: 5px; height: 31px; padding: 0 7px; border: 1px solid var(--line); border-radius: 6px; color: #7b8cae; }
.sort-select :deep(.app-select) { min-width: 96px; }
.sort-select:focus-within { border-color: rgba(108, 139, 255, 0.42); }
.rank-caption { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px 12px; margin: 14px 1px 5px; color: #9eafd1; font-size: 12px; }
.caption-main { color: #9eafd1; }
.sort-badge { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 5px; padding: 4px 9px; border: 1px solid rgba(108, 139, 255, 0.26); border-radius: 6px; background: rgba(70, 99, 213, 0.12); color: #a8baea; font-size: 11.5px; }
.sort-badge i { width: 5px; height: 5px; border-radius: 50%; background: #7e9dff; box-shadow: 0 0 6px rgba(126, 157, 255, 0.7); }
.sort-badge strong { color: #dbe6ff; font-weight: 600; }
.sort-badge em { color: #8fa3cd; font-style: normal; }
.attention-badge { display: inline-flex; align-items: center; gap: 5px; padding: 4px 9px; border: 1px solid rgba(240, 91, 102, 0.28); border-radius: 6px; background: rgba(217, 67, 80, 0.12); color: #f3a2a9; font-size: 11.5px; }
.attention-badge i { width: 5px; height: 5px; border-radius: 50%; background: #f05b66; box-shadow: 0 0 6px rgba(240, 91, 102, 0.7); }
.rank-note { margin: 0 1px 8px; color: #5e6d8d; font-size: 11px; line-height: 1.55; }
.table-wrap { overflow-x: auto; border-top: 1px solid rgba(108, 133, 255, 0.1); }
.rank-row { display: grid; grid-template-columns: 32px minmax(220px, 1.2fr) 44px 96px 42px 60px 100px 58px 42px minmax(62px, 0.7fr) 96px 72px; align-items: center; min-width: 930px; min-height: 48px; border-bottom: 1px solid rgba(109, 134, 198, 0.07); color: #9aabd0; font-size: 12px; }
.rank-row.degraded { background: linear-gradient(90deg, rgba(217, 67, 80, 0.06), transparent 42%); }
.rank-row.table-head { min-height: 32px; color: #5f7091; font-size: 11px; }
.rank-row > span { padding: 0 5px; min-width: 0; white-space: nowrap; }
.rank-index { color: #536384; font-family: var(--mono); }
.rank-index.top { color: #e0b56d; font-weight: 700; }
.ip { color: #dfe8ff; font-size: 11.5px; overflow: hidden; text-overflow: ellipsis; }
.colo { color: #94a8dc; font-family: var(--mono); }
.latency { color: #6fc0f5; }
.speed { color: #73dda5; font-weight: 600; }
.speed-cell { display: flex; flex-direction: column; align-items: flex-start; gap: 1px; line-height: 1.15; }
.speed-cell em { font-style: normal; font-size: 9.5px; letter-spacing: 0.01em; }
.speed-cell .delta-down { color: #f07c86; }
.speed-cell .delta-up { color: #70dba6; }
.speed-cell .delta-flat { color: #6e7f9f; }
.mbps { color: #7f90b0; }
.warn { color: #e2a167; }
.source { color: #69799d; font-size: 11px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.status-stack { display: flex; flex-direction: column; align-items: flex-start; gap: 2px; line-height: 1.15; }
.status { display: flex; align-items: center; gap: 4px; color: #5ed898; font-size: 11px; white-space: nowrap; }
.status i { width: 4px; height: 4px; border-radius: 50%; background: #4ed48d; box-shadow: 0 0 5px rgba(78, 212, 141, 0.6); }
.status.ref { color: #e0b364; }
.status.ref i { background: #e0b364; box-shadow: 0 0 5px rgba(224, 179, 100, 0.6); }
.retest-tag { font-style: normal; font-size: 9.5px; color: #7f93be; }
.retest-tag.down { color: #f07c86; }
.retest-tag.stale { color: #e3ae62; }
.region-tag { display: inline-block; max-width: 100%; padding: 2px 5px; border-radius: 4px; background: rgba(96, 129, 239, 0.13); color: #9db4f2; font-size: 11px; overflow: hidden; text-overflow: ellipsis; vertical-align: middle; }
.empty-state { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 55px 10px; color: #5b6b8b; font-size: 12px; }
.empty-state svg { color: #52678e; opacity: 0.6; }
.empty-state small { color: #4c5b77; font-size: 11px; }
.rank-load-more { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 10px; padding: 9px 12px; border: 1px solid rgba(104, 132, 214, 0.16); border-radius: 8px; background: rgba(14, 21, 40, 0.55); color: #7788b0; font-size: 11.5px; }
.rank-load-more .btn-ghost { padding: 4px 12px; font-size: 11.5px; }
.row-actions { display: flex; gap: 4px; align-items: center; }
.link-btn { border: 0; background: transparent; color: #8195c5; font-size: 11.5px; padding: 3px 2px; cursor: pointer; white-space: nowrap; }
.link-btn:hover { color: #d7e2ff; }
.link-btn.accent { color: #6fc0f5; }
.link-btn:disabled { opacity: .45; cursor: wait; }
.spinning { animation: spin 1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
.detail-mask { position: fixed; inset: 38px 0 0; z-index: 80; display: grid; place-items: center; padding: 30px; background: rgba(3, 7, 18, .62); backdrop-filter: blur(8px); }
.detail-card { width: min(720px, 92vw); max-height: 82vh; overflow: auto; padding: 20px 22px; background: linear-gradient(150deg, rgba(16, 25, 50, .98), rgba(9, 15, 32, .98)); border-color: rgba(112, 142, 255, .26); box-shadow: 0 28px 90px rgba(0,0,0,.45); }
.detail-head { display: flex; justify-content: space-between; gap: 16px; }
.detail-kicker { color: #7286b4; font-size: 11px; letter-spacing: .16em; }
.detail-head h3 { margin: 5px 0 4px; color: #eef4ff; font-size: 20px; letter-spacing: .02em; }
.detail-head p { margin: 0; color: #8192b7; font-size: 12px; }
.detail-close { width: 28px; height: 28px; border: 1px solid rgba(113, 139, 207, .2); border-radius: 7px; background: transparent; color: #8fa2ca; font-size: 19px; cursor: pointer; }
.detail-metrics { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-top: 17px; }
.detail-metrics div { padding: 10px 12px; border: 1px solid rgba(112, 140, 211, .14); border-radius: 9px; background: rgba(86, 112, 190, .08); }
.detail-metrics span { display: block; color: #7b8db4; font-size: 11px; }
.detail-metrics strong { display: block; margin-top: 5px; color: #e8efff; font-size: 14px; }
.detail-retest-line { display: flex; flex-wrap: wrap; gap: 6px 14px; margin-top: 10px; padding: 8px 10px; border: 1px solid rgba(112, 140, 211, .13); border-radius: 8px; background: rgba(55, 78, 145, .08); color: #8192b7; font-size: 11.5px; }
.retest-state { color: #a9bade; font-weight: 600; }
.retest-state.degraded { color: #f07c86; }
.retest-state.improved { color: #70dba6; }
.detail-section-title { margin: 18px 0 8px; color: #b9c8e8; font-size: 12.5px; font-weight: 700; }
.round-list { border-top: 1px solid rgba(110, 137, 205, .12); }
.round-row { display: grid; grid-template-columns: 64px 32px 92px 1fr; gap: 8px; align-items: center; min-height: 34px; border-bottom: 1px solid rgba(110, 137, 205, .07); font-size: 11.5px; color: #9cabd0; }
.round-row.fail { color: #d79a82; }
.round-phase { color: #7f94c2; font-family: var(--mono); text-transform: uppercase; font-size: 11px; }
.round-value { color: #6fc0f5; font-family: var(--mono); }
.round-row.fail .round-value { color: #e29b7d; }
.detail-rule { display: flex; gap: 12px; margin-top: 16px; padding: 10px 12px; border: 1px solid rgba(94, 179, 255, .14); border-radius: 8px; background: rgba(45, 93, 175, .08); color: #8192b5; font-size: 11.5px; line-height: 1.55; }
.detail-rule strong { flex: 0 0 auto; color: #9db8ea; }
.detail-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 18px; }
@media (max-width: 1200px) {
  .rank-top { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .rank-body { padding: 12px; }
}

@media (max-width: 1180px) {
  .detail-metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>

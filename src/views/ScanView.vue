<script setup lang="ts">
import { computed } from 'vue'
import { useMessage } from 'naive-ui'
import {
  Activity,
  Ban,
  ChevronRight,
  CircleCheck,
  Clock3,
  Download,
  Gauge,
  LoaderCircle,
  Pause,
  Play,
  Radar,
  ShieldCheck,
  Zap,
} from '@lucide/vue'
import {
  state,
  startScan,
  cancelScan,
  pauseScan,
  resumeScan,
  refreshDashboard,
  regionSortPosition,
} from '../store'
import RegionFlag from '../components/RegionFlag.vue'

const message = useMessage()
const scan = computed(() => state.scan)
const percent = computed(() => {
  if (scan.value?.status === 'completed') return 100
  if (!scan.value?.total) return 0
  return Math.min(100, Math.round((scan.value.tested / scan.value.total) * 100))
})
const scanStatus = computed(() => scan.value?.status || 'idle')
const running = computed(() => scanStatus.value === 'running')
const paused = computed(() => scanStatus.value === 'paused')
const cancelling = computed(() => scanStatus.value === 'cancelling')
const failed = computed(() => scanStatus.value === 'failed')
const cancelled = computed(() => scanStatus.value === 'cancelled')
const completed = computed(() => scanStatus.value === 'completed')
const phases = [
  { key: 'tcp', title: 'TCP 连通性', icon: Radar, desc: '默认 443 端口，筛选可连接目标' },
  { key: 'https', title: 'HTTPS / 真连接延迟', icon: ShieldCheck, desc: '正确 SNI · 多轮 HTTPS · 抖动 / 丢包' },
  { key: 'download', title: '实际下载', icon: Download, desc: '真实字节流，MB/s 与 Mbps 同显' },
  { key: 'stability', title: '稳定性复测', icon: Activity, desc: '多轮 HTTPS 成功率复核' },
]
const phaseOrder: Record<string, number> = {
  tcp: 0,
  https: 1,
  latency: 1,
  download: 2,
  stability: 3,
}
const phaseIndex = computed(() => {
  const phase = scan.value?.phase || ''
  if (completed.value || phase === 'completed' || phase === 'finished') return phases.length
  if (phase === 'finalize') return phases.length
  if (failed.value || cancelled.value || cancelling.value) return -1
  if (phase === 'failed' || phase === 'cancelled' || phase === 'canceling') return -1
  if (phase === 'starting') return 0
  return phaseOrder[phase] ?? -1
})
const phaseLabels: Record<string, string> = {
  starting: '准备中',
  tcp: 'TCP 连通性',
  https: 'HTTPS / colo · 真连接延迟',
  latency: '真连接延迟',
  download: '实际下载',
  stability: '稳定性复测',
  finalize: '计算评分并保存结果',
  completed: '全部完成',
  finished: '全部完成',
  failed: '扫描失败',
  cancelled: '已取消',
  canceling: '已取消',
}
const currentPhaseLabel = computed(() => {
  if (failed.value) return '扫描失败'
  if (cancelled.value) return '已取消'
  return phaseLabels[scan.value?.phase || ''] || '当前阶段'
})
const statusText = computed(() => {
  if (paused.value) return '扫描已暂停'
  if (cancelling.value) return '正在取消扫描'
  if (running.value) return scan.value?.phase === 'starting' ? '正在准备扫描' : '扫描进行中'
  if (completed.value) return '扫描完成'
  if (failed.value) return '扫描失败'
  if (cancelled.value) return '扫描已取消'
  return '等待开始扫描'
})
const progressDetail = computed(() => {
  if (!scan.value) return '等待开始扫描'
  const tested = scan.value.tested || 0
  const total = scan.value.total || 0
  if (completed.value) return `全部完成 · ${tested} / ${total}`
  if (failed.value) return `扫描失败 · 已测试 ${tested} / ${total}`
  if (cancelled.value) return `已取消 · 已测试 ${tested} / ${total}`
  return `${currentPhaseLabel.value} · 已测试 ${tested} / ${total}`
})
const allStats = computed(() =>
  [...(scan.value?.regionStats || [])].sort(
    (left, right) =>
      regionSortPosition(left.key) - regionSortPosition(right.key) ||
      left.name.localeCompare(right.name, 'zh-CN'),
  ),
)

function barWidth(row: { candidates: number; coloOk: number }): number {
  if (!row.candidates) return 0
  const ratio = (row.coloOk / row.candidates) * 100
  return Math.max(0, Math.min(100, Math.round(ratio)))
}
const logs = computed(() => state.logs.slice(-80).reverse())

async function onStart() {
  try {
    await startScan()
    message.success('扫描已启动')
  } catch (error) {
    message.error(String(error))
  }
}

async function onCancel() {
  try {
    await cancelScan()
    message.info('已请求取消扫描')
  } catch (error) {
    message.error(String(error))
  }
}

async function onPause() {
  try {
    await pauseScan()
    message.info('已请求暂停，当前测试项完成后生效')
  } catch (error) {
    message.error(String(error))
  }
}

async function onResume() {
  try {
    await resumeScan()
    message.success('扫描已继续')
  } catch (error) {
    message.error(String(error))
  }
}

async function refresh() {
  await refreshDashboard()
}
</script>

<template>
  <div class="page scan-page">
    <header class="page-header">
      <div>
        <h2>扫描任务</h2>
        <p>真实 TCP / HTTPS / 真连接延迟 / 下载全流程，不使用推算速度。</p>
      </div>
      <div class="header-actions">
        <button class="btn-ghost" @click="refresh">刷新状态</button>
        <button v-if="running" class="btn-ghost" @click="onPause"><Pause :size="14" />暂停</button>
        <button v-if="paused" class="btn-primary" @click="onResume"><Play :size="14" />继续</button>
        <button v-if="running || paused" class="btn-ghost danger" @click="onCancel"><Ban :size="14" />取消扫描</button>
        <button v-if="!running && !paused" class="btn-primary" :disabled="cancelling || !state.selectedRegions.length" @click="onStart"><Play :size="14" />{{ cancelling ? '正在取消…' : '开始优选' }}</button>
      </div>
    </header>

    <section class="scan-hero glass-card">
      <div class="scan-orbit">
        <div class="radar-circle"></div>
        <LoaderCircle v-if="running" :size="30" class="spin" />
        <Pause v-else-if="paused" :size="30" />
        <CircleCheck v-else-if="completed" :size="30" />
        <Ban v-else-if="failed || cancelled || cancelling" :size="30" />
        <Radar v-else :size="30" />
      </div>
      <div class="scan-copy">
        <div class="scan-state">
          <span class="state-dot" :class="{ live: running, paused: paused || cancelling, error: failed, warn: cancelled, done: completed }"></span>
          {{ statusText }}
        </div>
        <h3>{{ scan?.message || '等待开始：选择地区后点击开始优选' }}</h3>
      </div>
      <div class="scan-counts">
        <div><span>TCP 通过</span><strong>{{ scan?.tcpPassed ?? scan?.tcpOk ?? 0 }}<em v-if="scan?.tcpTested"> / {{ scan.tcpTested }}</em></strong></div>
        <div><span>HTTPS 通过</span><strong>{{ scan?.httpsPassed ?? scan?.httpsOk ?? 0 }}<em v-if="scan?.httpsTested"> / {{ scan.httpsTested }}</em></strong></div>
        <div><span>colo 命中</span><strong>{{ scan?.coloOk || 0 }}</strong></div>
        <div><span>延迟通过</span><strong>{{ scan?.latencyPassed ?? scan?.latencyOk ?? 0 }}<em v-if="scan?.latencyEliminated"> · 超限 {{ scan.latencyEliminated }}</em></strong></div>
        <div><span>下载通过</span><strong>{{ scan?.downloadPassed ?? scan?.downloadOk ?? 0 }}<em v-if="scan?.downloadTested"> / {{ scan.downloadTested }}</em></strong></div>
        <div><span>正式保留</span><strong class="green">{{ scan?.finalSelected ?? scan?.finalCount ?? 0 }}</strong></div>
      </div>
      <div class="scan-progress">
        <div class="progress-track big"><span :style="{ width: `${percent}%` }"></span></div>
        <div class="progress-meta">
          <span>{{ progressDetail }}</span>
          <strong>{{ percent }}%</strong>
        </div>
      </div>
      <p class="stage-note">
        每个地区默认只把真连接延迟最快的前 30 个候选送进真实下载测速，可在总览或设置中改为前 20 / 前 30 / 前 50 / 前 100 / 全部；延迟上限只用于最终筛选，超过上限的 IP 仅作参考展示，不进入正式导出。
      </p>
    </section>

    <section class="phase-flow glass-card">
      <div
        v-for="(phase, index) in phases"
        :key="phase.key"
        class="phase-item"
        :class="{
          active: running && phaseIndex === index,
          done: phaseIndex > index,
          paused: paused && phaseIndex === index,
        }"
      >
        <div class="phase-icon"><component :is="phase.icon" :size="16" /></div>
        <div><strong>{{ phase.title }}</strong><span :title="phase.desc">{{ phase.desc }}</span></div>
        <ChevronRight v-if="index < phases.length - 1" :size="13" class="phase-arrow" />
      </div>
    </section>

    <section class="scan-main-grid">
      <div class="glass-card panel region-panel">
        <div class="panel-head"><Gauge :size="16" /><span>全球地区扫描统计</span><span class="panel-note">按真实 CF-RAY 国家 / 地区独立统计，未知 colo 单独保留</span></div>
        <div class="region-stat-table">
          <div class="rs-row head">
            <span>地区</span><span>候选</span><span>TCP</span><span>HTTPS</span><span>colo</span><span>延迟通过</span><span>超限</span><span>下载成功</span><span>正式</span><span>平均延迟</span><span>平均速度</span>
          </div>
          <div v-for="row in allStats" :key="row.key" class="rs-row">
            <span class="region-cell">
              <RegionFlag :code="row.key" :width="18" />
              <span class="region-meta">
                <em>{{ row.name }}</em>
                <i class="region-bar"><b :style="{ width: `${barWidth(row)}%` }"></b></i>
              </span>
            </span>
            <span>{{ row.candidates }}</span><span>{{ row.tcpOk }}</span><span>{{ row.httpsOk }}</span><span>{{ row.coloOk }}</span>
            <span>{{ row.latencyOk }}</span><span class="warn">{{ row.latencyEliminated || 0 }}</span>
            <span>{{ row.downloadOk }}</span><span class="green">{{ row.finalCount }}</span>
            <span>{{ row.avgLatency ? row.avgLatency.toFixed(1) + ' ms' : '—' }}</span>
            <span>{{ row.avgSpeed ? row.avgSpeed.toFixed(2) + ' MB/s' : '—' }}</span>
          </div>
          <div v-if="!allStats.length" class="empty-state">选择地区并开始扫描后，这里显示每个地区的真实阶段统计。</div>
        </div>
      </div>

      <div class="glass-card panel log-panel">
        <div class="panel-head"><Clock3 :size="16" /><span>任务日志</span><span class="panel-note">实时事件</span></div>
        <div class="terminal">
          <div v-for="(log, index) in logs" :key="index" class="terminal-line">
            <span class="t-time">{{ log.time }}</span>
            <span class="t-dot" :class="log.level"></span>
            <span class="t-msg">{{ log.message }}</span>
          </div>
          <div v-if="!logs.length" class="terminal-placeholder">等待扫描事件…</div>
        </div>
      </div>
    </section>

    <section class="glass-card panel tips-panel">
      <div class="tip"><Zap :size="15" /><span><strong>真实测速：</strong>每个正式结果都完成 TCP、HTTPS、多轮真连接延迟和实际下载；真连接延迟参考 v2rayN RealPing 思路，以真实 HTTPS 请求完整响应计时，下载失败或速度不达标不会进入优选名单。</span></div>
      <div class="tip"><CircleCheck :size="15" /><span><strong>地区判定：</strong>以本机直连候选 IP 时，HTTPS 响应头 CF-RAY 尾部与 trace 响应体完全一致的真实 colo 为准（如 NRT = 日本东京）；多轮 RealPing 若出现 colo 漂移会自动排除。loc 仅表示本机当前网络出口，不用于判定候选地区。</span></div>
    </section>
  </div>
</template>

<style scoped>
.scan-page { gap: 14px; }
.header-actions { display: flex; gap: 8px; }
.scan-hero {
  position: relative;
  overflow: hidden;
  display: grid;
  grid-template-columns: 70px minmax(0, 1fr) minmax(470px, 560px);
  grid-template-areas:
    "orbit copy counts"
    "progress progress progress"
    "note note note";
  align-items: center;
  gap: 10px 18px;
  padding: 16px 22px 14px;
  background: linear-gradient(115deg, rgba(17, 33, 74, 0.82), rgba(8, 15, 33, 0.95));
}
.scan-orbit { grid-area: orbit; position: relative; width: 70px; height: 70px; display: grid; place-items: center; border: 1px solid rgba(96, 143, 255, 0.4); border-radius: 50%; color: #a8c6ff; background: radial-gradient(circle, rgba(45, 95, 220, 0.24), transparent 65%); }
.scan-orbit::before { content: ""; position: absolute; inset: 9px; border: 1px dashed rgba(100, 148, 255, 0.28); border-radius: 50%; }
.radar-circle { position: absolute; width: 120%; height: 120%; border: 1px solid rgba(100, 148, 255, 0.08); border-radius: 50%; }
.scan-copy { grid-area: copy; min-width: 0; }
.scan-state { display: flex; align-items: center; gap: 7px; color: #8da4d7; font-size: 12px; white-space: nowrap; }
.state-dot { width: 6px; height: 6px; border-radius: 50%; background: #647697; }
.state-dot.live { background: #46d78d; box-shadow: 0 0 9px rgba(70, 215, 141, 0.7); }
.state-dot.paused { background: #f5b945; box-shadow: 0 0 9px rgba(245, 185, 69, 0.65); }
.state-dot.error { background: #f06d77; box-shadow: 0 0 9px rgba(240, 109, 119, 0.55); }
.state-dot.warn { background: #e7aa5b; box-shadow: 0 0 9px rgba(231, 170, 91, 0.5); }
.state-dot.done { background: #57dc97; }
.scan-copy h3 { margin: 6px 0 0; color: #e4ecff; font-size: 15px; font-weight: 600; line-height: 1.45; overflow: hidden; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.scan-progress { grid-area: progress; min-width: 0; }
.progress-track.big { height: 8px; }
.progress-meta { display: flex; justify-content: space-between; margin-top: 7px; color: #637393; font-size: 11.5px; }
.progress-meta strong { color: #c2d0f2; font-size: 12px; font-variant-numeric: tabular-nums; }
.scan-counts { grid-area: counts; display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 10px; min-width: 0; }
.scan-counts div { display: flex; flex-direction: column; gap: 5px; }
.scan-counts span { color: #6d7e9f; font-size: 11px; }
.scan-counts strong { color: #d6e2ff; font-size: 19px; font-weight: 700; }
.scan-counts strong em { font-style: normal; font-size: 11px; font-weight: 500; color: #7a8cae; margin-left: 2px; }
.scan-counts .green { color: #5ce09d; }
.stage-note { grid-area: note; margin: 0; font-size: 12px; color: #6d7e9f; line-height: 1.6; }
.rs-row .warn { color: #e8b766; }
.phase-flow { display: flex; align-items: stretch; padding: 11px 13px; gap: 4px; overflow: hidden; }
.phase-item { position: relative; flex: 1 1 0; min-width: 0; display: flex; align-items: center; gap: 8px; padding: 7px 8px; border-radius: 8px; opacity: 0.5; }
.phase-item.done, .phase-item.active { opacity: 1; }
.phase-item.active { background: rgba(79, 112, 234, 0.16); }
.phase-item.paused { opacity: 1; background: rgba(245, 185, 69, 0.12); }
.phase-item.paused .phase-icon { color: #f5b945; background: rgba(245, 185, 69, 0.12); }
.phase-icon { display: grid; place-items: center; width: 29px; height: 29px; border-radius: 7px; background: rgba(98, 126, 220, 0.15); color: #8fa9ed; }
.phase-item.done .phase-icon { color: #53dc94; background: rgba(52, 193, 126, 0.12); }
.phase-item div:nth-child(2) { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.phase-item strong { color: #c5d2ed; font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.phase-item span { color: #5e6e8c; font-size: 11px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.phase-arrow { color: #4f5d7b; flex-shrink: 0; }
.scan-main-grid { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(360px, 1fr); gap: 13px; align-items: stretch; min-width: 0; }
.scan-main-grid > * { min-width: 0; }
.panel { padding: 15px; }
.panel-head { display: flex; align-items: center; gap: 7px; color: #dbe5ff; font-size: 13px; font-weight: 700; margin-bottom: 11px; }
.panel-head svg { color: #8ea9ff; }
.panel-note { margin-left: auto; color: #5f6e8e; font-size: 11px; font-weight: 400; }
.region-panel, .log-panel { display: flex; flex-direction: column; }
.region-stat-table { display: flex; flex-direction: column; overflow-x: auto; overflow-y: hidden; }
.region-stat-table { flex: 1; }
.rs-row { display: grid; grid-template-columns: minmax(96px, 1fr) repeat(8, minmax(42px, 0.62fr)) minmax(64px, 0.9fr) minmax(74px, 0.9fr); align-items: center; min-width: 600px; min-height: 34px; border-bottom: 1px solid rgba(111, 136, 200, 0.08); color: #92a2c4; font-size: 11.5px; }
.rs-row.head { color: #5f6f90; font-size: 11px; border-bottom-color: rgba(111, 136, 200, 0.17); }
.rs-row > span { padding: 0 3px; min-width: 0; white-space: nowrap; }
.region-cell { display: flex; align-items: center; gap: 7px; color: #c5d4f3; font-weight: 600; overflow: hidden; }
.region-cell > :first-child { flex-shrink: 0; }
.region-meta { display: flex; min-width: 0; flex: 1; flex-direction: column; gap: 3px; }
.region-meta em { overflow: hidden; color: #c5d4f3; font-style: normal; text-overflow: ellipsis; white-space: nowrap; }
.region-bar { display: block; width: 100%; height: 3px; overflow: hidden; border-radius: 99px; background: rgba(105, 126, 176, 0.16); }
.region-bar b { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, #657fea, #9d85ff); }
.green { color: #5ada96; }
.empty-state { flex: 1; display: grid; place-items: center; padding: 24px 12px; color: #576684; font-size: 12px; text-align: center; }
.terminal { flex: 1; height: clamp(380px, 48vh, 520px); min-height: 340px; max-height: 520px; overflow-y: auto; padding: 8px 10px; border-radius: 8px; background: rgba(2, 6, 15, 0.64); border: 1px solid rgba(91, 117, 180, 0.12); }
.terminal-line { display: grid; grid-template-columns: 54px 6px minmax(0, 1fr); column-gap: 8px; align-items: start; padding: 5px 3px; border-bottom: 1px solid rgba(91, 117, 180, 0.06); font-family: var(--mono); font-size: 11px; line-height: 1.65; }
.terminal-line:last-child { border-bottom: 0; }
.t-time { color: #52617f; white-space: nowrap; font-variant-numeric: tabular-nums; }
.t-dot { width: 6px; height: 6px; margin-top: 6px; border-radius: 50%; background: #59cf92; }
.t-dot.warn { background: #efba55; }
.t-dot.error { background: #f06d77; }
.t-msg { min-width: 0; color: #8093b5; overflow-wrap: anywhere; word-break: normal; }
.terminal-placeholder { display: flex; align-items: center; justify-content: center; min-height: 100%; color: #4e5c78; font-size: 11.5px; text-align: center; }
.tips-panel { gap: 7px; padding: 12px 15px; }
.tip { display: flex; align-items: flex-start; gap: 7px; color: #7282a3; font-size: 11.5px; line-height: 1.6; }
.tip svg { color: #8ea9ff; flex-shrink: 0; margin-top: 1px; }
.tip strong { color: #9aadd0; }
.spin { animation: spin 1.1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
@media (max-width: 1180px) {
  .phase-flow { flex-wrap: wrap; }
  .phase-item { flex: 1 1 30%; }
  .phase-arrow { display: none; }
}

@media (max-width: 1320px) {
  .scan-hero {
    grid-template-columns: 64px minmax(0, 1fr);
    grid-template-areas:
      "orbit copy"
      "counts counts"
      "progress progress"
      "note note";
    padding: 15px 18px 13px;
  }
  .scan-orbit { width: 64px; height: 64px; }
  .scan-counts { grid-template-columns: repeat(6, minmax(0, 1fr)); width: 100%; }
  .scan-main-grid { grid-template-columns: 1fr; }
  .scan-counts strong { font-size: 17px; }
}
</style>





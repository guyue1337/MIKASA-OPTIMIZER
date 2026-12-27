<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useMessage } from 'naive-ui'
import {
  ArrowRight,
  Bell,
  CloudDownload,
  Database,
  Download,
  Gauge,
  Globe,
  MonitorCog,
  RefreshCw,
  RotateCcw,
  Save,
  ScanLine,
  Signal,
  Timer,
} from '@lucide/vue'
import { api } from '../api'
import { isIOS } from '../platform'
import { state, refreshDashboard, isScanActive, checkForUpdates } from '../store'
import AppSelect from '../components/AppSelect.vue'
import type { AppSettings, SpeedSourceCompare, SpeedSourceProbe } from '../types'

const message = useMessage()
const busy = ref(false)
const form = reactive<AppSettings>({ ...state.settings })
const scanLocking = computed(() => isScanActive())
const settingsFingerprint = (value: AppSettings) =>
  JSON.stringify(Object.entries(value).sort(([left], [right]) => left.localeCompare(right)))
const dirty = computed(() => settingsFingerprint(form) !== settingsFingerprint(state.settings))

const probes = ref<SpeedSourceProbe[]>([])
const probing = ref(false)
const compareIp = ref('')
const compare = ref<SpeedSourceCompare | null>(null)
const comparing = ref(false)
const downloadTopOptions = [
  { label: '前 20 个', value: 20 },
  { label: '前 30 个', value: 30 },
  { label: '前 50 个', value: 50 },
  { label: '前 100 个', value: 100 },
  { label: '全部', value: 0 },
]
const downloadTopSelectOptions = computed(() => {
  const current = Number(form.downloadTopPerRegion)
  if (
    current === 0 ||
    !Number.isFinite(current) ||
    current < 0 ||
    current > 2000 ||
    downloadTopOptions.some((option) => option.value === current)
  ) {
    return downloadTopOptions
  }
  return [...downloadTopOptions, { label: `前 ${current} 个`, value: current }].sort((a, b) => a.value - b.value)
})
const uiScaleOptions = [
  { label: '自动（推荐）', value: 'auto' },
  { label: '100%', value: '1' },
  { label: '110%', value: '1.1' },
  { label: '125%', value: '1.25' },
  { label: '150%', value: '1.5' },
  { label: '175%', value: '1.75' },
  { label: '200%', value: '2' },
]
const logLevelOptions = [
  { label: 'error', value: 'error' },
  { label: 'warn', value: 'warn' },
  { label: 'info', value: 'info' },
  { label: 'debug', value: 'debug' },
]
const speedSourceOptions = [
  { label: '自动选择', value: 'auto' },
  { label: 'Cloudflare 官方', value: 'cloudflare' },
  { label: 'CM 提供', value: 'cm' },
  { label: '移动专属', value: 'mobile' },
  { label: '手动输入', value: 'custom' },
]
const backupSpeedSourceOptions = speedSourceOptions.slice(1)
const updateChecking = computed(() => state.update.status === 'checking')
const updateInfo = computed(() => state.update.info)
const updateAvailable = computed(() => Boolean(updateInfo.value?.hasUpdate))
const updateBadge = computed(() => {
  if (state.update.status === 'checking') return { label: '检查中', tone: 'checking' }
  if (state.update.status === 'error') return { label: '检查失败', tone: 'error' }
  if (updateAvailable.value) return { label: `发现 v${updateInfo.value?.latestVersion}`, tone: 'available' }
  if (state.update.status === 'done') return { label: '已是最新', tone: 'latest' }
  return { label: '未检查', tone: 'idle' }
})
const updateNotes = computed(() => {
  const raw = updateInfo.value?.notes || ''
  return raw
    .split(/\r?\n/)
    .map((line) => line.replace(/^[#>*\-\s]+/, '').replace(/[*`]/g, '').trim())
    .filter(Boolean)
    .slice(0, 3)
    .join(' · ')
})
const lastCheckedText = computed(() => {
  if (!state.update.checkedAt) return '尚未检查'
  const date = new Date(state.update.checkedAt)
  if (Number.isNaN(date.getTime())) return state.update.checkedAt
  return date.toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
})

async function runUpdateCheck() {
  try {
    const info = await checkForUpdates()
    if (!info) return
    if (info.hasUpdate) message.success(`发现新版本 v${info.latestVersion}`)
    else message.success('当前已是最新版本')
  } catch (error) {
    message.error(String(error))
  }
}

async function openUpdateUrl(url?: string | null) {
  if (!url) return
  try {
    await api.openExternalUrl(url)
  } catch (error) {
    message.error(String(error))
  }
}

async function runProbe() {
  probing.value = true
  try {
    probes.value = await api.speedSourceProbe()
  } catch (error) {
    message.error(String(error))
  } finally {
    probing.value = false
  }
}

async function runCompare() {
  const ip = compareIp.value.trim()
  if (!ip) {
    message.warning('请填写要对比的候选 IP')
    return
  }
  comparing.value = true
  try {
    compare.value = await api.speedSourceCompare(ip, form.defaultPort)
  } catch (error) {
    message.error(String(error))
  } finally {
    comparing.value = false
  }
}

function reset() {
  Object.assign(form, state.settings)
  message.info('已恢复为当前已保存设置')
}

async function save() {
  if (scanLocking.value) {
    message.warning('优选任务进行中，请等待完成或先取消任务后再保存设置')
    return
  }
  busy.value = true
  const shouldCheckUpdates = form.autoCheckUpdates && !state.settings.autoCheckUpdates
  const submitted = { ...form }
  try {
    const saved = await api.saveSettings(submitted)
    if (settingsFingerprint(form) === settingsFingerprint(submitted)) {
      Object.assign(form, saved)
    }
    Object.assign(state.settings, saved)
    await refreshDashboard()
    if (shouldCheckUpdates) void checkForUpdates({ silent: true })
    message.success('设置已保存')
  } catch (error) {
    message.error(String(error))
  } finally {
    busy.value = false
  }
}

async function openData() {
  try {
    const path = await api.openDataDir()
    message.success(`数据目录：${path}`)
  } catch (error) {
    message.error(String(error))
  }
}
</script>

<template>
  <div class="page settings-page">
    <header class="page-header">
      <div>
        <h2>设置</h2>
        <p>普通设置与高级参数可在此修改；点击「保存设置」后才会写入本地数据库，并用于下一次扫描。</p>
      </div>
      <div class="header-actions">
        <span class="save-state" :class="{ dirty }">{{ dirty ? '有未保存更改' : '已保存' }}</span>
        <button class="btn-ghost" @click="reset"><RotateCcw :size="14" />恢复</button>
        <button class="btn-primary" :disabled="busy || scanLocking" @click="save"><Save :size="14" />保存设置</button>
      </div>
    </header>

    <div v-if="scanLocking" class="settings-lock">
      <ScanLine :size="14" />
      <span>当前扫描使用启动时的参数快照。为避免误操作，扫描进行期间设置保存已锁定。</span>
      <button class="btn-ghost" @click="state.activeView = 'scan'">查看任务进度</button>
    </div>

    <div class="settings-grid">
      <section class="glass-card settings-card">
        <div class="panel-head"><MonitorCog :size="16" /><span>基础设置</span></div>
        <div class="field-grid">
          <label>默认端口<input v-model.number="form.defaultPort" type="number" min="1" max="65535" /></label>
          <label>并发数量<input v-model.number="form.concurrency" type="number" min="1" max="512" /></label>
          <label>每地区保留数量<input v-model.number="form.perRegionTop" type="number" min="1" max="500" /></label>
          <label title="每个地区只把真连接延迟最快的前 N 个候选送进下载测速；全部 = 不限制，速度会慢一些">每地区测速数量
            <AppSelect v-model.number="form.downloadTopPerRegion" :options="downloadTopSelectOptions" aria-label="每地区测速数量" />
          </label>
          <label v-if="!isIOS" title="自动会根据窗口大小和系统 DPI 缩放；2K / 4K 屏幕建议保持自动，保存后立即生效">界面缩放
            <AppSelect v-model="form.uiScale" :options="uiScaleOptions" aria-label="界面缩放" />
          </label>
          <label>真连接延迟上限（ms）<input v-model.number="form.latencyLimitMs" type="number" min="1" /></label>
          <label>下载速度下限（MB/s）<input v-model.number="form.speedLimitMbS" type="number" step="0.1" min="0.1" /></label>
          <label title="真实下载测速时长，范围 2-60 秒">下载测试时长（秒，2-60）<input v-model.number="form.downloadSeconds" type="number" min="2" max="60" /></label>
          <label>最低有效数据量（MB）<input :value="Math.round(form.minDownloadBytes / 1024 / 1024)" type="number" min="1" @input="form.minDownloadBytes = Number(($event.target as HTMLInputElement).value) * 1024 * 1024" /></label>
          <label title="按历史真实成绩、地区配额和新节点探索机会综合选出，不按导入顺序截断">深度测试候选数<input v-model.number="form.maxCandidates" type="number" min="50" max="100000" /></label>
        </div>
        <div class="switch-row">
          <label class="switch-item"><input v-model="form.smartSupplement" type="checkbox" /><span><strong>智能补充模式</strong><em>结果不足时自动扩大候选池并复测</em></span></label>
          <label class="switch-item"><input v-model="form.autoDetectNetwork" type="checkbox" /><span><strong>自动检测网络</strong><em>仅显示省份和运营商，不显示 IP/坐标</em></span></label>
          <label class="switch-item"><input v-model="form.autoRefreshSources" type="checkbox" /><span><strong>自动更新订阅</strong><em>按间隔自动拉取网络链接来源</em></span></label>
        </div>
      </section>

      <section class="glass-card settings-card">
        <div class="panel-head"><Timer :size="16" /><span>测速参数</span></div>
        <div class="field-grid">
          <label>TCP 超时（ms）<input v-model.number="form.tcpTimeoutMs" type="number" min="100" max="60000" /></label>
          <label title="RealPing 整个节点测试的总预算（ms），包含首轮 colo 校验样本与轮间 100ms 间隔">RealPing 总超时（ms）<input v-model.number="form.httpsTimeoutMs" type="number" min="100" max="60000" /></label>
          <label title="参考 v2rayN RealPing：每轮固定候选 IP 与正确 SNI，执行真实 HTTPS GET 并读取完整响应，统计平均延迟、抖动与丢包">真连接延迟测试轮数<input v-model.number="form.latencyRounds" type="number" min="1" max="10" /></label>
          <label title="对通过下载测速的 IP 追加多轮 HTTPS 真连接请求，按成功率计算稳定性百分比。0 = 关闭；每轮执行 2 次真实请求；稳定性只展示参考，不影响是否导出">真连接稳定性复测轮数（0=关闭）<input v-model.number="form.stabilityRounds" type="number" min="0" max="5" /></label>
          <label title="同时下载测速的 IP 数量。1 = 单连接精准测速，最接近 v2rayN / CFData 的显示；数值越大扫描越快，但多个 IP 会分摊本机出口带宽">下载测速并发（1 = 精准）<input v-model.number="form.downloadThreads" type="number" min="1" max="32" /></label>
          <label>订阅刷新间隔（分钟）<input v-model.number="form.sourceRefreshMinutes" type="number" min="5" /></label>
          <label>日志等级
            <AppSelect v-model="form.logLevel" :options="logLevelOptions" aria-label="日志等级" />
          </label>
        </div>
        <label class="field-line">主测速地址<input v-model="form.downloadUrl" placeholder="https://speed.cloudflare.com/__down?bytes=99999999" /></label>
        <label class="field-line">备用测速地址<input v-model="form.backupDownloadUrl" placeholder="https://speed.cloudflare.com/__down?bytes=52428800" /></label>
        <label class="field-line">代理配置（可选）<input v-model="form.proxy" placeholder="http://127.0.0.1:7890" /></label>
        <p class="unit-note">速度单位：MB/s 表示每秒兆字节，1 MB/s ≈ 8 Mbps。CFData 界面同样写 MB/s，但源码按 MiB/s 计算；两者口径相差约 4.9%，不是速度偏慢的主要原因。</p>
      </section>

      <section class="glass-card settings-card">
        <div class="panel-head"><Signal :size="16" /><span>测速源</span></div>
        <div class="field-grid">
          <label>主测速源
            <AppSelect v-model="form.speedSource" :options="speedSourceOptions" aria-label="主测速源" />
          </label>
          <label>备用测速源
            <AppSelect v-model="form.backupSpeedSource" :options="backupSpeedSourceOptions" aria-label="备用测速源" />
          </label>
        </div>
        <label class="field-line">手动测速地址<input v-model="form.customSpeedUrl" placeholder="https://example.com/__down?bytes=99999999" /></label>
        <div class="switch-row">
          <label class="switch-item"><input v-model="form.autoSwitchSpeedSource" type="checkbox" /><span><strong>首选源失败时自动切换备用源</strong><em>下载测速失败会记录原因，并尝试备用地址</em></span></label>
        </div>
        <button class="btn-ghost data-btn" :disabled="probing" @click="runProbe">
          <Signal :size="13" />{{ probing ? '预检中…' : '测速源预检' }}
        </button>
        <div v-if="probes.length" class="probe-list">
          <div v-for="item in probes" :key="item.key" class="probe-row">
            <span class="probe-name">{{ item.label }}</span>
            <span class="probe-state" :class="item.ok ? 'ok' : 'bad'">{{ item.ok ? `可用 ${item.status}` : '不可用' }}</span>
            <span class="probe-meta">{{ item.ok ? `${item.firstChunkBytes} B / ${item.elapsedMs} ms` : item.error }}</span>
          </div>
        </div>
        <div class="compare-box">
          <label class="field-line">测速源对比（同一 IP 依次用各源实测）
            <input v-model="compareIp" placeholder="例如 104.16.123.45" />
          </label>
          <button class="btn-ghost data-btn" :disabled="comparing" @click="runCompare">
            <Gauge :size="13" />{{ comparing ? '对比中…' : '开始对比' }}
          </button>
          <div v-if="compare" class="compare-result">
            <div class="compare-note">{{ compare.note }}</div>
            <div v-for="row in compare.rows" :key="row.key" class="probe-row">
              <span class="probe-name">{{ row.label }}</span>
              <span class="probe-state" :class="row.ok ? 'ok' : 'bad'">{{ row.ok ? `${row.mbS.toFixed(2)} MB/s` : '失败' }}</span>
              <span class="probe-meta">{{ row.ok ? `${row.connectedIp} · ${row.bytes} B / ${row.seconds.toFixed(1)}s` : row.error }}</span>
            </div>
          </div>
        </div>
      </section>

      <section class="glass-card settings-card">
        <div class="panel-head"><Globe :size="16" /><span>地区与 FOFA</span></div>
        <label class="field-line">FOFA 查询模板<textarea v-model="form.fofaQueryTemplate" rows="3" /></label>
        <label class="field-line">自定义 colo 映射<textarea v-model="form.customColoMap" rows="3" placeholder="可填写 JSON 或每行 CODE=地区key，用于补充 Cloudflare 新机房代码" /></label>
        <label class="field-line">FOFA 邮箱<input v-model="form.fofaEmail" placeholder="仅作为界面显示，API Key 在 IP 来源页面配置" /></label>
      </section>

      <section class="glass-card settings-card">
        <div class="panel-head"><Database :size="16" /><span>导出与 GitHub</span></div>
        <label v-if="!isIOS" class="field-line">默认导出目录<input v-model="form.exportDir" placeholder="留空使用文档目录" /></label>
        <p v-else class="unit-note">iOS 版本会导出到系统「文件」App 的「三笠优选」文件夹，无需填写本地路径。</p>
        <label class="field-line">GitHub 默认分支<input v-model="form.githubDefaultBranch" placeholder="main" /></label>
        <label class="field-line">GitHub 远程目录<input v-model="form.githubRemoteDir" placeholder="mikasa-results" /></label>
        <div class="switch-row">
          <label class="switch-item"><input v-model="form.autoUploadAfterScan" type="checkbox" /><span><strong>扫描完成后自动上传</strong><em>需要先配置 GitHub Token</em></span></label>
        </div>
        <button v-if="!isIOS" class="btn-ghost data-btn" @click="openData"><Database :size="13" />打开数据目录</button>
      </section>

      <section class="glass-card settings-card update-settings-card">
        <div class="panel-head update-head">
          <span class="panel-title"><CloudDownload :size="16" /><span>软件更新</span></span>
          <span class="update-badge" :class="updateBadge.tone"><i></i>{{ updateBadge.label }}</span>
        </div>
        <div class="update-compare" :class="{ available: updateAvailable, error: state.update.status === 'error' }">
          <div class="update-version">
            <span>当前版本</span>
            <strong>v{{ state.version }}</strong>
          </div>
          <ArrowRight class="update-arrow" :size="16" />
          <div class="update-version">
            <span>最新版本</span>
            <strong>{{ updateInfo ? `v${updateInfo.latestVersion}` : '—' }}</strong>
          </div>
          <div class="update-status-copy">
            <strong v-if="updateAvailable">新版本已发布</strong>
            <strong v-else-if="state.update.status === 'error'">检查更新失败</strong>
            <strong v-else-if="state.update.status === 'done'">当前已是最新版本</strong>
            <strong v-else-if="state.update.status === 'checking'">正在连接 GitHub Releases…</strong>
            <strong v-else>尚未检查更新</strong>
            <em v-if="updateAvailable && updateNotes">{{ updateNotes }}</em>
            <em v-else-if="state.update.error">{{ state.update.error }}</em>
            <em v-else>更新源：github.com/guyue1337/MIKASA-OPTIMIZER</em>
          </div>
        </div>
        <div class="update-actions">
          <button class="btn-ghost" :disabled="updateChecking" @click="runUpdateCheck">
            <RefreshCw :size="13" :class="{ spinning: updateChecking }" />
            {{ updateChecking ? '检查中…' : '立即检查' }}
          </button>
          <button v-if="updateAvailable" class="btn-primary update-open" @click="openUpdateUrl(updateInfo?.releaseUrl)">
            <Download :size="13" />前往下载
          </button>
        </div>
        <label class="switch-item update-switch">
          <input v-model="form.autoCheckUpdates" type="checkbox" />
          <span><strong>启动时自动检测更新</strong><em>仅访问 GitHub Releases 比对版本，不上传任何本地数据</em></span>
        </label>
        <p class="update-foot">
          上次检查：{{ lastCheckedText }}{{ updateInfo?.downloadName ? ` · 安装包 ${updateInfo.downloadName}` : '' }}
        </p>
      </section>
    </div>

    <div class="settings-footer">
      <span><Bell :size="12" />设置仅在点击「保存设置」后写入本地 SQLite，不会上传或写入日志。</span>
      <span><Gauge :size="12" />真实测速模式：所有阈值仅用于筛选，不会伪造速度。</span>
    </div>
  </div>
</template>

<style scoped>
.settings-page { gap: 14px; }

.settings-lock {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 13px;
  border: 1px solid rgba(242, 199, 135, 0.24);
  border-radius: 10px;
  background: rgba(242, 199, 135, 0.07);
  color: #e6b56b;
  font-size: 11.5px;
}

.settings-lock span { flex: 1; }
.unit-note { margin: 0; color: var(--text-3, #7a89a5); font-size: 11px; line-height: 1.6; }
.header-actions { display: flex; align-items: center; gap: 8px; }
.save-state { display: inline-flex; align-items: center; gap: 5px; color: #627393; font-size: 11.5px; white-space: nowrap; }
.save-state::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.save-state.dirty { color: #e6b56b; }
.settings-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; min-width: 0; }
.settings-grid > * { min-width: 0; }
.settings-card { padding: 17px; display: flex; flex-direction: column; gap: 11px; }
.panel-head { display: flex; align-items: center; gap: 8px; color: #dbe5ff; font-size: 13px; font-weight: 700; }
.panel-head svg { color: #8ea9ff; }
.field-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 9px; }
.field-grid label, .field-line { display: flex; flex-direction: column; gap: 5px; color: #8290ae; font-size: 11.5px; }
.field-grid input, .field-line input, .field-line textarea { min-height: 34px; border: 1px solid var(--line); border-radius: 6px; outline: none; background: rgba(5, 10, 23, 0.68); color: #c8d6f1; padding: 0 9px; font-size: 12px; }
.field-grid :deep(.app-select__trigger) { min-height: 34px; padding: 0 9px; border-radius: 6px; font-size: 12px; }
.field-line textarea { min-height: 65px; padding: 8px; resize: vertical; font-family: var(--mono); line-height: 1.5; }
.switch-row { display: flex; flex-direction: column; gap: 8px; padding-top: 4px; }
.switch-item { display: flex; align-items: flex-start; gap: 8px; color: #8b9abb; font-size: 11.5px; }
.switch-item input { margin-top: 2px; accent-color: #6d8cff; }
.switch-item span { display: flex; flex-direction: column; gap: 3px; }
.switch-item strong { color: #acbcdc; font-weight: 500; }
.switch-item em { color: #5a6986; font-size: 11px; font-style: normal; }
.data-btn { width: fit-content; margin-top: 4px; }
.probe-list, .compare-result { display: flex; flex-direction: column; gap: 5px; padding: 8px; border: 1px solid var(--line); border-radius: 6px; background: rgba(5, 10, 23, 0.5); }
.probe-row { display: grid; grid-template-columns: 80px 108px 1fr; gap: 8px; align-items: center; font-size: 11px; color: #7f8dad; }
.probe-name { color: #b7c6e4; }
.probe-state { font-family: var(--mono); }
.probe-state.ok { color: #48cf9d; }
.probe-state.bad { color: #ef8a7c; }
.probe-meta { font-family: var(--mono); font-size: 11px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.compare-box { display: flex; flex-direction: column; gap: 7px; padding-top: 4px; border-top: 1px solid var(--line); }
.compare-note { color: #6d7c9b; font-size: 11px; }
.settings-footer { display: flex; justify-content: space-between; gap: 16px; padding: 2px 2px 0; color: #586682; font-size: 11px; }
.settings-footer span { display: flex; align-items: center; gap: 5px; }

.update-settings-card { grid-column: 1 / -1; }
.update-head { justify-content: space-between; }
.panel-title { display: inline-flex; align-items: center; gap: 8px; }
.panel-title svg { color: #8ea9ff; }
.update-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border: 1px solid rgba(108, 133, 255, 0.18);
  border-radius: 999px;
  background: rgba(88, 114, 210, 0.08);
  color: #8d9cc0;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.update-badge i { width: 5px; height: 5px; border-radius: 50%; background: currentColor; }
.update-badge.latest {
  border-color: rgba(54, 211, 153, 0.24);
  background: rgba(54, 211, 153, 0.09);
  color: #66e0b0;
}
.update-badge.available {
  border-color: rgba(111, 141, 255, 0.42);
  background: linear-gradient(100deg, rgba(91, 125, 255, 0.2), rgba(255, 139, 199, 0.14));
  color: #e6edff;
}
.update-badge.checking { color: #91b2ff; }
.update-badge.error {
  border-color: rgba(248, 113, 113, 0.25);
  background: rgba(248, 113, 113, 0.08);
  color: #f5a3a3;
}
.update-compare {
  display: grid;
  grid-template-columns: 130px 22px 130px minmax(0, 1fr);
  align-items: center;
  gap: 10px;
  padding: 13px 14px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: rgba(7, 14, 32, 0.5);
}
.update-compare.available {
  border-color: rgba(111, 141, 255, 0.32);
  background: linear-gradient(105deg, rgba(65, 102, 232, 0.16), rgba(137, 84, 224, 0.1));
}
.update-compare.error { border-color: rgba(248, 113, 113, 0.2); }
.update-version { display: flex; flex-direction: column; gap: 4px; }
.update-version span { color: #7483a5; font-size: 11px; }
.update-version strong {
  color: #eff4ff;
  font-size: 21px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}
.update-arrow { color: #586b9a; }
.update-status-copy {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-left: 14px;
  border-left: 1px dashed rgba(112, 139, 255, 0.14);
}
.update-status-copy strong { color: #bdcbea; font-size: 12px; font-weight: 600; }
.update-status-copy em {
  color: #7180a2;
  font-size: 11px;
  font-style: normal;
  line-height: 1.55;
}
.update-actions { display: flex; align-items: center; gap: 8px; }
.update-actions .btn-ghost,
.update-open { height: 32px; padding: 0 13px; font-size: 12px; }
.update-switch { padding-top: 2px; }
.update-foot { margin: 0; color: #5f6e8f; font-size: 11px; line-height: 1.5; overflow-wrap: anywhere; }
.spinning { animation: update-spin 1s linear infinite; }
@keyframes update-spin { to { transform: rotate(360deg); } }

@media (max-width: 1310px) { .settings-grid { grid-template-columns: 1fr; } }

@media (max-width: 1180px) {
  .field-grid { grid-template-columns: 1fr; }
  .probe-row { grid-template-columns: 74px 96px minmax(0, 1fr); }
  .update-compare { grid-template-columns: 1fr 22px 1fr; }
  .update-status-copy { grid-column: 1 / -1; padding: 9px 0 0; border-left: 0; border-top: 1px dashed rgba(112, 139, 255, 0.14); }
}
</style>

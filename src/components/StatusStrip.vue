<script setup lang="ts">
import {
  RefreshCw,
  Wifi,
  Globe,
  CircleCheck,
  LoaderCircle,
  CloudDownload,
  Sparkles,
  CircleAlert,
} from '@lucide/vue'
import { computed } from 'vue'
import { state, refreshNetwork } from '../store'

const label = computed(() => {
  if (state.networkLoading) return '正在检测网络环境…'
  if (state.network?.ok && state.network.display) return state.network.display
  return '网络环境未知'
})

const updateTone = computed(() => {
  if (state.update.info?.hasUpdate) return 'available'
  if (state.update.status === 'checking') return 'checking'
  if (state.update.status === 'error') return 'error'
  if (state.update.status === 'done') return 'latest'
  return 'idle'
})

const updateText = computed(() => {
  if (state.update.info?.hasUpdate) return `发现新版本 v${state.update.info.latestVersion}`
  if (state.update.status === 'checking') return '检查更新'
  if (state.update.status === 'error') return '更新检查失败'
  if (state.update.status === 'done') return '已是最新'
  return '检查更新'
})

function openUpdatePanel() {
  state.activeView = 'settings'
}

async function redetect() {
  await refreshNetwork(true)
}
</script>

<template>
  <div class="status-strip">
    <div class="status-left">
      <div class="globe-wrap">
        <Globe :size="16" :stroke-width="1.8" />
        <span class="globe-pulse"></span>
      </div>
      <span class="status-kicker">本地网络环境</span>
      <span class="status-value" :class="{ unknown: !state.network?.ok }">{{ label }}</span>
      <span v-if="state.network?.ok" class="status-done">
        <CircleCheck :size="13" />
        检测完成
      </span>
      <span v-else class="status-done unknown">
        <Wifi :size="13" />
        仅显示省份与运营商
      </span>
    </div>
    <div class="status-right">
      <button
        class="update-pill"
        :class="updateTone"
        :title="state.update.info?.hasUpdate ? '发现新版本，点击查看更新详情' : '查看软件更新'"
        @click="openUpdatePanel"
      >
        <LoaderCircle v-if="state.update.status === 'checking'" :size="12" class="spin" />
        <Sparkles v-else-if="updateTone === 'available'" :size="12" />
        <CircleAlert v-else-if="updateTone === 'error'" :size="12" />
        <CloudDownload v-else :size="12" />
        <span>{{ updateText }}</span>
      </button>
      <span class="status-hint">网络环境仅用于测速参考</span>
      <button class="redetect" :disabled="state.networkLoading" @click="redetect">
        <LoaderCircle v-if="state.networkLoading" :size="13" class="spin" />
        <RefreshCw v-else :size="13" />
        {{ state.networkLoading ? '检测中' : '重新检测' }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.status-strip {
  height: 48px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0 24px;
  border-bottom: 1px solid rgba(108, 133, 255, 0.1);
  background: rgba(6, 11, 22, 0.56);
}

.status-left {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.globe-wrap {
  position: relative;
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  color: #91b9ff;
  border: 1px solid rgba(99, 149, 255, 0.22);
  border-radius: 8px;
  background: rgba(65, 108, 224, 0.12);
}

.globe-pulse {
  position: absolute;
  inset: -4px;
  border: 1px solid rgba(92, 144, 255, 0.16);
  border-radius: 11px;
  animation: breathe 3s ease-in-out infinite;
}

@keyframes breathe {
  0%, 100% { opacity: 0.35; transform: scale(0.96); }
  50% { opacity: 0.8; transform: scale(1.03); }
}

.status-kicker {
  font-size: 12px;
  color: #6e7b9f;
  letter-spacing: 0.04em;
}

.status-value {
  color: #e7edff;
  font-size: 13.5px;
  font-weight: 700;
  letter-spacing: 0.02em;
}

.status-value.unknown {
  color: #8995b5;
}

.status-done {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: 4px;
  padding: 3px 8px;
  border-radius: 999px;
  color: #63e394;
  font-size: 11.5px;
  background: rgba(34, 197, 94, 0.09);
  border: 1px solid rgba(34, 197, 94, 0.18);
}

.status-done.unknown {
  color: #7d8aac;
  background: rgba(102, 120, 168, 0.08);
  border-color: rgba(102, 120, 168, 0.14);
}

.status-right {
  display: flex;
  align-items: center;
  gap: 14px;
}

.update-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid rgba(108, 133, 255, 0.16);
  border-radius: 999px;
  background: rgba(89, 116, 210, 0.07);
  color: #8f9ec1;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: 0.18s ease;
}

.update-pill:hover {
  border-color: rgba(108, 133, 255, 0.32);
  background: rgba(89, 116, 210, 0.13);
  color: #dbe4ff;
}

.update-pill.latest {
  border-color: rgba(34, 197, 94, 0.22);
  background: rgba(34, 197, 94, 0.08);
  color: #63e394;
}

.update-pill.available {
  border-color: rgba(111, 141, 255, 0.46);
  background: linear-gradient(100deg, rgba(91, 125, 255, 0.22), rgba(255, 139, 199, 0.14));
  color: #e6edff;
}

.update-pill.available:hover {
  border-color: rgba(148, 174, 255, 0.7);
  color: #ffffff;
}

.update-pill.error {
  border-color: rgba(248, 113, 113, 0.25);
  background: rgba(248, 113, 113, 0.08);
  color: #f5a3a3;
}

.update-pill.checking {
  color: #91b2ff;
}

.status-hint {
  font-size: 11.5px;
  color: #536184;
}

.redetect {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid rgba(108, 133, 255, 0.16);
  border-radius: 7px;
  background: rgba(89, 116, 210, 0.07);
  color: #8f9ec1;
  font-size: 12px;
  cursor: pointer;
  transition: 0.18s ease;
}

.redetect:hover {
  color: #dbe4ff;
  border-color: rgba(108, 133, 255, 0.32);
}

.spin {
  animation: rotate 0.9s linear infinite;
}

@keyframes rotate {
  to { transform: rotate(360deg); }
}
</style>

<script setup lang="ts">
import * as echarts from 'echarts'
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = withDefaults(defineProps<{ option: Record<string, unknown>; height?: string }>(), {
  height: '200px',
})

const root = ref<HTMLDivElement | null>(null)
let chart: echarts.ECharts | null = null
let observer: ResizeObserver | null = null
let pixelRatio = 1

function render() {
  if (!chart || !props.option) return
  chart.setOption(props.option as never, true)
}

function currentPixelRatio() {
  return Math.max(1, window.devicePixelRatio || 1)
}

function initChart() {
  if (!root.value) return
  chart?.dispose()
  pixelRatio = currentPixelRatio()
  chart = echarts.init(root.value, undefined, { renderer: 'canvas', devicePixelRatio: pixelRatio })
  render()
}

function handleResize() {
  if (!chart) return
  const next = currentPixelRatio()
  if (Math.abs(next - pixelRatio) > 0.01) {
    initChart()
    return
  }
  chart.resize()
}

onMounted(() => {
  if (!root.value) return
  initChart()
  observer = new ResizeObserver(handleResize)
  observer.observe(root.value)
  window.addEventListener('resize', handleResize)
})

watch(() => props.option, render, { deep: true })

onBeforeUnmount(() => {
  observer?.disconnect()
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div ref="root" class="chart-root" :style="{ height }"></div>
</template>

<style scoped>
.chart-root {
  width: 100%;
  min-width: 0;
}
</style>

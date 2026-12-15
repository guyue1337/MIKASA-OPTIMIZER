<script setup lang="ts">
import {
  NConfigProvider,
  NDialogProvider,
  NMessageProvider,
  dateZhCN,
  darkTheme,
  zhCN,
  type GlobalThemeOverrides,
} from 'naive-ui'
import AppShell from './components/AppShell.vue'

const darkOverrides: GlobalThemeOverrides = {
  common: {
    primaryColor: '#6d8cff',
    primaryColorHover: '#8aa3ff',
    primaryColorPressed: '#526ee0',
    primaryColorSuppl: '#7c5cff',
    successColor: '#22c55e',
    warningColor: '#f59e0b',
    errorColor: '#f87171',
    bodyColor: 'transparent',
    cardColor: 'rgba(13, 20, 40, 0.72)',
    modalColor: '#0d1428',
    popoverColor: '#101a30',
    tableColor: 'transparent',
    inputColor: 'rgba(9, 15, 31, 0.72)',
    borderColor: 'rgba(112, 139, 255, 0.18)',
    dividerColor: 'rgba(112, 139, 255, 0.14)',
    textColorBase: '#e8edff',
    textColor1: '#e8edff',
    textColor2: '#aab4d8',
    textColor3: '#7b87ac',
    placeholderColor: '#596383',
    borderRadius: '10px',
    fontFamily: '"Segoe UI Variable Text", "Microsoft YaHei UI", "Microsoft YaHei", "Segoe UI", "PingFang SC", system-ui, sans-serif',
  },
  Button: {
    borderRadiusMedium: '10px',
    fontWeight: '600',
  },
  Input: {
    borderRadius: '10px',
    color: 'rgba(7, 12, 26, 0.72)',
    colorFocus: 'rgba(9, 16, 34, 0.9)',
    border: '1px solid rgba(110, 135, 255, 0.18)',
    borderFocus: '1px solid rgba(109, 140, 255, 0.72)',
    boxShadowFocus: '0 0 0 3px rgba(109, 140, 255, 0.12)',
  },
  Select: {
    peers: {
      InternalSelection: {
        color: 'rgba(7, 12, 26, 0.72)',
        colorActive: 'rgba(9, 16, 34, 0.9)',
        border: '1px solid rgba(110, 135, 255, 0.18)',
        borderActive: '1px solid rgba(109, 140, 255, 0.72)',
        boxShadowActive: '0 0 0 3px rgba(109, 140, 255, 0.12)',
      },
    },
  },
  DataTable: {
    thColor: 'rgba(17, 27, 52, 0.8)',
    thTextColor: '#8794b8',
    tdColor: 'transparent',
    tdColorHover: 'rgba(109, 140, 255, 0.05)',
    borderColor: 'rgba(112, 139, 255, 0.1)',
  },
  Switch: {
    railColorActive: '#6d8cff',
  },
  Tabs: {
    tabTextColorActiveLine: '#dce4ff',
    tabTextColorHoverLine: '#dce4ff',
    barColor: '#7c5cff',
    tabTextColorLine: '#7b87ac',
  },
  Progress: {
    railColor: 'rgba(109, 140, 255, 0.12)',
    fillColor: 'linear-gradient(90deg, #6d8cff, #9b5cff)',
  },
}

</script>

<template>
  <n-config-provider
    :theme="darkTheme"
    :theme-overrides="darkOverrides"
    :locale="zhCN"
    :date-locale="dateZhCN"
  >
    <n-message-provider placement="top">
      <n-dialog-provider>
        <AppShell />
      </n-dialog-provider>
    </n-message-provider>
  </n-config-provider>
</template>

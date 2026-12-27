<script setup lang="ts" generic="T extends string | number">
import { computed, nextTick, onBeforeUnmount, ref, useId, watch } from 'vue'
import { Check, ChevronDown } from '@lucide/vue'

interface SelectOption<T extends string | number> {
  label: string
  value: T
  disabled?: boolean
}

const props = withDefaults(defineProps<{
  modelValue: T
  options: ReadonlyArray<SelectOption<T>>
  disabled?: boolean
  compact?: boolean
  plain?: boolean
  ariaLabel?: string
}>(), {
  disabled: false,
  compact: false,
  plain: false,
  ariaLabel: '',
})

const emit = defineEmits<{
  'update:modelValue': [value: T]
}>()

const root = ref<HTMLDivElement | null>(null)
const trigger = ref<HTMLButtonElement | null>(null)
const menu = ref<HTMLDivElement | null>(null)
const open = ref(false)
const activeIndex = ref(-1)
const menuStyle = ref<Record<string, string>>({})
const menuId = `app-select-${useId()}`

const selectedIndex = computed(() => props.options.findIndex((item) => item.value === props.modelValue))
const selectedOption = computed(() => props.options[selectedIndex.value])
const displayLabel = computed(() => selectedOption.value?.label ?? String(props.modelValue ?? ''))

function nextEnabledIndex(start: number, step: number) {
  if (!props.options.length) return -1
  let index = start
  for (let count = 0; count < props.options.length; count += 1) {
    index = (index + step + props.options.length) % props.options.length
    if (!props.options[index].disabled) return index
  }
  return -1
}

function updatePosition() {
  if (!trigger.value) return
  const rect = trigger.value.getBoundingClientRect()
  const edge = 8
  const gap = 6
  const width = Math.max(rect.width, 164)
  const maxHeight = Math.min(272, window.innerHeight - edge * 2)
  const itemHeight = document.documentElement.classList.contains('platform-mobile') ? 44 : 36
  const estimatedHeight = Math.min(props.options.length * itemHeight + 14, maxHeight)
  const fitsBelow = rect.bottom + gap + estimatedHeight <= window.innerHeight - edge
  const left = Math.min(Math.max(edge, rect.left), Math.max(edge, window.innerWidth - width - edge))
  const top = fitsBelow
    ? rect.bottom + gap
    : Math.max(edge, rect.top - gap - estimatedHeight)

  menuStyle.value = {
    left: `${Math.round(left)}px`,
    top: `${Math.round(top)}px`,
    width: `${Math.round(width)}px`,
    maxHeight: `${Math.round(maxHeight)}px`,
  }
}

function scrollActiveIntoView() {
  if (activeIndex.value < 0) return
  menu.value?.querySelector<HTMLElement>(`[data-index="${activeIndex.value}"]`)?.scrollIntoView({ block: 'nearest' })
}

function openMenu(direction = 0) {
  if (props.disabled || !props.options.length) return
  let index = selectedIndex.value
  if (index < 0 || props.options[index]?.disabled) {
    index = nextEnabledIndex(direction < 0 ? 0 : -1, direction < 0 ? -1 : 1)
  } else if (direction !== 0) {
    index = nextEnabledIndex(index, direction)
  }
  activeIndex.value = index
  open.value = true
  updatePosition()
  nextTick(() => {
    updatePosition()
    scrollActiveIntoView()
  })
}

function closeMenu(returnFocus = false) {
  if (!open.value) return
  open.value = false
  if (returnFocus) nextTick(() => trigger.value?.focus())
}

function toggleMenu() {
  if (open.value) closeMenu()
  else openMenu()
}

function selectOption(option: SelectOption<T>) {
  if (option.disabled) return
  emit('update:modelValue', option.value)
  closeMenu(true)
}

function moveActive(step: number) {
  if (!props.options.length) return
  activeIndex.value = nextEnabledIndex(activeIndex.value, step)
  nextTick(scrollActiveIntoView)
}

function onTriggerKeydown(event: KeyboardEvent) {
  if (props.disabled) return

  if (!open.value) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Enter' || event.key === ' ') {
      event.preventDefault()
      openMenu(event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0)
    }
    return
  }

  if (event.key === 'ArrowDown') {
    event.preventDefault()
    moveActive(1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    moveActive(-1)
  } else if (event.key === 'Home') {
    event.preventDefault()
    activeIndex.value = nextEnabledIndex(-1, 1)
    nextTick(scrollActiveIntoView)
  } else if (event.key === 'End') {
    event.preventDefault()
    activeIndex.value = nextEnabledIndex(0, -1)
    nextTick(scrollActiveIntoView)
  } else if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    const option = props.options[activeIndex.value]
    if (option) selectOption(option)
  } else if (event.key === 'Escape') {
    event.preventDefault()
    closeMenu(true)
  } else if (event.key === 'Tab') {
    closeMenu()
  }
}

function onDocumentPointerDown(event: PointerEvent) {
  const target = event.target
  if (!(target instanceof Node)) return
  if (root.value?.contains(target) || menu.value?.contains(target)) return
  closeMenu()
}

function onViewportChange(event?: Event) {
  if (event?.type === 'scroll' && event.target instanceof Node && menu.value?.contains(event.target)) return
  updatePosition()
}

function attachListeners() {
  document.addEventListener('pointerdown', onDocumentPointerDown, true)
  window.addEventListener('resize', onViewportChange)
  window.addEventListener('scroll', onViewportChange, true)
}

function detachListeners() {
  document.removeEventListener('pointerdown', onDocumentPointerDown, true)
  window.removeEventListener('resize', onViewportChange)
  window.removeEventListener('scroll', onViewportChange, true)
}

watch(open, (isOpen) => {
  if (isOpen) attachListeners()
  else detachListeners()
})

watch(() => props.disabled, (disabled) => {
  if (disabled) closeMenu()
})

watch(() => props.options, () => {
  if (open.value) updatePosition()
}, { deep: true })

onBeforeUnmount(detachListeners)
</script>

<template>
  <div
    ref="root"
    class="app-select"
    :class="{ 'is-open': open, 'is-disabled': disabled, 'is-compact': compact, 'is-plain': plain }"
  >
    <button
      ref="trigger"
      type="button"
      class="app-select__trigger"
      :disabled="disabled"
      :aria-label="ariaLabel || undefined"
      :aria-expanded="open"
      aria-haspopup="listbox"
      :aria-controls="menuId"
      @click="toggleMenu"
      @keydown="onTriggerKeydown"
    >
      <span class="app-select__value">{{ displayLabel }}</span>
      <ChevronDown class="app-select__chevron" :size="compact ? 12 : 14" aria-hidden="true" />
    </button>

    <Teleport to="body">
      <div
        v-if="open"
        :id="menuId"
        ref="menu"
        class="app-select__menu"
        role="listbox"
        :style="menuStyle"
        :aria-label="ariaLabel || undefined"
      >
        <button
          v-for="(option, index) in options"
          :key="`${index}-${String(option.value)}`"
          type="button"
          class="app-select__option"
          :class="{
            'is-active': index === activeIndex,
            'is-selected': option.value === modelValue,
          }"
          role="option"
          :aria-selected="option.value === modelValue"
          :data-index="index"
          :disabled="option.disabled"
          @mouseenter="!option.disabled && (activeIndex = index)"
          @click="selectOption(option)"
        >
          <span>{{ option.label }}</span>
          <Check v-if="option.value === modelValue" :size="14" class="app-select__check" aria-hidden="true" />
        </button>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.app-select {
  position: relative;
  display: block;
  width: 100%;
  min-width: 0;
}

.app-select__trigger {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  height: 34px;
  padding: 0 10px 0 11px;
  border: 1px solid var(--line);
  border-radius: 7px;
  outline: none;
  background: rgba(5, 10, 23, 0.68);
  color: #c8d6f1;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.16s ease, background 0.16s ease, box-shadow 0.16s ease, color 0.16s ease;
}

.app-select__trigger:hover:not(:disabled) {
  border-color: rgba(109, 140, 255, 0.36);
  background: rgba(12, 22, 45, 0.82);
}

.app-select.is-open .app-select__trigger,
.app-select__trigger:focus-visible {
  border-color: rgba(109, 140, 255, 0.68);
  box-shadow: 0 0 0 3px rgba(109, 140, 255, 0.12);
}

.app-select__trigger:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.app-select__value {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.app-select__chevron {
  flex-shrink: 0;
  color: #7f90b5;
  transition: transform 0.18s ease, color 0.18s ease;
}

.app-select.is-open .app-select__chevron {
  transform: rotate(180deg);
  color: #b9caff;
}

.app-select.is-compact {
  width: auto;
  min-width: 72px;
}

.app-select.is-compact .app-select__trigger {
  width: auto;
  height: 28px;
  padding: 0 8px 0 9px;
  border-radius: 7px;
  font-size: 11.5px;
}

.app-select.is-compact .app-select__value {
  overflow: visible;
}

.app-select.is-plain {
  width: auto;
}

.app-select.is-plain .app-select__trigger {
  height: 100%;
  min-height: 0;
  padding: 0 2px;
  border: 0;
  background: transparent;
  box-shadow: none;
  color: #b5c5e8;
  font-size: 11.5px;
}

.app-select.is-plain .app-select__trigger:hover:not(:disabled),
.app-select.is-plain.is-open .app-select__trigger,
.app-select.is-plain .app-select__trigger:focus-visible {
  background: transparent;
  box-shadow: none;
  color: #e5edff;
}

.app-select__menu {
  position: fixed;
  z-index: 1200;
  overflow-y: auto;
  padding: 6px;
  border: 1px solid rgba(116, 143, 255, 0.3);
  border-radius: 12px;
  background: linear-gradient(160deg, rgba(16, 27, 54, 0.985), rgba(8, 14, 31, 0.99));
  color: #dce5ff;
  box-shadow:
    0 20px 52px rgba(1, 5, 18, 0.56),
    inset 0 1px 0 rgba(255, 255, 255, 0.07);
  backdrop-filter: blur(20px);
  animation: select-menu-in 0.14s ease-out;
  scrollbar-width: thin;
  scrollbar-color: rgba(109, 140, 255, 0.32) transparent;
}

.app-select__option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  min-height: 34px;
  padding: 7px 9px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: #b7c6e8;
  font-size: 12px;
  line-height: 1.35;
  text-align: left;
  cursor: pointer;
  transition: background 0.12s ease, color 0.12s ease;
}

.app-select__option.is-active,
.app-select__option:hover:not(:disabled) {
  background: rgba(103, 133, 255, 0.15);
  color: #f0f4ff;
}

.app-select__option.is-selected {
  color: #e6eeff;
  font-weight: 600;
}

.app-select__option:disabled {
  opacity: 0.42;
  cursor: not-allowed;
}

.app-select__check {
  flex-shrink: 0;
  color: #91a9ff;
}

@keyframes select-menu-in {
  from {
    opacity: 0;
    transform: translateY(-4px) scale(0.985);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

@media (prefers-reduced-motion: reduce) {
  .app-select__trigger,
  .app-select__chevron {
    transition: none;
  }

  .app-select__menu {
    animation: none;
  }
}
</style>

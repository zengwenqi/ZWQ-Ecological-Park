<template>
  <button
    type="button"
    class="day-night-switch"
    :class="{ 'is-night': modelValue }"
    role="switch"
    :aria-checked="modelValue"
    :aria-label="modelValue ? '切换到浅色主题' : '切换到深色主题'"
    :title="modelValue ? '切换到浅色主题' : '切换到深色主题'"
    @click="toggleSwitch"
    @keydown.enter.prevent="toggleSwitch"
    @keydown.space.prevent="toggleSwitch"
  >
    <span class="day-night-switch__track" />
  </button>
</template>

<script setup lang="ts">
const props = defineProps<{
  modelValue: boolean
}>()

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
}>()

function toggleSwitch(): void {
  emit('update:modelValue', !props.modelValue)
}
</script>

<style scoped>
.day-night-switch {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 68px;
  height: 30px;
  padding: 0;
  border: none;
  background: transparent;
  cursor: pointer;
  outline: none;
  -webkit-tap-highlight-color: transparent;
}

.day-night-switch:focus-visible {
  border-radius: 999px;
  box-shadow: 0 0 0 2px var(--ah-color-bg), 0 0 0 4px var(--ah-color-brand);
}

.day-night-switch__track {
  position: relative;
  width: 80px;
  height: 32px;
  flex: 0 0 auto;
  transform: scale(0.72);
  transform-origin: center;
  background:
    radial-gradient(circle at 18% 15px, #fff, #fff 4px, transparent 4.5px, transparent),
    radial-gradient(circle at 35% 32px, #fff, #fff 1px, transparent 1.5px, transparent),
    radial-gradient(circle at 10% 50px, #fff, #fff 2px, transparent 2.5px, transparent),
    radial-gradient(circle at 25% 12px, #fff, #fff 2px, transparent 2.5px, transparent),
    radial-gradient(circle at 15% 35px, #fff, #fff 1px, transparent 1.5px, transparent),
    radial-gradient(circle at 30% 52px, #fff, #fff 3px, transparent 3.5px, transparent),
    radial-gradient(circle at 5% 22px, #fff, #fff 0.5px, transparent 1px, transparent),
    radial-gradient(circle at 25% 42px, #fff, #fff 0.5px, transparent 1px, transparent),
    radial-gradient(circle at 7% 25px, #fff, #fff 0.5px, transparent 1px, transparent),
    linear-gradient(90deg, #2b303e, #2b303e 50%, #5a81b4 50%, #5a81b4);
  background-repeat: no-repeat;
  background-size: 200% 100%;
  background-position: 100% 0;
  border-radius: 32px;
  box-shadow:
    0 -1px 2px #999,
    inset 0 1px 2px #333,
    0 1.5px 1.5px #ffe,
    inset 0 -1px 2px #ddd;
  overflow: hidden;
  transition: background-position 0.5s ease, box-shadow 0.5s ease;
}

.day-night-switch__track::before,
.day-night-switch__track::after {
  content: '';
  position: absolute;
  transition: 0.5s cubic-bezier(0.4, 0, 0.2, 1);
}

.day-night-switch__track::before {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #e9cb50;
  inset: 3px;
  box-shadow:
    0 0 2px #333,
    inset 1px 1px 1.5px #f8f4e4,
    inset -1px -1px 1.5px #665613;
  z-index: 1;
}

.day-night-switch__track::after {
  width: 24px;
  height: 24px;
  inset: 4px;
  border-radius: 50%;
  box-shadow:
    2.5px 15px 0 2.5px #fff,
    16.25px 15px 0 1.25px #fff,
    23.75px 17.5px 0 2.5px #fff,
    33.75px 11.25px 0 1.25px #fff,
    42.5px 8.75px 0 2.5px #fff,
    48.75px -1.25px 0 2.5px #fff,
    -2.5px 0 0 12.5px rgba(255, 255, 255, 0.2),
    3.75px 0 0 12.5px rgba(255, 255, 255, 0.15),
    10px 0 0 12.5px rgba(255, 255, 255, 0.21),
    2.5px 10px 0 2.5px #abc1d9,
    17.5px 8.75px 0 2.5px #abc1d9,
    23.75px 10px 0 2.5px #abc1d9,
    33.75px 5px 0 2.5px #abc1d9,
    38.75px 3.75px 0 2.5px #abc1d9,
    47.5px -5px 0 2.5px #abc1d9;
}

.day-night-switch:hover .day-night-switch__track::before {
  filter: contrast(90%) brightness(110%);
  scale: 1.05;
}

.day-night-switch.is-night .day-night-switch__track {
  background-position: 0 0;
}

.day-night-switch.is-night .day-night-switch__track::before {
  translate: 48px;
  background:
    radial-gradient(circle at 50% 5px, #939aa5, #939aa5 1.625px, transparent 1.75px, transparent),
    radial-gradient(circle at 35% 11.25px, #939aa5, #939aa5 2.875px, transparent 3px, transparent),
    radial-gradient(circle at 72% 12.5px, #939aa5, #939aa5 2.125px, transparent 2.25px, transparent),
    radial-gradient(#cbcdda, #cbcdda);
}

.day-night-switch.is-night .day-night-switch__track::after {
  transform: translate(48px);
  box-shadow:
    2.5px 15px 0 2.5px transparent,
    16.25px 15px 0 1.25px transparent,
    23.75px 17.5px 0 2.5px transparent,
    33.75px 11.25px 0 1.25px transparent,
    42.5px 8.75px 0 2.5px transparent,
    48.75px -1.25px 0 2.5px transparent,
    5px 0 0 25px rgba(255, 255, 255, 0.2),
    -7.5px 0 0 25px rgba(255, 255, 255, 0.15),
    -20px 0 0 25px rgba(255, 255, 255, 0.21),
    5px 20px 0 5px transparent,
    35px 17.5px 0 5px transparent,
    47.5px 20px 0 5px transparent,
    67.5px 10px 0 5px transparent,
    77.5px 7.5px 0 5px transparent,
    95px -10px 0 5px transparent;
}
</style>

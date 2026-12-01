<script setup lang="ts">
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'

const url = ref('')

onLoad((query) => {
  url.value = decodeURIComponent((query?.url as string) || '')
})
</script>

<template>
  <web-view v-if="url" :src="url" />
</template>

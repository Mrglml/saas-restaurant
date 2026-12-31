<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { menuArt } from '../../shared/menuArt'

const props = defineProps<{ name: string; image?: string }>()

const art = computed(() => menuArt(props.name))
const failed = ref(false)
watch(() => props.image, () => { failed.value = false })
</script>

<template>
  <img v-if="image && !failed" :src="image" alt="" loading="lazy" @error="failed = true" />
  <span v-else-if="art" class="illustration" :style="art" aria-hidden="true"></span>
  <img v-else src="./soup.svg" class="fallback" alt="" />
</template>

<style scoped>
.illustration {
  display:block;
  background-color:#fff3dd;
  aspect-ratio:1;
}
.fallback { background:#fff2dd; object-fit:contain; padding:8%; }
</style>

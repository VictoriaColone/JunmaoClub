<script setup lang="ts">
import {ref} from 'vue';
import {onShow} from '@dcloudio/uni-app';
import SocialListPage from '../../components/SocialListPage.vue';
const visit=ref(0);
onShow(()=>visit.value++);
</script>
<template><SocialListPage kind="favorites" :visit="visit"/></template>

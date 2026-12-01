import { createApp } from 'vue';
import App from './App.vue';
import router from './router';
import '@/styles/tokens.css';
import '@/styles/base.css';
import { initSmoothScroll } from '@/utils/smoothScroll';

const app = createApp(App);

app.use(router);
app.mount('#app');
initSmoothScroll();

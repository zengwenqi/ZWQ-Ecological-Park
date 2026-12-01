import type { Directive } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const cleanups = new WeakMap<HTMLElement, () => void>();

/**
 * v-spotlight：把指针坐标写入 --mx / --my，并把 data-spot 置为 on。
 * 具体光斑由使用方的 CSS 绘制，便于复用不同配色。
 */
export const vSpotlight: Directive<HTMLElement> = {
  mounted(el) {
    if (prefersReducedMotion()) {
      return;
    }

    const onMove = (event: PointerEvent): void => {
      const rect = el.getBoundingClientRect();
      el.style.setProperty('--mx', `${event.clientX - rect.left}px`);
      el.style.setProperty('--my', `${event.clientY - rect.top}px`);
      el.dataset.spot = 'on';
    };

    const onLeave = (): void => {
      el.dataset.spot = 'off';
    };

    el.addEventListener('pointermove', onMove, { passive: true });
    el.addEventListener('pointerleave', onLeave);

    cleanups.set(el, () => {
      el.removeEventListener('pointermove', onMove);
      el.removeEventListener('pointerleave', onLeave);
    });
  },
  unmounted(el) {
    cleanups.get(el)?.();
    cleanups.delete(el);
  }
};

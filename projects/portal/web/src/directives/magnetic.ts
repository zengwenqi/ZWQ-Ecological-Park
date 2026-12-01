import type { Directive } from 'vue';
import { clamp, hasFinePointer, prefersReducedMotion } from '@/utils/motion';

const DEFAULT_STRENGTH = 0.22;
const MAX_PULL = 12;

const cleanups = new WeakMap<HTMLElement, () => void>();

/**
 * v-magnetic：元素跟随指针做小幅位移（写入 --pull-x / --pull-y）。
 * 位移交给 CSS 的 translate 属性，避免覆盖元素自身的 transform 动画。
 */
export const vMagnetic: Directive<HTMLElement, number | undefined> = {
  mounted(el, binding) {
    if (!hasFinePointer() || prefersReducedMotion()) {
      return;
    }

    const strength = binding.value ?? DEFAULT_STRENGTH;

    const onEnter = (): void => {
      el.dataset.magneticActive = 'true';
    };

    const onMove = (event: PointerEvent): void => {
      const rect = el.getBoundingClientRect();
      const dx = event.clientX - (rect.left + rect.width / 2);
      const dy = event.clientY - (rect.top + rect.height / 2);
      el.style.setProperty('--pull-x', `${clamp(dx * strength, -MAX_PULL, MAX_PULL)}px`);
      el.style.setProperty('--pull-y', `${clamp(dy * strength, -MAX_PULL, MAX_PULL)}px`);
    };

    const onLeave = (): void => {
      delete el.dataset.magneticActive;
      el.style.setProperty('--pull-x', '0px');
      el.style.setProperty('--pull-y', '0px');
    };

    el.addEventListener('pointerenter', onEnter);
    el.addEventListener('pointermove', onMove, { passive: true });
    el.addEventListener('pointerleave', onLeave);

    cleanups.set(el, () => {
      el.removeEventListener('pointerenter', onEnter);
      el.removeEventListener('pointermove', onMove);
      el.removeEventListener('pointerleave', onLeave);
    });
  },
  unmounted(el) {
    cleanups.get(el)?.();
    cleanups.delete(el);
  }
};

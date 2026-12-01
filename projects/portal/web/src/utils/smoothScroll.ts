import Lenis from 'lenis';

let lenis: Lenis | null = null;
let frame = 0;

/** 初始化惯性滚动；系统开启“减少动态效果”时保持原生滚动 */
export function initSmoothScroll(): void {
  if (lenis || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    return;
  }
  lenis = new Lenis({
    duration: 1.05,
    smoothWheel: true,
    wheelMultiplier: 0.95,
    touchMultiplier: 1.4
  });

  const raf = (time: number) => {
    lenis?.raf(time);
    frame = requestAnimationFrame(raf);
  };
  frame = requestAnimationFrame(raf);
}

/** 路由切换时回到顶部，与 Lenis 的滚动状态保持同步 */
export function scrollToTop(immediate = true): void {
  if (lenis) {
    lenis.scrollTo(0, { immediate });
    return;
  }
  window.scrollTo({ top: 0, behavior: immediate ? 'auto' : 'smooth' });
}

/** 打开浮层时暂停惯性滚动，关闭后恢复 */
export function pauseSmoothScroll(): void {
  lenis?.stop();
}

export function resumeSmoothScroll(): void {
  lenis?.start();
}

export function stopSmoothScroll(): void {
  cancelAnimationFrame(frame);
  lenis?.destroy();
  lenis = null;
}

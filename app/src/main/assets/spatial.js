// Aether TV 遥控器焦点导航：给为鼠标设计的网页加上方向键移动 + 确认点击。
// 站点脚本（sites/*.js）通过 window.__aetherNav 上的钩子定制：
//   group     卡片容器选择器，卡片里的多个链接合并成一个焦点
//   initial   页面加载后默认聚焦的元素选择器
//   intercept(e)  返回 true 表示站点自己处理了这个按键
//   back()    返回 true 表示站点消费了返回键（如退出全屏）
(() => {
  'use strict';
  if (window.__aetherNav) return;
  const nav = window.__aetherNav = {
    group: null,
    initial: null,
    intercept: null,
    back: null,
    focus: el => { if (el) setFocus(el); else { cur = null; drawRing(); } },
    current: () => (cur && cur.isConnected ? cur : null),
  };

  const SELECTOR = [
    'a[href]', 'button', 'input:not([type=hidden])', 'textarea', 'select', 'summary',
    '[role=button]', '[role=link]', '[role=tab]', '[role=menuitem]', '[role=option]',
    '[tabindex]:not([tabindex="-1"])', '[onclick]', '[data-tv-focusable]',
  ].join(',');

  let cur = null;
  let ring = null;

  function ensureRing() {
    if (ring && ring.isConnected) return ring;
    ring = document.createElement('div');
    ring.id = '__aether_ring';
    ring.style.cssText = 'position:fixed;pointer-events:none;z-index:2147483647;display:none;' +
      'border:3px solid #fff;border-radius:10px;box-shadow:0 0 0 3px rgba(0,0,0,.6),0 0 28px rgba(255,255,255,.45);' +
      'transition:left .12s ease,top .12s ease,width .12s ease,height .12s ease';
    (document.body || document.documentElement).appendChild(ring);
    return ring;
  }

  function drawRing() {
    const r = ensureRing();
    if (!cur || !cur.isConnected) { r.style.display = 'none'; return; }
    const b = cur.getBoundingClientRect();
    if (b.width === 0 && b.height === 0) { r.style.display = 'none'; return; }
    r.style.display = 'block';
    r.style.left = (b.left - 4) + 'px';
    r.style.top = (b.top - 4) + 'px';
    r.style.width = (b.width + 2) + 'px';
    r.style.height = (b.height + 2) + 'px';
  }

  (function loop() { if (cur) drawRing(); requestAnimationFrame(loop); })();

  function shown(el, r) {
    if (r.width < 8 || r.height < 8) return false;
    const cs = getComputedStyle(el);
    if (cs.visibility === 'hidden' || cs.display === 'none' || Number(cs.opacity) === 0) return false;
    if (el.disabled || el.closest('[aria-hidden="true"],[inert]')) return false;
    // 屏内的元素要求能真正点到（被弹窗、遮罩挡住的不算）
    const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    if (cx >= 0 && cy >= 0 && cx < innerWidth && cy < innerHeight) {
      const hit = document.elementFromPoint(cx, cy);
      if (!hit) return false;
      if (hit !== el && !el.contains(hit) && !hit.contains(el)) {
        if (hit.id === '__aether_ring') return true;
        return false;
      }
    }
    return true;
  }

  // 只看当前屏上下各 1.5 屏以内的元素，页面再长也不会卡
  function candidates() {
    const lo = -innerHeight * 1.5, hi = innerHeight * 2.5;
    const seen = new Set();
    const out = [];
    for (let el of document.querySelectorAll(SELECTOR)) {
      if (nav.group) el = el.closest(nav.group) || el;
      if (seen.has(el)) continue;
      seen.add(el);
      const r = el.getBoundingClientRect();
      if (r.bottom < lo || r.top > hi) continue;
      if (!shown(el, r)) continue;
      out.push({ el, r });
    }
    // 去掉包含其他候选的大容器（比如整块链接区域里的小按钮）
    return out.filter(a => !out.some(b => b !== a && a.el.contains(b.el) && !(nav.group && a.el.matches(nav.group))));
  }

  function pick(dir) {
    const list = candidates();
    if (!list.length) return null;
    const from = cur && cur.isConnected ? cur.getBoundingClientRect() : null;
    if (!from) {
      // 还没有焦点：选屏内最靠左上的
      const vis = list.filter(c => c.r.top >= 0 && c.r.top < innerHeight);
      return (vis.length ? vis : list).sort((a, b) => (a.r.top - b.r.top) || (a.r.left - b.r.left))[0].el;
    }
    const fcx = from.left + from.width / 2, fcy = from.top + from.height / 2;
    let best = null, bestScore = Infinity;
    for (const { el, r } of list) {
      if (el === cur || el.contains(cur) || cur.contains(el)) continue;
      let primary, gap, off;
      const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      if (dir === 'right' || dir === 'left') {
        primary = dir === 'right' ? r.left - from.right : from.left - r.right;
        if (primary < -Math.min(from.width, r.width) * 0.3) continue;
        gap = Math.max(0, r.top - from.bottom, from.top - r.bottom);
        off = Math.abs(cy - fcy);
      } else {
        primary = dir === 'down' ? r.top - from.bottom : from.top - r.bottom;
        if (primary < -Math.min(from.height, r.height) * 0.3) continue;
        gap = Math.max(0, r.left - from.right, from.left - r.right);
        off = Math.abs(cx - fcx);
      }
      const score = Math.max(0, primary) + gap * 3 + off * 0.15;
      if (score < bestScore) { bestScore = score; best = el; }
    }
    return best;
  }

  function setFocus(el) {
    if (!el) return;
    cur = el;
    const r = el.getBoundingClientRect();
    const margin = innerHeight * 0.12;
    if (r.top < margin || r.bottom > innerHeight - margin || r.left < 0 || r.right > innerWidth) {
      el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' });
    }
    try { el.focus({ preventScroll: true }); } catch (_) {}
    drawRing();
  }

  function move(dir) {
    const next = pick(dir);
    if (next) { setFocus(next); return; }
    // 这个方向没有可选元素：上下就翻页，好让懒加载的内容出来
    if (dir === 'down') window.scrollBy({ top: innerHeight * 0.6, behavior: 'smooth' });
    if (dir === 'up') window.scrollBy({ top: -innerHeight * 0.6, behavior: 'smooth' });
  }

  function isTextField(el) {
    return el && (el.matches('textarea,[contenteditable=""],[contenteditable=true]') ||
      (el.matches('input') && !/^(button|submit|checkbox|radio|range|reset|image|file|color)$/i.test(el.type)));
  }

  function activate(el) {
    const r = el.getBoundingClientRect();
    const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    const onScreen = cx >= 0 && cy >= 0 && cx < innerWidth && cy < innerHeight;
    // 真实触摸最接近用户手点：能弹输入法、能触发 hover 菜单、target=_blank 也留在本页
    if (onScreen && window.AetherTV && AetherTV.tap) {
      AetherTV.tap(cx, cy);
      return;
    }
    el.click();
  }

  function video() {
    const vs = Array.from(document.querySelectorAll('video'));
    return vs.find(v => !v.paused) || vs.find(v => v.readyState > 0) || null;
  }

  const DIRS = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right' };

  window.addEventListener('keydown', e => {
    if (nav.intercept && nav.intercept(e)) return;

    // 媒体键：网页一般不认，统一在这里处理
    const v = video();
    if (v && (e.keyCode === 179 || e.keyCode === 228 || e.keyCode === 227)) {
      if (e.keyCode === 179) v.paused ? v.play() : v.pause();
      else v.currentTime = Math.max(0, v.currentTime + (e.keyCode === 228 ? 10 : -10));
      e.preventDefault(); e.stopImmediatePropagation();
      return;
    }

    const dir = DIRS[e.key];
    const active = document.activeElement;
    if (dir) {
      // 输入框里左右键用来移动光标
      if (isTextField(active) && (dir === 'left' || dir === 'right')) return;
      e.preventDefault(); e.stopImmediatePropagation();
      move(dir);
      return;
    }
    if (e.key === 'Enter' && !isTextField(active)) {
      const el = nav.current();
      if (!el) { move('down'); e.preventDefault(); return; }
      e.preventDefault(); e.stopImmediatePropagation();
      activate(el);
    }
  }, true);

  window.__aetherBack = () => {
    try { if (nav.back && nav.back()) return true; } catch (_) {}
    const a = document.activeElement;
    if (isTextField(a)) { a.blur(); return true; }
    return false;
  };

  function autofocus() {
    if (nav.current()) return;
    const el = nav.initial && Array.from(document.querySelectorAll(nav.initial))
      .find(x => { const r = x.getBoundingClientRect(); return r.width > 0 && r.top >= 0 && r.top < innerHeight; });
    setFocus(el || pick('down'));
  }
  const start = () => setTimeout(autofocus, 800);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start);
  else start();
  // 单页应用换页后焦点元素可能被移除
  setInterval(() => { if (cur && !cur.isConnected) { cur = null; drawRing(); autofocus(); } }, 700);
})();

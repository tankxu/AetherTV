// Aether TV · 哔哩哔哩适配（桌面版网页 + 遥控器）
// - 视口固定 1440 宽，WebView 缩放铺满 1080p 电视
// - 视频卡片合并成一个焦点；视频页自动网页全屏，"播放模式"下左右快进、确认暂停、上下退出全屏
(() => {
  'use strict';
  if (window.__aetherBili) return;
  window.__aetherBili = {
    // 快捷菜单"弹幕开关"调用
    toggleDanmaku() {
      const sw = document.querySelector('.bpx-player-dm-switch input[type=checkbox], .bui-danmaku-switch-input');
      if (sw) { sw.click(); showHint(sw.checked ? '弹幕已开' : '弹幕已关'); }
    },
  };
  const nav = window.__aetherNav;
  if (!nav) return;

  // ---------------------------------------------------------------- 语言
  // 电视系统是英文时 B 站会把标题、弹幕机翻成英文并弹"自动翻译"提示；伪装成简体中文
  try {
    Object.defineProperty(Navigator.prototype, 'language', { get: () => 'zh-CN', configurable: true });
    Object.defineProperty(Navigator.prototype, 'languages', { get: () => ['zh-CN', 'zh'], configurable: true });
  } catch (_) {}

  // ---------------------------------------------------------------- 视口
  const VIEWPORT = 'width=1440';
  function fixViewport() {
    let m = document.querySelector('meta[name=viewport]');
    if (!m) {
      if (!document.head) return;
      m = document.createElement('meta');
      m.name = 'viewport';
      document.head.appendChild(m);
    }
    if (m.content !== VIEWPORT) m.content = VIEWPORT;
  }
  new MutationObserver(fixViewport).observe(document.documentElement, { childList: true, subtree: true });

  // ---------------------------------------------------------------- 样式
  const css = `
    /* 广告卡片、下载 App 引导、右下角悬浮按钮 */
    .bili-video-card:has(.bili-video-card__info--ad), .feed-card:has(.bili-video-card__info--ad),
    .floor-single-card, .ad-report, .video-card-ad-small, #slide_ad, .adblock-tips,
    .palette-button-wrap, .download-entry, .vip-wrap, .fixed-sidenav-storage,
    .bili-header .left-entry .download-entry { display: none !important; }
    /* 焦点由 Aether 画框，去掉站点自己的 outline 以免双框 */
    :focus { outline: none !important; }
    html.__aether_full, html.__aether_full body { overflow: hidden !important; }
  `;
  function addStyle() {
    if (document.getElementById('__aether_bili_css')) return;
    const s = document.createElement('style');
    s.id = '__aether_bili_css';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
  }

  // ---------------------------------------------------------------- 焦点
  nav.group = [
    '.bpx-player-container', // 播放器整体一个焦点，按确认进全屏
    '.bili-video-card', '.video-page-card-small', '.video-card', '.bili-live-card',
    '.small-item', '.list-item', '.video-episode-card', '.ep-item', '.bili-dyn-item',
  ].join(',');
  nav.initial = '.bili-video-card, .video-card';

  // ---------------------------------------------------------------- 视频页 / 播放模式
  const isPlayerPage = () => /^\/(video|bangumi\/play|list|festival|medialist\/play)\//.test(location.pathname);
  const player = () => document.querySelector('.bpx-player-container, #bilibili-player');
  const video = () => document.querySelector('.bpx-player-video-area video, #bilibili-player video, video');
  let playing = false;          // 是否处于播放模式（网页全屏、遥控直接控制播放器）
  let autoFor = null;           // 已经为哪个 URL 自动进过全屏，避免退出后又被拉回去

  function isWebFull() {
    const p = player();
    return !!p && (p.getAttribute('data-screen') === 'web' || p.classList.contains('mode-webscreen'));
  }
  function webButton() {
    return document.querySelector('.bpx-player-ctrl-web, .squirtle-video-pagefullscreen');
  }
  function setWebFull(on) {
    if (isWebFull() === on) return true;
    const b = webButton();
    if (!b) return false;
    b.click();
    return true;
  }

  function enterPlay() {
    if (!setWebFull(true)) return false;
    playing = true;
    document.documentElement.classList.add('__aether_full');
    nav.focus(null);
    const ring = document.getElementById('__aether_ring');
    if (ring) ring.style.display = 'none';
    const v = video();
    if (v && v.paused) v.play().catch(() => {});
    return true;
  }
  function exitPlay() {
    playing = false;
    document.documentElement.classList.remove('__aether_full');
    setWebFull(false);
    // 退出后聚焦到播放器本身，按确认可以再进全屏
    setTimeout(() => { const p = player(); if (p) nav.focus(p); }, 300);
  }

  function showHint(text) {
    let h = document.getElementById('__aether_hint');
    if (!h) {
      h = document.createElement('div');
      h.id = '__aether_hint';
      h.style.cssText = 'position:fixed;left:50%;top:6%;transform:translateX(-50%);z-index:2147483647;' +
        'background:rgba(0,0,0,.72);color:#fff;font:600 22px/1.4 system-ui,sans-serif;padding:10px 22px;' +
        'border-radius:999px;pointer-events:none;transition:opacity .3s';
      document.documentElement.appendChild(h);
    }
    h.textContent = text;
    h.style.opacity = '1';
    clearTimeout(showHint.t);
    showHint.t = setTimeout(() => { h.style.opacity = '0'; }, 1600);
  }
  const fmt = s => { s = Math.max(0, Math.floor(s)); const m = Math.floor(s / 60); return m + ':' + String(s % 60).padStart(2, '0'); };

  nav.intercept = e => {
    if (playing && !isWebFull()) playing = false; // 被站点自己退出了
    if (!playing) {
      // 播放器有焦点时按确认 = 进入播放模式
      const c = nav.current();
      if (e.key === 'Enter' && c && isPlayerPage() && c === player()) {
        e.preventDefault(); e.stopImmediatePropagation();
        enterPlay();
        return true;
      }
      return false;
    }
    const v = video();
    switch (e.key) {
      case 'ArrowLeft':
      case 'ArrowRight': {
        if (!v) return false;
        const step = e.repeat ? 15 : 5;
        v.currentTime = Math.max(0, Math.min(v.duration || 1e9, v.currentTime + (e.key === 'ArrowRight' ? step : -step)));
        showHint((e.key === 'ArrowRight' ? '⏩ ' : '⏪ ') + fmt(v.currentTime) + ' / ' + fmt(v.duration || 0));
        break;
      }
      case 'Enter':
        if (v) { v.paused ? v.play() : v.pause(); showHint(v.paused ? '⏸ 暂停' : '▶ 播放'); }
        break;
      case 'ArrowUp':
      case 'ArrowDown':
        exitPlay();
        break;
      default:
        return false;
    }
    e.preventDefault(); e.stopImmediatePropagation();
    return true;
  };

  nav.back = () => {
    if (playing) { exitPlay(); return true; }
    // 登录框等弹窗：点关闭按钮
    const close = document.querySelector('.bili-mini-close-icon, .bili-mini-close, .login-close, .vui_dialog--close');
    if (close && close.getBoundingClientRect().width > 0) { close.click(); return true; }
    return false;
  };

  // 进入视频页后等播放器就绪，自动网页全屏
  setInterval(() => {
    if (!isPlayerPage()) { playing = false; document.documentElement.classList.remove('__aether_full'); return; }
    if (autoFor === location.pathname) return;
    const v = video();
    if (v && v.readyState > 0 && webButton()) {
      autoFor = location.pathname;
      enterPlay();
    }
  }, 500);

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', () => { addStyle(); fixViewport(); });
  else { addStyle(); fixViewport(); }
})();

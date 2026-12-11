// Aether TV 去广告（尽力而为，保守策略）
// 思路参考 iOS 版 Aether/Resources/aether-adblock.js 的 json-prune / fetch / XHR 改写，
// 只针对 YouTube InnerTube 响应，只删除广告字段，不删除列表里的条目、不拦截请求。
// 任何一步出错都原样放行，宁可漏广告也不让页面卡住。
(() => {
  'use strict';
  if (window.__aetherTvAdblock) return;
  try { Object.defineProperty(window, '__aetherTvAdblock', { value: true }); } catch (_) { return; }

  // 广告字段：出现在 /youtubei/v1/player、/next 的响应以及嵌套的 playerResponse 里
  const AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];
  const MAX_DEPTH = 3; // 只看浅层：response / response.playerResponse / response.xxx.playerResponse

  const $parse = JSON.parse;
  const $stringify = JSON.stringify;
  const $Reflect = Reflect;
  const $Proxy = Proxy;
  const $Response = window.Response;
  let pruned = 0;

  function prune(obj, depth) {
    if (!obj || typeof obj !== 'object' || depth > MAX_DEPTH) return false;
    let hit = false;
    if (!Array.isArray(obj)) {
      for (const k of AD_KEYS) {
        if (k in obj) { try { delete obj[k]; hit = true; } catch (_) {} }
      }
      // 只往下钻 playerResponse 这一类已知容器，避免遍历整棵大树
      for (const k in obj) {
        if (k === 'playerResponse' || k === 'response') {
          if (prune(obj[k], depth + 1)) hit = true;
        }
      }
    } else {
      for (let i = 0; i < obj.length && i < 8; i++) {
        if (prune(obj[i], depth + 1)) hit = true;
      }
    }
    if (hit) pruned++;
    return hit;
  }

  // 便宜的预判：文本里没出现广告字段就不做任何事
  const AD_RE = /"(?:adPlacements|playerAds|adSlots|adBreakHeartbeatParams)"/;

  function rewriteText(text) {
    if (typeof text !== 'string' || !AD_RE.test(text)) return text;
    try {
      const obj = $parse(text);
      return prune(obj, 0) ? $stringify(obj) : text;
    } catch (_) {
      return text;
    }
  }

  const isInnerTube = (url) => /\/youtubei\/v1\/(?:player|next|get_watch|reel)/.test(String(url || ''));

  // 1) JSON.parse：覆盖内联数据和以文本方式解析的响应
  try {
    JSON.parse = new $Proxy($parse, {
      apply(target, thisArg, args) {
        const obj = $Reflect.apply(target, thisArg, args);
        try {
          if (obj && typeof obj === 'object' && typeof args[0] === 'string' && AD_RE.test(args[0])) prune(obj, 0);
        } catch (_) {}
        return obj;
      },
    });
  } catch (_) {}

  // 2) fetch：InnerTube 请求的响应体改写
  try {
    const $fetch = window.fetch;
    if ($fetch) {
      window.fetch = new $Proxy($fetch, {
        apply(target, thisArg, args) {
          const p = $Reflect.apply(target, thisArg, args);
          let url = '';
          try { url = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url) || String(args[0]); } catch (_) {}
          if (!isInnerTube(url)) return p;
          return p.then((resp) => {
            if (!resp || !resp.ok) return resp;
            return resp.clone().text().then((text) => {
              const out = rewriteText(text);
              if (out === text) return resp;
              const r = new $Response(out, { status: resp.status, statusText: resp.statusText, headers: resp.headers });
              try {
                Object.defineProperty(r, 'url', { value: resp.url });
                Object.defineProperty(r, 'type', { value: resp.type });
              } catch (_) {}
              return r;
            }).catch(() => resp);
          });
        },
      });
    }
  } catch (_) {}

  // 3) XHR：TV 客户端部分请求走 XMLHttpRequest
  try {
    const proto = XMLHttpRequest.prototype;
    const urls = new WeakMap();
    const cache = new WeakMap();
    proto.open = new $Proxy(proto.open, {
      apply(target, xhr, args) {
        try { urls.set(xhr, String(args[1] || '')); } catch (_) {}
        return $Reflect.apply(target, xhr, args);
      },
    });
    const textDesc = Object.getOwnPropertyDescriptor(proto, 'responseText');
    const respDesc = Object.getOwnPropertyDescriptor(proto, 'response');
    const rewritten = (xhr) => {
      if (xhr.readyState !== 4 || !isInnerTube(urls.get(xhr))) return null;
      const type = xhr.responseType;
      if (type !== '' && type !== 'text') return null; // json/arraybuffer 交给 JSON.parse 钩子或放行
      if (cache.has(xhr)) return cache.get(xhr);
      const out = rewriteText(textDesc.get.call(xhr));
      cache.set(xhr, out);
      return out;
    };
    if (textDesc && textDesc.get && respDesc && respDesc.get) {
      Object.defineProperty(proto, 'responseText', {
        configurable: true, enumerable: true,
        get() { try { const t = rewritten(this); if (t !== null) return t; } catch (_) {} return textDesc.get.call(this); },
      });
      Object.defineProperty(proto, 'response', {
        configurable: true, enumerable: true,
        get() { try { const t = rewritten(this); if (t !== null) return t; } catch (_) {} return respDesc.get.call(this); },
      });
    }
  } catch (_) {}

  // 调试用：在 chrome://inspect 控制台里看 window.__aetherTvPruned()
  try { Object.defineProperty(window, '__aetherTvPruned', { value: () => pruned }); } catch (_) {}
})();

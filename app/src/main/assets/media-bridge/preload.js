(() => {
  if (location.protocol !== 'https:' || browser.extension?.inIncognitoContext) return;
  const original = location.href;
  const run = async () => {
    if (document.hidden || original !== location.href) return;
    try {
      if (await browser.runtime.sendNativeMessage('downloader', {preloadAllowed:true}) !== true) return;
    } catch { return; }
    if (!document.head || document.hidden || original !== location.href) return;
    const seen = new Set();
    const links = document.links;
    for (let i=0; i<Math.min(links.length,100) && seen.size<2; i++) {
      const link = links[i];
      if (link.hasAttribute('download') || link.hasAttribute('onclick') || link.relList?.contains('nofollow')) continue;
      let u;
      try { u = new URL(link.href); } catch { continue; }
      if (u.origin !== location.origin || u.username || u.password || u.search || u.hash ||
          u.pathname === location.pathname || seen.has(u.href)) continue;
      if (!/^\/(?:wiki|articles?|news|blog|posts?|stories|docs)\/[a-z0-9_/-]+\/?$/i.test(u.pathname) ||
          /logout|sign[-_]?out|login|delete|unsubscribe|remove|download|checkout|cart|account|payment|purchase|confirm|reset|admin/i.test(u.pathname)) continue;
      const rect = link.getBoundingClientRect();
      if (!rect.width || !rect.height || rect.bottom<0 || rect.top>innerHeight*1.5) continue;
      const hint = document.createElement('link');
      hint.rel='prefetch';
      hint.href=u.href;
      hint.referrerPolicy='no-referrer';
      document.head.appendChild(hint);
      seen.add(u.href);
    }
  };
  window.addEventListener('load', () => window.requestIdleCallback(run,{timeout:2000}), {once:true});
})();

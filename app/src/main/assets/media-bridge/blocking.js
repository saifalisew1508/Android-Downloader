// Local rule checks only. Never forward request bodies, headers or URL parameters.
(() => {
  async function before(details) {
    if (details.tabId < 0 || details.type === "main_frame") return {};
    let timer;
    try {
      const page = new URL(details.frameAncestors?.at(-1)?.url || details.documentUrl || details.originUrl);
      const resource = new URL(details.url);
      if (!/^https?:$/.test(page.protocol) || !/^https?:$/.test(resource.protocol)) return {};
      const reply = await Promise.race([
        browser.runtime.sendNativeMessage("velox_filter", {
          page: page.origin,
          resource: resource.origin + resource.pathname
        }),
        new Promise(resolve => { timer = setTimeout(() => resolve(false), 800); })
      ]);
      return reply === true ? {cancel:true} : {};
    } catch (_) {
      return {};
    } finally {
      clearTimeout(timer);
    }
  }
  browser.webRequest.onBeforeRequest.addListener(before,
    {urls:["https://*/*","http://*/*"]}, ["blocking"]);
})();

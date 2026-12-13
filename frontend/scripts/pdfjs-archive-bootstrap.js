/* Runs before the upstream generic viewer initializes. No document scripts or CDN. */
(() => {
  "use strict";
  const query = new URLSearchParams(location.search);
  const file = query.get("file") || "";
  const allowed = /^\/api\/backend\/api\/v1\/files\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/preview$/i;
  // Disable upstream URL-based loading: the archive transport below discovers
  // the size from a 206 response, without relying on Content-Length.
  history.replaceState(null, "", location.pathname + "?file=");
  const lifetime = new AbortController();
  const MAX_CHUNK = 1024 * 1024;
  let failed = false;
  function fail(error) {
    if (failed || lifetime.signal.aborted) return;
    failed = true;
    lifetime.abort();
    console.error("Archive PDF transport:", error);
    const banner = document.createElement("div");
    banner.setAttribute("role", "alert");
    banner.textContent = "تعذرت قراءة PDF: " + (error instanceof Error ? error.message : "خطأ في القراءة");
    banner.style.cssText = "position:fixed;top:50px;left:12px;right:12px;padding:12px;background:#fff4e5;color:#713f12;z-index:99999;direction:rtl";
    document.body.append(banner);
    void window.PDFViewerApplication?.close().catch(() => {});
  }
  async function readRange(begin, end, total = null) {
    const signal = AbortSignal.any([lifetime.signal, AbortSignal.timeout(60000)]);
    const send = () => fetch(file, {
      credentials: "same-origin", cache: "no-store", redirect: "error", signal,
      headers: {Range: "bytes=" + begin + "-" + (end - 1)}
    });
    let response = await send();
    if (response.status === 401) {
      await response.body?.cancel().catch(() => {});
      const refresh = await fetch("/api/session/refresh", {method:"POST", credentials:"same-origin", signal});
      if (refresh.ok) response = await send();
    }
    const match = /^bytes (\d+)-(\d+)\/(\d+)$/.exec(response.headers.get("content-range") || "");
    const size = Number(match?.[3]);
    const valid = response.status === 206 && match &&
      Number(match[1]) === begin && Number(match[2]) === end - 1 &&
      Number.isSafeInteger(size) && size >= end &&
      (total === null || size === total) &&
      (response.headers.get("content-type") || "").startsWith("application/pdf") &&
      (response.headers.get("content-encoding") || "identity") === "identity";
    if (!valid || !response.body) {
      await response.body?.cancel().catch(() => {});
      throw new Error("استجابة نطاق غير صالحة (HTTP " + response.status + ")");
    }
    const expected = end - begin;
    const bytes = new Uint8Array(expected);
    const reader = response.body.getReader();
    let offset = 0;
    try {
      for (;;) {
        const {value, done} = await reader.read();
        if (done) break;
        if (offset + value.byteLength > expected) throw new Error("تجاوز حجم نطاق القراءة");
        bytes.set(value, offset); offset += value.byteLength;
      }
      if (offset !== expected) throw new Error("نطاق قراءة غير مكتمل");
    } finally {
      await reader.cancel().catch(() => {});
      reader.releaseLock();
    }
    return {bytes, size};
  }
  async function openArchive() {
    if (!allowed.test(file)) return;
    const app = window.PDFViewerApplication;
    await app.initializedPromise;
    const {size} = await readRange(0, 1);
    const {PDFDataRangeTransport} = globalThis.pdfjsLib;
    // The official viewer and our transport share the same PDF.js library
    // instance. Deliver exactly the requested bytes in one callback, using
    // bounded HTTP chunks and a serial queue to avoid concurrent range bursts.
    class ArchiveTransport extends PDFDataRangeTransport {
      #queue = Promise.resolve();
      constructor() { super(size, null, true); }
      requestDataRange(begin, end) {
        this.#queue = this.#queue.then(async () => {
          if (lifetime.signal.aborted) return;
          if (!Number.isSafeInteger(begin) || !Number.isSafeInteger(end) ||
              begin < 0 || end <= begin || end > size) throw new Error("نطاق غير صالح");
          const bytes = new Uint8Array(end - begin);
          for (let position = begin; position < end; position += MAX_CHUNK) {
            const stop = Math.min(end, position + MAX_CHUNK);
            const result = await readRange(position, stop, size);
            bytes.set(result.bytes, position - begin);
          }
          if (!lifetime.signal.aborted) this.onDataRange(begin, bytes);
        }).catch(fail);
      }
      abort() { lifetime.abort(); }
    }
    if (lifetime.signal.aborted) return;
    await app.open({range:new ArchiveTransport(), url:file, disableRange:false,
      disableStream:true, disableAutoFetch:true, rangeChunkSize:MAX_CHUNK});
  }
  let target = document;
  try { target = parent.document; } catch {}
  function configure(event) {
    if (event.detail?.source !== window) return;
    target.removeEventListener("webviewerloaded", configure);
    const options = window.PDFViewerApplicationOptions;
    for(const [key,value] of Object.entries({
      disablePreferences:true,defaultUrl:"",disableAutoFetch:true,disableStream:true,
      disableRange:false,enableScripting:false,enableXfa:false,annotationEditorMode:-1,
      annotationMode:0,enableAutoLinking:false,enableAltTextModelDownload:false,
      enableGuessAltText:false,supportsDownloading:false,supportsPrinting:false,
      enablePermissions:true,scrollModeOnLoad:0,spreadModeOnLoad:0,defaultZoomValue:"page-width",
      disableHistory:true
    }))options.set(key,value);
    void openArchive().catch(fail);
  }
  target.addEventListener("webviewerloaded", configure);
  window.addEventListener("pagehide", () => { lifetime.abort(); target.removeEventListener("webviewerloaded", configure); }, {once:true});
  document.addEventListener("click", event => {
    const element = event.target;
    if (!(element instanceof Element)) return;
    const link = element.closest("a[href]");
    if (link && !link.getAttribute("href")?.startsWith("#")) {
      event.preventDefault();event.stopImmediatePropagation();
    }
    if(element.closest("#openFile,#secondaryOpenFile,#downloadButton,#secondaryDownload,#printButton,#secondaryPrint")) {
      event.preventDefault();event.stopImmediatePropagation();
    }
  }, true);
})();

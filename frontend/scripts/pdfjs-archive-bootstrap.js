/* Runs before the upstream generic viewer initializes. No document scripts or CDN. */
(() => {
  "use strict";
  const query = new URLSearchParams(location.search);
  const file = query.get("file") || "";
  const allowed = /^\/api\/backend\/api\/v1\/files\/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/preview$/i;
  if (!allowed.test(file)) history.replaceState(null, "", location.pathname + "?file=");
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
  }
  target.addEventListener("webviewerloaded", configure);
  window.addEventListener("pagehide", () => target.removeEventListener("webviewerloaded", configure), {once:true});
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

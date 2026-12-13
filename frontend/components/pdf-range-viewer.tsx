"use client";
import {useEffect,useState} from "react";
import type {ReactNode} from "react";
import {Alert,Loading} from "@/components/ui";

export function PdfRangeViewer({url,fallback}:{url:string;fallback:ReactNode}){
  const [mode,setMode]=useState<"range"|"legacy">("range");
  const [ready,setReady]=useState(false);
  const [error,setError]=useState("");
  const [attempt,setAttempt]=useState(0);
  useEffect(()=>{
    if(mode!=="range")return;
    const controller=new AbortController();
    setReady(false);setError("");
    async function probe(){
      const send=()=>fetch(url,{credentials:"same-origin",cache:"no-store",signal:controller.signal,headers:{Range:"bytes=0-0"}});
      try{
        let response=await send();
        if(response.status===401){
          await response.body?.cancel().catch(()=>{});
          const refresh=await fetch("/api/session/refresh",{method:"POST",credentials:"same-origin",signal:controller.signal});
          if(refresh.ok)response=await send();
        }
        const status=response.status;
        const range=response.headers.get("content-range")??"";
        const contentType=response.headers.get("content-type")??"";
        await response.body?.cancel().catch(()=>{});
        if(status===401)throw new Error("انتهت الجلسة؛ يرجى تسجيل الدخول مجددًا");
        if(status===403)throw new Error("لا تملك صلاحية معاينة هذا الملف");
        if(status!==206||!/^bytes 0-0\/[1-9]\d*$/.test(range)||!contentType.startsWith("application/pdf"))
          throw new Error("تعذر فتح المعاينة الجزئية (HTTP "+status+"). جرّب العارض الاحتياطي.");
        if(!controller.signal.aborted)setReady(true);
      }catch(e){if(!controller.signal.aborted)setError(e instanceof Error?e.message:"تعذرت معاينة PDF")}
    }
    void probe();
    return ()=>controller.abort();
  },[url,mode,attempt]);
  return <div className="archive-pdf-range-viewer">
    <div className="archive-pdf-range-tools">
      <span className="hint">{mode==="range"?"معاينة PDF بالقراءة الجزئية":"عارض الصور الاحتياطي (تطبق حدود المعاينة السابقة)"}</span>
      <button type="button" className="btn btn-outline btn-sm" onClick={()=>setMode(v=>v==="range"?"legacy":"range")}>{mode==="range"?"العارض الاحتياطي":"العارض الجديد"}</button>
    </div>
    {mode==="legacy"?fallback:error?<><Alert message={error}/><button type="button" className="btn btn-outline" onClick={()=>setAttempt(v=>v+1)}>إعادة المحاولة</button></>:!ready?<Loading/>:
      <iframe title="معاينة PDF" src={"/pdfjs/web/viewer.html?file="+encodeURIComponent(url)}
        sandbox="allow-scripts allow-same-origin" allowFullScreen referrerPolicy="no-referrer"/>}
  </div>;
}

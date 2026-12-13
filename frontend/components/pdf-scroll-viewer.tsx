"use client";
import {useCallback,useEffect,useLayoutEffect,useRef,useState} from "react";
import type {PointerEvent,FormEvent} from "react";
import {ZoomIn,ZoomOut,RotateCcw} from "lucide-react";
import {Alert,Loading} from "@/components/ui";
import {pageWindow,parsePage,cacheVictims,PDF_MAX_PAGES} from "@/lib/pdf-scroll";

type Props={base:string;request:(url:string,signal:AbortSignal)=>Promise<Response>};

export function PdfScrollViewer({base,request}:Props){
  const [count,setCount]=useState(0);
  const [infoError,setInfoError]=useState("");
  const [infoAttempt,setInfoAttempt]=useState(0);
  const [current,setCurrent]=useState(1);
  const [jump,setJump]=useState("1");
  const [jumpError,setJumpError]=useState("");
  const [zoom,setZoom]=useState(1);
  const [wanted,setWanted]=useState<number[]>([1]);
  const [images,setImages]=useState<Record<number,string>>({});
  const [ratios,setRatios]=useState<Record<number,number>>({});
  const [errors,setErrors]=useState<Record<number,string>>({});
  const [busy,setBusy]=useState<number|null>(null);
  const viewport=useRef<HTMLDivElement>(null);
  const sheets=useRef(new Map<number,HTMLElement>());
  const urls=useRef(new Map<number,string>());
  const controller=useRef<AbortController|null>(null);
  const inFlight=useRef(false);
  const latest=useRef({current:1,pages:[1]});
  const frame=useRef(0);
  const anchor=useRef<{page:number;fraction:number}|null>(null);
  const drag=useRef<{id:number;x:number;y:number;top:number;left:number}|null>(null);

  useEffect(()=>{
    const abort=new AbortController();
    controller.current=abort;
    const cache=urls.current;
    async function inspect(){
      try{
        const response=await request(base+"/info",abort.signal);
        const data=await response.json() as {pageCount:number};
        if(!Number.isInteger(data.pageCount)||data.pageCount<1||data.pageCount>PDF_MAX_PAGES)
          throw new Error("بيانات صفحات PDF غير صالحة");
        if(!abort.signal.aborted)setCount(data.pageCount);
      }catch(e){
        if(!abort.signal.aborted)setInfoError(e instanceof Error?e.message:"تعذرت معاينة PDF");
      }
    }
    void inspect();
    return ()=>{
      abort.abort();
      if(frame.current)cancelAnimationFrame(frame.current);
      frame.current=0;
      for(const url of cache.values())URL.revokeObjectURL(url);
      cache.clear();
      inFlight.current=false;
    };
  },[base,request,infoAttempt]);

  const measure=useCallback(()=>{
    const root=viewport.current;
    if(!root||!count)return;
    const rect=root.getBoundingClientRect();
    const bounds=Array.from(sheets.current,([page,node])=>{
      const r=node.getBoundingClientRect();return {page,top:r.top,bottom:r.bottom};
    });
    const next=pageWindow(bounds,rect.top+root.clientTop,rect.top+root.clientTop+root.clientHeight,count,latest.current.current);
    latest.current=next;
    setCurrent(next.current);
    setWanted(old=>old.length===next.pages.length&&old.every((p,i)=>p===next.pages[i])?old:next.pages);
  },[count]);

  const scheduleMeasure=useCallback(()=>{
    if(frame.current)return;
    frame.current=requestAnimationFrame(()=>{frame.current=0;measure()});
  },[measure]);

  useLayoutEffect(()=>{
    const root=viewport.current;
    if(!root||!count)return;
    if(anchor.current){
      const {page,fraction}=anchor.current;
      const node=sheets.current.get(page);
      if(node){
        root.scrollTop+=node.getBoundingClientRect().top-root.getBoundingClientRect().top+fraction*node.clientHeight;
      }
      anchor.current=null;
    }
    measure();
  },[count,zoom,ratios,measure]);

  useEffect(()=>{
    const root=viewport.current;
    if(!root||!count)return;
    const observer=new ResizeObserver(scheduleMeasure);
    observer.observe(root);
    return ()=>observer.disconnect();
  },[count,scheduleMeasure]);

  useEffect(()=>{setJump(String(current));setJumpError("")},[current]);

  // Exactly one request per viewer at a time: the server has only two render slots
  // and currently stages the original PDF for each page. Don't abort/restart a page
  // on every scroll event; choose the next visible page when the request finishes.
  useEffect(()=>{
    const abort=controller.current;
    if(!count||!abort||abort.signal.aborted||inFlight.current)return;
    const page=wanted.find(p=>!urls.current.has(p)&&!errors[p]);
    if(page===undefined)return;
    inFlight.current=true;
    setBusy(page);
    async function load(p:number,signal:AbortSignal){
      try{
        const response=await request(base+"/pages/"+p,signal);
        const blob=await response.blob();
        if(!blob.type.includes("image/png"))throw new Error("خادم المعاينة لم يُرجع صورة PDF صالحة");
        if(signal.aborted)return;
        const url=URL.createObjectURL(blob);
        const cache=urls.current;
        cache.set(p,url);
        const {pages,current}=latest.current;
        for(const victim of cacheVictims([...cache.keys()],pages,current)){
          const old=cache.get(victim);
          if(old)URL.revokeObjectURL(old);
          cache.delete(victim);
        }
        setImages(Object.fromEntries(cache));
      }catch(e){
        if(!signal.aborted)setErrors(old=>({...old,[p]:e instanceof Error?e.message:"تعذر عرض الصفحة"}));
      }finally{
        if(!signal.aborted){inFlight.current=false;setBusy(null)}
      }
    }
    void load(page,abort.signal);
  },[base,request,count,wanted,errors,images,busy]);

  function retry(page:number){
    const url=urls.current.get(page);
    if(url){URL.revokeObjectURL(url);urls.current.delete(page);setImages(Object.fromEntries(urls.current))}
    setErrors(old=>{const next={...old};delete next[page];return next});
  }

  function goTo(e:FormEvent){
    e.preventDefault();
    const page=parsePage(jump,count);
    if(page===null){setJumpError("أدخل رقم صفحة بين 1 و "+count);return}
    const root=viewport.current,node=sheets.current.get(page);
    if(root&&node){
      root.scrollTop+=node.getBoundingClientRect().top-root.getBoundingClientRect().top;
      measure();
    }
    setJumpError("");
  }

  function changeZoom(value:number){
    const root=viewport.current,node=sheets.current.get(current);
    if(root&&node){
      const fraction=Math.max(0,Math.min(1,(root.getBoundingClientRect().top-node.getBoundingClientRect().top)/Math.max(1,node.clientHeight)));
      anchor.current={page:current,fraction};
    }
    setZoom(value);
  }

  function startDrag(e:PointerEvent<HTMLDivElement>){
    if(e.pointerType!=="mouse"||e.button!==0||!(e.target instanceof Element)||e.target.closest("button,input,a")||!e.target.closest(".archive-pdf-sheet"))return;
    const root=e.currentTarget;
    e.preventDefault();
    root.setPointerCapture(e.pointerId);
    drag.current={id:e.pointerId,x:e.clientX,y:e.clientY,top:root.scrollTop,left:root.scrollLeft};
    root.dataset.dragging="true";
  }
  function moveDrag(e:PointerEvent<HTMLDivElement>){
    const d=drag.current;
    if(!d||d.id!==e.pointerId)return;
    e.currentTarget.scrollTop=d.top+d.y-e.clientY;
    e.currentTarget.scrollLeft=d.left+d.x-e.clientX;
  }
  function endDrag(e:PointerEvent<HTMLDivElement>){
    if(drag.current?.id!==e.pointerId)return;
    drag.current=null;
    delete e.currentTarget.dataset.dragging;
    if(e.currentTarget.hasPointerCapture(e.pointerId))e.currentTarget.releasePointerCapture(e.pointerId);
  }

  if(infoError)return <div className="archive-pdf-pages"><Alert message={infoError}/><button type="button" className="btn btn-outline" onClick={()=>{setInfoError("");setInfoAttempt(n=>n+1)}}>إعادة محاولة المعاينة</button></div>;
  if(!count)return <Loading/>;
  return <div className="archive-pdf-pages">
    <div className="archive-pdf-controls">
      <form onSubmit={goTo}>
        <label htmlFor="archive-pdf-jump">الصفحة</label>
        <input id="archive-pdf-jump" type="text" inputMode="numeric" value={jump} onChange={e=>setJump(e.target.value)} aria-label="رقم الصفحة" />
        <span>من {count}</span>
        <button type="submit">انتقال</button>
      </form>
      <button type="button" disabled={zoom<=.5} onClick={()=>changeZoom(Math.max(.5,zoom-.25))} aria-label="تصغير PDF"><ZoomOut size={16}/></button>
      <span>{Math.round(zoom*100)}%</span>
      <button type="button" disabled={zoom>=3} onClick={()=>changeZoom(Math.min(3,zoom+.25))} aria-label="تكبير PDF"><ZoomIn size={16}/></button>
      <button type="button" disabled={zoom===1} onClick={()=>changeZoom(1)} aria-label="ملاءمة عرض الصفحة"><RotateCcw size={16}/> ملاءمة العرض</button>
      {jumpError&&<span role="alert">{jumpError}</span>}
    </div>
    <div className="archive-pdf-scroll" ref={viewport} tabIndex={0} role="region" aria-label="صفحات PDF، تمرير عمودي"
      onScroll={scheduleMeasure} onPointerDown={startDrag} onPointerMove={moveDrag} onPointerUp={endDrag} onPointerCancel={endDrag} onLostPointerCapture={endDrag}>
      <div className="archive-pdf-stack" style={{width:Math.max(1,zoom)*100+"%"}}>
        {Array.from({length:count},(_,i)=>{
          const page=i+1,src=images[page],error=errors[page];
          return <section key={page} ref={node=>{if(node)sheets.current.set(page,node);else sheets.current.delete(page)}}
            className="archive-pdf-sheet" aria-label={"صفحة "+page} style={{width:Math.min(1,zoom)*100+"%",aspectRatio:String(ratios[page]??(1/1.414))}}>
            {src&&!error?<img src={src} alt={"صفحة "+page+" من "+count} draggable={false}
              onLoad={e=>{const img=e.currentTarget;const ratio=img.naturalWidth/img.naturalHeight;if(Number.isFinite(ratio)&&ratio>0)setRatios(old=>old[page]===ratio?old:{...old,[page]:ratio})}}
              onError={()=>setErrors(old=>({...old,[page]:"تعذر عرض صورة الصفحة"}))}/>:
              <div className="archive-pdf-placeholder">
                <span>صفحة {page}</span>
                {error?<><span role="alert">{error}</span><button type="button" className="btn btn-outline btn-sm" onClick={()=>retry(page)}>إعادة المحاولة</button></>:<span>{busy===page?"جارٍ تحميل الصفحة…":"تُحمّل عند الاقتراب منها"}</span>}
              </div>}
            <span className="archive-pdf-sheet-number" aria-hidden="true">{page}</span>
          </section>;
        })}
      </div>
    </div>
  </div>;
}

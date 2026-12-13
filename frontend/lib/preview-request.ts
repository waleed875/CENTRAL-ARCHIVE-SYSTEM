// Only retry explicit throttling. Never repeat permanent errors or unknown HTTP 500s.
export async function abortableDelay(ms:number,signal:AbortSignal):Promise<void>{
  signal.throwIfAborted();
  await new Promise<void>((resolve,reject)=>{
    function abort(){clearTimeout(timer);signal.removeEventListener("abort",abort);reject(signal.reason)}
    const timer=setTimeout(()=>{signal.removeEventListener("abort",abort);resolve()},ms);
    signal.addEventListener("abort",abort,{once:true});
  });
}

export async function retryPreviewThrottle(request:()=>Promise<Response>,signal:AbortSignal,
  wait:(ms:number,signal:AbortSignal)=>Promise<void>=abortableDelay):Promise<Response>{
  for(let attempt=0;;attempt++){
    signal.throwIfAborted();
    const response=await request();
    if(response.status!==429||attempt>=2)return response;
    const header=response.headers.get("retry-after");
    const seconds=header!==null&&/^\d+$/.test(header)?Number(header):0;
    const ms=Math.min(5000,Math.max(1000*2**attempt,seconds*1000));
    // Release the previous response before retrying.
    await response.body?.cancel().catch(()=>{});
    await wait(ms,signal);
  }
}

export async function previewErrorMessage(response:Response,fallback:string):Promise<string>{
  if(!response.headers.get("content-type")?.includes("application/json"))return fallback;
  try{
    const body=await response.json() as {data?:{code?:unknown;message?:unknown}};
    const data=body?.data;
    // This contract is emitted only by the scoped backend preview advice.
    if(data?.code==="PREVIEW_HTTP_"+response.status && typeof data.message==="string" &&
        data.message.length>0 && data.message.length<=300)return data.message;
  }catch{/* Non-JSON/old backend: use the local safe message. */}
  return fallback;
}

import test from "node:test";
import assert from "node:assert/strict";
import {pageWindow,parsePage,cacheVictims,PDF_CACHE_LIMIT} from "../lib/pdf-scroll.ts";
const bounds=Array.from({length:500},(_,i)=>({page:i+1,top:i*100,bottom:i*100+90}));

test("visible pages have priority over neighbors",()=>{
  assert.deepEqual(pageWindow(bounds,110,260,500),{current:2,pages:[2,3,1]});
});
test("first and last page stay within document bounds",()=>{
  assert.deepEqual(pageWindow(bounds,0,90,500).pages,[1,2]);
  assert.deepEqual(pageWindow(bounds,49900,50000,500).pages,[500,499]);
});
test("jump to a distant page never requests intervening pages",()=>{
  const result=pageWindow(bounds,40000,40090,500);
  assert.equal(result.current,401);
  assert.deepEqual(result.pages,[401,402,400]);
});
test("small landscape pages cannot create an unbounded queue",()=>{
  const result=pageWindow(bounds,0,2000,500);
  assert.equal(result.pages.length,PDF_CACHE_LIMIT);
  assert.equal(new Set(result.pages).size,result.pages.length);
});
test("page input rejects invalid values",()=>{
  for(const value of ["","0","501","1.5","1e2","-1","NaN"])assert.equal(parsePage(value,500),null);
  assert.equal(parsePage(" 500 ",500),500);
});
test("cache removes the farthest unused pages, not the visible pages",()=>{
  const cached=Array.from({length:13},(_,i)=>i+1);
  assert.deepEqual(cacheVictims(cached,[11,12,13],12),[1]);
  assert.deepEqual(cacheVictims([1,2,3],[2],2),[]);
});
test("single page and viewport gaps remain valid",()=>{
  assert.deepEqual(pageWindow([{page:1,top:0,bottom:90}],100,150,1),{current:1,pages:[1]});
});

import {retryPreviewThrottle,previewErrorMessage} from "../lib/preview-request.ts";
test("throttled preview retries twice with bounded backoff",async()=>{
  let calls=0;const delays=[];
  const response=await retryPreviewThrottle(async()=>new Response(null,{status:++calls<3?429:200,headers:{"Retry-After":"1"}}),new AbortController().signal,async ms=>{delays.push(ms)});
  assert.equal(response.status,200);assert.equal(calls,3);assert.deepEqual(delays,[1000,2000]);
});
test("persistent throttling stops after three requests",async()=>{
  let calls=0;
  const response=await retryPreviewThrottle(async()=>{calls++;return new Response(null,{status:429})},new AbortController().signal,async()=>{});
  assert.equal(response.status,429);assert.equal(calls,3);
});
test("permanent errors and HTTP 500 are not retried",async()=>{
  for(const status of [403,413,422,500,502]){
    let calls=0;
    const response=await retryPreviewThrottle(async()=>{calls++;return new Response(null,{status})},new AbortController().signal,async()=>assert.fail("unexpected retry"));
    assert.equal(response.status,status);assert.equal(calls,1);
  }
});
test("cancellation prevents further requests",async()=>{
  const controller=new AbortController();let calls=0;
  await assert.rejects(retryPreviewThrottle(async()=>{calls++;return new Response(null,{status:429})},controller.signal,async()=>controller.abort()));
  assert.equal(calls,1);
});
test("reads only the matching localized preview error contract",async()=>{
  const message="يحتوي PDF على أكثر من 500 صفحة";
  const response=Response.json({data:{code:"PREVIEW_HTTP_422",message}},{status:422});
  assert.equal(await previewErrorMessage(response,"fallback"),message);
  assert.equal(await previewErrorMessage(Response.json({data:{code:"INTERNAL_ERROR",message:"secret"}},{status:500}),"fallback"),"fallback");
  assert.equal(await previewErrorMessage(new Response("<html>error</html>",{status:500}),"fallback"),"fallback");
});

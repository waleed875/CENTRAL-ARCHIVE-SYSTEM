import assert from "node:assert/strict";
import {mkdtemp,open,rm} from "node:fs/promises";
import {createReadStream} from "node:fs";
import {tmpdir} from "node:os";
import {join} from "node:path";

export const largePdfId="12345678-1234-4234-8234-123456789abc";

// Generate an actual, valid sparse PDF with 501 pages and an unreferenced
// large stream. No proprietary file, large Git blob or RAM-sized allocation.
export async function makeLargePdfFixture(){
  const directory=await mkdtemp(join(tmpdir(),"archive-large-pdf-"));
  const file=join(directory,"large.pdf");
  const handle=await open(file,"w");
  let position=0;const offsets=[0];
  async function write(text){
    const b=Buffer.from(text,"ascii");
    await handle.write(b,0,b.length,position);position+=b.length;
  }
  async function object(id,body){
    offsets[id]=position;await write(id+" 0 obj\n"+body+"\nendobj\n");
  }
  try{
    await write("%PDF-1.7\n");
    await object(1,"<< /Type /Catalog /Pages 2 0 R >>");
    const pages=Array.from({length:501},(_,i)=>i+5);
    await object(2,"<< /Type /Pages /Count 501 /Kids ["+pages.map(n=>n+" 0 R").join(" ")+"] >>");
    await object(3,"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
    const text="BT /F1 24 Tf 50 700 Td (Archive large PDF) Tj ET\n";
    await object(4,"<< /Length "+Buffer.byteLength(text)+" >>\nstream\n"+text+"endstream");
    for(const id of pages)await object(id,"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents 4 0 R >>");
    const padding=513*1024*1024;
    offsets[506]=position;await write("506 0 obj\n<< /Length "+padding+" >>\nstream\n");
    position+=padding;
    await write("\nendstream\nendobj\n");
    const xref=position;await write("xref\n0 507\n0000000000 65535 f \n");
    for(let i=1;i<=506;i++)await write(String(offsets[i]).padStart(10,"0")+" 00000 n \n");
    await write("trailer\n<< /Size 507 /Root 1 0 R >>\nstartxref\n"+xref+"\n%%EOF\n");
  }catch(e){await handle.close();await rm(directory,{recursive:true,force:true});throw e}
  await handle.close();
  const size=position;let ranged=0,bytesRead=0,fullRequests=0;
  return {
    size,
    stats:()=>({ranged,bytesRead,fullRequests}),
    serve(req,res){
      const range=req.headers.range;
      if(!range){fullRequests++;res.writeHead(400);res.end("Expected explicit byte range");return;}
      let start=0,end=size-1;
      if(range){
        const m=/^bytes=(\d+)-(\d*)$/.exec(range);
        if(!m){res.writeHead(416,{"Content-Range":"bytes */"+size});res.end();return}
        start=Number(m[1]);end=m[2]?Math.min(Number(m[2]),end):end;
        if(start>end||start<0){res.writeHead(416,{"Content-Range":"bytes */"+size});res.end();return}
        ranged++;
      }
      const headers={"Content-Type":"application/pdf","Accept-Ranges":"bytes","Content-Length":end-start+1,"Cache-Control":"no-store"};
      if(range)headers["Content-Range"]="bytes "+start+"-"+end+"/"+size;
      res.writeHead(range?206:200,headers);
      const stream=createReadStream(file,{start,end});
      stream.on("data",chunk=>{bytesRead+=chunk.length});
      stream.on("error",()=>res.destroy());
      res.on("close",()=>stream.destroy());
      stream.pipe(res);
    },
    dispose:()=>rm(directory,{recursive:true,force:true})
  };
}

export async function checkLargePdfInBrowser(frontend,fixture){
  const {chromium}=await import("playwright");
  const browser=await chromium.launch({headless:true});
  try{
    const context=await browser.newContext();
    const login=await context.request.post(frontend+"/api/session/login",{
      headers:{Origin:frontend},data:{username:"archivist",password:"test-password"}
    });
    assert.equal(login.status(),200);
    const page=await context.newPage();
    page.on("pageerror",err=>console.error("Browser error:",err.stack??err.message));
    page.on("console",msg=>{if(["error","warning"].includes(msg.type()))console.error("Browser "+msg.type()+":",msg.text())});
    page.on("requestfailed",req=>console.error("Request failed:",new URL(req.url()).pathname,req.failure()?.errorText));
    const pdfResponses=[];
    page.on("response",response=>{
      if(new URL(response.url()).pathname.endsWith("/files/"+largePdfId+"/preview")){
        const headers=response.headers();
        const item={status:response.status(),range:response.request().headers().range??null,length:headers["content-length"],acceptRanges:headers["accept-ranges"],encoding:headers["content-encoding"]??"identity"};
        pdfResponses.push(item);console.log("PDF HTTP:",JSON.stringify(item));
      }
    });
    await page.goto(frontend+"/login");
    const url="/api/backend/api/v1/files/"+largePdfId+"/preview";
    await page.evaluate(url=>{
      const frame=document.createElement("iframe");
      frame.title="PDF browser smoke";frame.sandbox="allow-scripts allow-same-origin";
      frame.style.cssText="position:fixed;inset:0;width:100vw;height:100vh;z-index:99999";
      frame.src="/pdfjs/web/viewer.html?file="+encodeURIComponent(url);
      document.body.append(frame);
    },url);
    const frame=page.frameLocator('iframe[title="PDF browser smoke"]');
    await frame.locator('.page[data-page-number="1"] .textLayer').getByText("Archive large PDF",{exact:true}).waitFor({timeout:60000});
    const options=await frame.locator("body").evaluate(()=>({disableRange:window.PDFViewerApplicationOptions.get("disableRange"),disableStream:window.PDFViewerApplicationOptions.get("disableStream"),disableAutoFetch:window.PDFViewerApplicationOptions.get("disableAutoFetch")}));
    assert.deepEqual(options,{disableRange:false,disableStream:true,disableAutoFetch:true});
    assert.ok(pdfResponses.some(r=>r.status===206&&r.range==="bytes=0-0"),"Missing range size probe");
    assert.ok(pdfResponses.every(r=>r.status===206&&r.range&&r.encoding==="identity"),"Unexpected full or encoded PDF response");
    const input=frame.locator("#pageNumber");
    await input.fill("501");await input.press("Enter");
    await frame.locator('.page[data-page-number="501"] .textLayer').getByText("Archive large PDF",{exact:true}).waitFor({timeout:60000});
    const stats=fixture.stats();
    assert.ok(fixture.size>512*1024*1024);
    assert.ok(stats.ranged>1,"PDF.js did not issue data range requests");
    assert.equal(stats.fullRequests,0,"PDF.js attempted a full-file request");
    assert.ok(stats.bytesRead<fixture.size/4,"PDF.js fetched too much of the sparse fixture: "+JSON.stringify(stats));
    console.log("Browser smoke: first and 501st pages rendered; file size="+fixture.size+"; ranges="+stats.ranged+"; streamed bytes="+stats.bytesRead);
  }finally{await browser.close()}
}

import {createHash} from "node:crypto";
import {mkdtemp,readFile,writeFile,rm,mkdir,access,cp} from "node:fs/promises";
import {tmpdir} from "node:os";
import {join,resolve} from "node:path";
import {execFileSync} from "node:child_process";
import {fileURLToPath} from "node:url";
const version="6.5.438";
const digest="55138aa33b5f1f6f68809895338b947f395f344eb6381d424b2420d6daa6a844";
const root=fileURLToPath(new URL("../",import.meta.url));
const output=join(root,"public","pdfjs");
const bootstrap=await readFile(join(root,"scripts","pdfjs-archive-bootstrap.js"),"utf8");
const marker=version+" "+digest+" "+createHash("sha256").update(bootstrap).digest("hex");
try{
  if((await readFile(join(output,".archive-version"),"utf8"))===marker){
    await access(join(output,"web","viewer.html"));
    await access(join(output,"build","pdf.worker.mjs"));
    console.log("Using prepared local PDF.js "+version);process.exit(0);
  }
}catch{}
const work=await mkdtemp(join(tmpdir(),"archive-pdfjs-"));
try{
  let bytes;
  if(process.env.PDFJS_ARCHIVE){
    bytes=await readFile(resolve(process.env.PDFJS_ARCHIVE));
  }else{
    const url="https://github.com/mozilla/pdf.js/releases/download/v"+version+"/pdfjs-"+version+"-legacy-dist.zip";
    const response=await fetch(url,{signal:AbortSignal.timeout(120000)});
    if(!response.ok)throw new Error("PDF.js release download failed: HTTP "+response.status);
    bytes=Buffer.from(await response.arrayBuffer());
  }
  if(createHash("sha256").update(bytes).digest("hex")!==digest)throw new Error("PDF.js archive SHA-256 mismatch");
  const zip=join(work,"release.zip"),extracted=join(work,"viewer");
  await writeFile(zip,bytes);
  execFileSync("unzip",["-q",zip,"-d",extracted],{stdio:"inherit"});
  const htmlPath=join(extracted,"web","viewer.html");
  const html=await readFile(htmlPath,"utf8");
  if(!/<head(?:\s[^>]*)?>/i.test(html))throw new Error("Unexpected PDF.js viewer HTML");
  await access(join(extracted,"build","pdf.worker.mjs"));
  await writeFile(htmlPath,html.replace(/<head(?:\s[^>]*)?>/i,head=>head+'\n<script src="archive-bootstrap.js"></script>'));
  await writeFile(join(extracted,"web","archive-bootstrap.js"),bootstrap);
  await writeFile(join(extracted,".archive-version"),marker);
  await mkdir(join(root,"public"),{recursive:true});
  await rm(output,{recursive:true,force:true});
  await cp(extracted,output,{recursive:true});
  console.log("Prepared verified local PDF.js "+version);
}finally{await rm(work,{recursive:true,force:true})}

import {NextRequest} from "next/server";
import {backendUrl,getAccessToken} from "@/lib/server/auth";
import {isSameOrigin} from "@/lib/server/request-origin";
export const runtime="nodejs";
export const dynamic="force-dynamic";
async function relay(request:NextRequest,ctx:{params:Promise<{path:string[]}>}){
  const {path}=await ctx.params;
  if(path.length<2||path[0]!=="api"||path[1]!=="v1"||path.some(v=>v==="."||v===".."||v.includes("\\")||v.includes("/")))return Response.json({success:false,data:{message:"مسار غير صالح"}},{status:400});
  if(!["GET","POST","PATCH","PUT","DELETE"].includes(request.method))return new Response(null,{status:405});
  if(request.method!=="GET"&&!isSameOrigin(request))return Response.json({success:false,data:{message:"مصدر غير مسموح"}},{status:403});
  const token=await getAccessToken();
  if(!token)return Response.json({success:false,data:{message:"يرجى تسجيل الدخول"}},{status:401});
  const url=backendUrl+"/"+path.map(encodeURIComponent).join("/")+request.nextUrl.search;
  const headers=new Headers();headers.set("Authorization","Bearer "+token);
  for(const key of ["content-type","accept","x-request-id","range"]){const value=request.headers.get(key);if(value)headers.set(key,value)}
  const filePreview=request.method==="GET"&&path.length===5&&path[2]==="files"&&path[4]==="preview";
  // Range offsets refer to the original bytes, not a compressed HTTP representation.
  if(filePreview)headers.set("Accept-Encoding","identity");
  try{
    const upstream=await fetch(url,{method:request.method,headers,body:request.method==="GET"?undefined:request.body,cache:"no-store",redirect:"manual",signal:request.signal,duplex:"half"} as RequestInit&{duplex:string});
    const pass=new Headers();
    for(const key of ["content-type","content-disposition","content-length","content-range","accept-ranges","retry-after","x-request-id","x-content-type-options"]){const value=upstream.headers.get(key);if(value)pass.set(key,value)}
    const pdfResponse=filePreview&&upstream.headers.get("content-type")?.split(";")[0].trim().toLowerCase()==="application/pdf";
    // Next.js compression and intermediate proxies must not transform PDF bodies,
    // otherwise PDF.js loses Content-Length/identity encoding and disables ranges.
    pass.set("Cache-Control",pdfResponse?"no-store, no-transform":"no-store");
    return new Response(upstream.body,{status:upstream.status,headers:pass});
  }catch{return Response.json({success:false,data:{message:"تعذر الاتصال بالخادم الخلفي"}},{status:502})}
}
export {relay as GET,relay as POST,relay as PATCH,relay as PUT,relay as DELETE};

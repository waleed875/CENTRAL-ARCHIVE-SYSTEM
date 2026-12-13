// Keep network and decoded-image memory bounded, even for a 500-page PDF.
export const PDF_MAX_PAGES=500;
export const PDF_CACHE_LIMIT=12;
export type PageBounds={page:number;top:number;bottom:number};

export function pageWindow(bounds:PageBounds[],top:number,bottom:number,count:number,fallback=1){
  const visible=bounds.map(b=>({page:b.page,area:Math.max(0,Math.min(bottom,b.bottom)-Math.max(top,b.top))}))
    .filter(b=>b.area>0).sort((a,b)=>b.area-a.area||a.page-b.page);
  const current=visible[0]?.page??Math.max(1,Math.min(count,fallback));
  const pages=new Set<number>();
  function add(page:number){if(page>=1&&page<=count&&pages.size<PDF_CACHE_LIMIT)pages.add(page)}
  add(current);
  for(const b of visible)add(b.page);
  // Each page requires a complete server-side PDF staging operation. Only prefetch immediate neighbors.
  add(current+1);add(current-1);
  return {current,pages:[...pages]};
}
export function parsePage(value:string,count:number){
  if(!/^\d+$/.test(value.trim()))return null;
  const page=Number(value);
  return Number.isInteger(page)&&page>=1&&page<=count?page:null;
}
export function cacheVictims(cached:number[],wanted:number[],current:number){
  const excess=Math.max(0,cached.length-PDF_CACHE_LIMIT);
  return cached.filter(p=>!wanted.includes(p)).sort((a,b)=>Math.abs(b-current)-Math.abs(a-current)).slice(0,excess);
}

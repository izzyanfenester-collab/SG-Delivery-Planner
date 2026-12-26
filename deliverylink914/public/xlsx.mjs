/* No workbook, raw customer text or images leave this browser until publishing. */
function xml(s){const d=new DOMParser().parseFromString(s,"application/xml");if(d.querySelector("parsererror")) throw Error("Invalid workbook XML");return d;}
const all=(el,name)=>Array.from(el.getElementsByTagNameNS("*",name));
const first=(el,name)=>all(el,name)[0];
const attr=(el,name)=>el&&[...el.attributes].find(a=>a.localName===name)?.value;
export async function workbookCells(file) {
 if(file.size>20*1024*1024)throw Error("Select the saved SG Delivery Excel workbook (up to 20 MB).");
 const a=new Uint8Array(await file.arrayBuffer()),d=new DataView(a.buffer);
 let end=a.length-22;while(end>=Math.max(0,a.length-65557)&&d.getUint32(end,true)!==0x06054b50)end--;
 if(end<0||d.getUint32(end,true)!==0x06054b50)throw Error("Not an XLSX workbook");
 if(d.getUint16(end+4,true)!==0||d.getUint16(end+6,true)!==0)throw Error("Multi-volume ZIP unsupported");
 let pos=d.getUint32(end+16,true),count=d.getUint16(end+10,true);if(count>1000)throw Error("Unexpected workbook content");
 const entries=new Map(),decode=new TextDecoder();
 for(let i=0;i<count;i++){
  if(d.getUint32(pos,true)!==0x02014b50)throw Error("Invalid workbook archive");
  let flag=d.getUint16(pos+8,true),method=d.getUint16(pos+10,true),size=d.getUint32(pos+20,true),uncompressed=d.getUint32(pos+24,true);
  let n=d.getUint16(pos+28,true),extra=d.getUint16(pos+30,true),comment=d.getUint16(pos+32,true),offset=d.getUint32(pos+42,true);
  let name=decode.decode(a.subarray(pos+46,pos+46+n));if(flag&1||entries.has(name)||name.includes(".."))throw Error("Invalid workbook archive");
  entries.set(name,{method,size,uncompressed,offset});pos+=46+n+extra+comment;
 }
 async function part(path){
  const e=entries.get(path);if(!e||e.uncompressed>24*1024*1024||e.size>20*1024*1024)throw Error("Required worksheet missing or too large");
  const p=e.offset;if(d.getUint32(p,true)!==0x04034b50)throw Error("Invalid archive part");
  const s=p+30+d.getUint16(p+26,true)+d.getUint16(p+28,true);if(s+e.size>a.length)throw Error("Truncated workbook");
  const compressed=a.slice(s,s+e.size);let data;
  if(e.method===0)data=compressed;
  else if(e.method===8){
   const reader=new Blob([compressed]).stream().pipeThrough(new DecompressionStream("deflate-raw")).getReader();let len=0;const chunks=[];
   while(true){const {done,value}=await reader.read();if(done)break;len+=value.length;if(len>e.uncompressed||len>24*1024*1024){await reader.cancel();throw Error("Workbook expands beyond limit");}chunks.push(value);}
   data=new Uint8Array(len);let off=0;for(const chunk of chunks){data.set(chunk,off);off+=chunk.length;}
  }else throw Error("Unsupported workbook compression");
  if(data.length!==e.uncompressed)throw Error("Incomplete worksheet");
  return xml(decode.decode(data));
 }
 const workbook=await part("xl/workbook.xml"),rels=await part("xl/_rels/workbook.xml.rels");
 const relationships=new Map(all(rels,"Relationship").filter(r=>attr(r,"TargetMode")!=="External").map(r=>[attr(r,"Id"),attr(r,"Target")]));
 const paths={};
 const pathOf=t=>t?.startsWith("/")?t.slice(1):"xl/"+t;
 for(const s of all(workbook,"sheet")){
  const name=attr(s,"name"),id=attr(s,"id");if(["Batch Input","Batch Data","Map Optimization"].includes(name))paths[name]=pathOf(relationships.get(id));
 }
 let strings=[];
 if(entries.has("xl/sharedStrings.xml"))strings=all(await part("xl/sharedStrings.xml"),"si").map(si=>all(si,"t").map(t=>t.textContent).join(""));
 const cells={};
 for(const name of ["Batch Input","Batch Data","Map Optimization"]){
  if(!paths[name]?.startsWith("xl/worksheets/"))throw Error("Workbook must be SG Delivery AWB V5 or newer");
  const map=Object.create(null);
  for(const c of all(await part(paths[name]),"c")){
   const r=attr(c,"r"),t=attr(c,"t"),v=first(c,"v")?.textContent;
   if(t==="e")map[r]="#ERROR";
   else if(t==="inlineStr")map[r]=all(c,"t").map(x=>x.textContent).join("");
   else if(t==="s")map[r]=strings[Number(v)]??"";
   else if(v!=null)map[r]=v;
  }
  cells[name]=map;
 }
 return cells;
}
function dateFromExcel(v){
 if(/^20\d\d-\d\d-\d\d/.test(v||""))return v.slice(0,10);
 const n=Number(v);if(!Number.isInteger(n)||n<36526||n>73050)throw Error("Set the delivery date in Excel.");
 return new Date(Date.UTC(1899,11,30)+n*86400000).toISOString().slice(0,10);
}
const str=(sheet,k)=>String(sheet[k]??"").trim();
export function extractBatchFromCells(cells,runnerFp){
 const input=cells["Batch Input"],data=cells["Batch Data"],map=cells["Map Optimization"];
 if(!input||!data||!map)throw Error("Required AWB worksheets missing.");
 const count=Number(input.G2),mode=str(map,"A4"),status=str(map,"K4");
 if(!Number.isInteger(count)||count<1||count>50||Number(input.B3)!==count||Number(input.E3)!==0||Number(input.G3)!==count||str(input,"H3")!=="OK")throw Error("Resolve every Batch Input error in Excel, recalculate and save.");
 if(mode!=="Batch Input"||status!=="READY"||Number(map.I4)!==count)throw Error("Select Batch Input in Map Optimization, then recalculate and save the workbook.");
 const deliveryDate=dateFromExcel(input.B2),start=str(map,"C4").toUpperCase(),end=str(map,"F4").toUpperCase().replace(" ","_");
 const byAwb=new Map();
 for(let i=0;i<count;i++){
  const r=i+5,get=col=>str(data,col+r),awb=get("P");
  if(!awb||byAwb.has(awb)||get("U")!=="READY"||get("AP"))throw Error("Batch contains a missing, duplicate or unready AWB.");
  const items=[],n=Number(get("S"));
  if(!Number.isInteger(n)||n<1||n>6)throw Error("Check item lines in Excel.");
  for(let j=0;j<n;j++)items.push({product:get("I"),variant:get(["V","W","X","Y","Z","AA"][j]),qty:Number(get(["AB","AC","AD","AE","AF","AG"][j]))});
  const amt=get("K"),value=Number(amt);
  if(!amt||!Number.isFinite(value)||value<0||Math.abs(value*100-Math.round(value*100))>0.000001)throw Error("Check parcel amount.");
  byAwb.set(awb,{awb,orderId:get("Q"),postal:get("L").padStart(6,"0"),customer:get("E"),address:get("G"),phone:get("N"),payment:get("J").toUpperCase(),amount:value.toFixed(2),seller:get("B"),notes:get("R"),items});
 }
 const orders=[];
 for(let i=0;i<count;i++){
  const r=10+i,awb=str(map,"I"+r),postal=str(map,"G"+r).padStart(6,"0");
  const parcel=byAwb.get(awb);
  if(Number(map["F"+r])!==i+1||!parcel||parcel.postal!==postal)throw Error("Optimized stop IDs do not match Batch Input. Recalculate and save.");
  orders.push(parcel);byAwb.delete(awb);
 }
 if(byAwb.size)throw Error("Optimized route omitted parcels.");
 return {schema:1,runnerFp,deliveryDate,start,end,orders};
}

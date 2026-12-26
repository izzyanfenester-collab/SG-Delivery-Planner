// SG Delivery Link #915 TESTING, seller activation revision. No public credentials. No secrets in this file.
const STATIC_ASSETS = {"/":{"body":"<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"referrer\" content=\"no-referrer\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'\"><title>SG Delivery Link TESTING</title><link rel=\"stylesheet\" href=\"/style.css\"></head><body>\n<main><header><div class=\"badge\">PRIVATE TESTING · SYNTHETIC ORDERS ONLY</div><h1>SG Delivery <span>Delivery Link</span></h1><p>Excel AWB → one secure batch link → runner app</p></header>\n<section><h2>1. Prepare your Excel</h2><p>Paste your WhatsApp orders into Batch Input, fix all errors, select <strong>Batch Input</strong> in Map Optimization, recalculate and save. Do not use actual customer details during testing.</p>\n<label>Saved AWB workbook<input type=\"file\" id=\"file\" accept=\".xlsx\"></label><label>Assigned testing runner Device ID<input type=\"text\" id=\"runner\" spellcheck=\"false\" autocomplete=\"off\" placeholder=\"64-character Device ID\"></label><button id=\"review\">Review batch</button><p id=\"status\" role=\"status\"></p></section>\n<section id=\"preview\" hidden><h2>2. Verify batch</h2><div id=\"summary\"></div><table><thead><tr><th>Stop</th><th>AWB</th><th>Postal</th><th>Payment</th></tr></thead><tbody id=\"orders\"></tbody></table>\n<label>Testing publisher access token<input id=\"token\" type=\"password\" autocomplete=\"off\"></label><button id=\"generate\">Generate Delivery Link</button></section>\n<section id=\"result\" hidden><h2>3. Share with assigned runner</h2><input id=\"link\" readonly><button id=\"copy\">Copy link</button><p id=\"expires\"></p><p>Only the assigned, authorized runner can load this batch. Link expires after 48 hours.</p></section>\n</main><script type=\"module\" src=\"/seller.mjs\"></script></body></html>\n","type":"text/html; charset=utf-8"},"/seller.mjs":{"body":"import {workbookCells,extractBatchFromCells} from \"./xlsx.mjs\";\nimport {validateBatch} from \"./contract.mjs\";\nconst $=id=>document.getElementById(id);\nlet batch=null;const status=s=>{$(\"status\").textContent=s};\nfunction clear(){batch=null;$(\"preview\").hidden=true;$(\"result\").hidden=true;$(\"link\").value=\"\";$(\"orders\").replaceChildren();}\nfor(const id of [\"file\",\"runner\"])$(id).addEventListener(\"change\",clear);\n$(\"review\").addEventListener(\"click\",async()=>{\n clear();$(\"review\").disabled=true;\n try{\n  if(!$(\"file\").files.length)throw Error(\"Choose the saved Excel workbook.\");\n  const runner=$(\"runner\").value.trim().toLowerCase();\n  batch=validateBatch(extractBatchFromCells(await workbookCells($(\"file\").files[0]),runner));\n  $(\"summary\").textContent=batch.orders.length+\" parcels | \"+batch.deliveryDate+\" | \"+batch.start+\" to \"+batch.end;\n  for(const [i,o] of batch.orders.entries()){const tr=document.createElement(\"tr\");for(const value of [i+1,o.awb,o.postal,o.payment]){const td=document.createElement(\"td\");td.textContent=value;tr.append(td)}$(\"orders\").append(tr)}\n  $(\"preview\").hidden=false;status(\"All batch checks passed. Review before publishing.\");\n }catch(e){status(e.message);batch=null}finally{$(\"review\").disabled=false}\n});\n$(\"generate\").addEventListener(\"click\",async()=>{\n if(!batch)return;\n $(\"generate\").disabled=true;$(\"result\").hidden=true;\n try{\n  const token=$(\"token\").value.trim();if(!token)throw Error(\"Enter your publisher access token.\");\n  const response=await fetch(\"/v1/batches\",{method:\"POST\",headers:{\"Authorization\":\"Bearer \"+token,\"Content-Type\":\"application/json\"},body:JSON.stringify(batch),cache:\"no-store\",redirect:\"error\"});\n  const result=await response.json();\n  if(!response.ok)throw Error(result.error||\"Unable to publish\");\n  $(\"link\").value=result.link;$(\"expires\").textContent=\"Valid until \"+new Date(result.expires).toLocaleString(\"en-SG\",{timeZone:\"Asia/Singapore\"})+\" SGT.\";\n  $(\"result\").hidden=false;status(\"Batch link created.\");\n }catch(e){status(e.message)}finally{$(\"generate\").disabled=false;$(\"token\").value=\"\"}\n});\n$(\"copy\").addEventListener(\"click\",async()=>{try{await navigator.clipboard.writeText($(\"link\").value);$(\"copy\").textContent=\"Copied\"}catch{$(\"link\").select();status(\"Select and copy the link.\")}});\n","type":"text/javascript; charset=utf-8"},"/xlsx.mjs":{"body":"/* No workbook, raw customer text or images leave this browser until publishing. */\nfunction xml(s){const d=new DOMParser().parseFromString(s,\"application/xml\");if(d.querySelector(\"parsererror\")) throw Error(\"Invalid workbook XML\");return d;}\nconst all=(el,name)=>Array.from(el.getElementsByTagNameNS(\"*\",name));\nconst first=(el,name)=>all(el,name)[0];\nconst attr=(el,name)=>el&&[...el.attributes].find(a=>a.localName===name)?.value;\nexport async function workbookCells(file) {\n if(file.size>20*1024*1024)throw Error(\"Select the saved SG Delivery Excel workbook (up to 20 MB).\");\n const a=new Uint8Array(await file.arrayBuffer()),d=new DataView(a.buffer);\n let end=a.length-22;while(end>=Math.max(0,a.length-65557)&&d.getUint32(end,true)!==0x06054b50)end--;\n if(end<0||d.getUint32(end,true)!==0x06054b50)throw Error(\"Not an XLSX workbook\");\n if(d.getUint16(end+4,true)!==0||d.getUint16(end+6,true)!==0)throw Error(\"Multi-volume ZIP unsupported\");\n let pos=d.getUint32(end+16,true),count=d.getUint16(end+10,true);if(count>1000)throw Error(\"Unexpected workbook content\");\n const entries=new Map(),decode=new TextDecoder();\n for(let i=0;i<count;i++){\n  if(d.getUint32(pos,true)!==0x02014b50)throw Error(\"Invalid workbook archive\");\n  let flag=d.getUint16(pos+8,true),method=d.getUint16(pos+10,true),size=d.getUint32(pos+20,true),uncompressed=d.getUint32(pos+24,true);\n  let n=d.getUint16(pos+28,true),extra=d.getUint16(pos+30,true),comment=d.getUint16(pos+32,true),offset=d.getUint32(pos+42,true);\n  let name=decode.decode(a.subarray(pos+46,pos+46+n));if(flag&1||entries.has(name)||name.includes(\"..\"))throw Error(\"Invalid workbook archive\");\n  entries.set(name,{method,size,uncompressed,offset});pos+=46+n+extra+comment;\n }\n async function part(path){\n  const e=entries.get(path);if(!e||e.uncompressed>24*1024*1024||e.size>20*1024*1024)throw Error(\"Required worksheet missing or too large\");\n  const p=e.offset;if(d.getUint32(p,true)!==0x04034b50)throw Error(\"Invalid archive part\");\n  const s=p+30+d.getUint16(p+26,true)+d.getUint16(p+28,true);if(s+e.size>a.length)throw Error(\"Truncated workbook\");\n  const compressed=a.slice(s,s+e.size);let data;\n  if(e.method===0)data=compressed;\n  else if(e.method===8){\n   const reader=new Blob([compressed]).stream().pipeThrough(new DecompressionStream(\"deflate-raw\")).getReader();let len=0;const chunks=[];\n   while(true){const {done,value}=await reader.read();if(done)break;len+=value.length;if(len>e.uncompressed||len>24*1024*1024){await reader.cancel();throw Error(\"Workbook expands beyond limit\");}chunks.push(value);}\n   data=new Uint8Array(len);let off=0;for(const chunk of chunks){data.set(chunk,off);off+=chunk.length;}\n  }else throw Error(\"Unsupported workbook compression\");\n  if(data.length!==e.uncompressed)throw Error(\"Incomplete worksheet\");\n  return xml(decode.decode(data));\n }\n const workbook=await part(\"xl/workbook.xml\"),rels=await part(\"xl/_rels/workbook.xml.rels\");\n const relationships=new Map(all(rels,\"Relationship\").filter(r=>attr(r,\"TargetMode\")!==\"External\").map(r=>[attr(r,\"Id\"),attr(r,\"Target\")]));\n const paths={};\n const pathOf=t=>t?.startsWith(\"/\")?t.slice(1):\"xl/\"+t;\n for(const s of all(workbook,\"sheet\")){\n  const name=attr(s,\"name\"),id=attr(s,\"id\");if([\"Batch Input\",\"Batch Data\",\"Map Optimization\"].includes(name))paths[name]=pathOf(relationships.get(id));\n }\n let strings=[];\n if(entries.has(\"xl/sharedStrings.xml\"))strings=all(await part(\"xl/sharedStrings.xml\"),\"si\").map(si=>all(si,\"t\").map(t=>t.textContent).join(\"\"));\n const cells={};\n for(const name of [\"Batch Input\",\"Batch Data\",\"Map Optimization\"]){\n  if(!paths[name]?.startsWith(\"xl/worksheets/\"))throw Error(\"Workbook must be SG Delivery AWB V5 or newer\");\n  const map=Object.create(null);\n  for(const c of all(await part(paths[name]),\"c\")){\n   const r=attr(c,\"r\"),t=attr(c,\"t\"),v=first(c,\"v\")?.textContent;\n   if(t===\"e\")map[r]=\"#ERROR\";\n   else if(t===\"inlineStr\")map[r]=all(c,\"t\").map(x=>x.textContent).join(\"\");\n   else if(t===\"s\")map[r]=strings[Number(v)]??\"\";\n   else if(v!=null)map[r]=v;\n  }\n  cells[name]=map;\n }\n return cells;\n}\nfunction dateFromExcel(v){\n if(/^20\\d\\d-\\d\\d-\\d\\d/.test(v||\"\"))return v.slice(0,10);\n const n=Number(v);if(!Number.isInteger(n)||n<36526||n>73050)throw Error(\"Set the delivery date in Excel.\");\n return new Date(Date.UTC(1899,11,30)+n*86400000).toISOString().slice(0,10);\n}\nconst str=(sheet,k)=>String(sheet[k]??\"\").trim();\nexport function extractBatchFromCells(cells,runnerFp){\n const input=cells[\"Batch Input\"],data=cells[\"Batch Data\"],map=cells[\"Map Optimization\"];\n if(!input||!data||!map)throw Error(\"Required AWB worksheets missing.\");\n const count=Number(input.G2),mode=str(map,\"A4\"),status=str(map,\"K4\");\n if(!Number.isInteger(count)||count<1||count>50||Number(input.B3)!==count||Number(input.E3)!==0||Number(input.G3)!==count||str(input,\"H3\")!==\"OK\")throw Error(\"Resolve every Batch Input error in Excel, recalculate and save.\");\n if(mode!==\"Batch Input\"||status!==\"READY\"||Number(map.I4)!==count)throw Error(\"Select Batch Input in Map Optimization, then recalculate and save the workbook.\");\n const deliveryDate=dateFromExcel(input.B2),start=str(map,\"C4\").toUpperCase(),end=str(map,\"F4\").toUpperCase().replace(\" \",\"_\");\n const byAwb=new Map();\n for(let i=0;i<count;i++){\n  const r=i+5,get=col=>str(data,col+r),awb=get(\"P\");\n  if(!awb||byAwb.has(awb)||get(\"U\")!==\"READY\"||get(\"AP\"))throw Error(\"Batch contains a missing, duplicate or unready AWB.\");\n  const items=[],n=Number(get(\"S\"));\n  if(!Number.isInteger(n)||n<1||n>6)throw Error(\"Check item lines in Excel.\");\n  for(let j=0;j<n;j++)items.push({product:get(\"I\"),variant:get([\"V\",\"W\",\"X\",\"Y\",\"Z\",\"AA\"][j]),qty:Number(get([\"AB\",\"AC\",\"AD\",\"AE\",\"AF\",\"AG\"][j]))});\n  const amt=get(\"K\"),value=Number(amt);\n  if(!amt||!Number.isFinite(value)||value<0||Math.abs(value*100-Math.round(value*100))>0.000001)throw Error(\"Check parcel amount.\");\n  byAwb.set(awb,{awb,orderId:get(\"Q\"),postal:get(\"L\").padStart(6,\"0\"),customer:get(\"E\"),address:get(\"G\"),phone:get(\"N\"),payment:get(\"J\").toUpperCase(),amount:value.toFixed(2),seller:get(\"B\"),notes:get(\"R\"),items});\n }\n const orders=[];\n for(let i=0;i<count;i++){\n  const r=10+i,awb=str(map,\"I\"+r),postal=str(map,\"G\"+r).padStart(6,\"0\");\n  const parcel=byAwb.get(awb);\n  if(Number(map[\"F\"+r])!==i+1||!parcel||parcel.postal!==postal)throw Error(\"Optimized stop IDs do not match Batch Input. Recalculate and save.\");\n  orders.push(parcel);byAwb.delete(awb);\n }\n if(byAwb.size)throw Error(\"Optimized route omitted parcels.\");\n return {schema:1,runnerFp,deliveryDate,start,end,orders};\n}\n","type":"text/javascript; charset=utf-8"},"/contract.mjs":{"body":"export const SCHEMA = 1;\nexport const MAX_BODY = 160000;\nconst text = (value,max,required=true) => {\n if (typeof value !== \"string\" || value.length > max || (required && !value.trim()) || /[\\u0000-\\u0008\\u000b\\u000c\\u000e-\\u001f]/.test(value)) throw new Error(\"Invalid text field\");\n return value.trim();\n};\nexport function validateBatch(payload) {\n if (!payload || payload.schema !== SCHEMA || !/^[0-9a-f]{64}$/.test(payload.runnerFp||\"\")) throw Error(\"Invalid batch or runner\");\n const deliveryDate=text(payload.deliveryDate,10);\n if (!/^20\\d\\d-\\d\\d-\\d\\d$/.test(deliveryDate) || new Date(deliveryDate+\"T00:00:00Z\").toISOString().slice(0,10)!==deliveryDate) throw Error(\"Invalid delivery date\");\n if (![\"WOODLANDS\",\"TUAS\"].includes(payload.start) || ![\"WOODLANDS\",\"TUAS\",\"LAST_DELIVERY\"].includes(payload.end)) throw Error(\"Invalid checkpoints\");\n if (!Array.isArray(payload.orders)|| payload.orders.length<1 || payload.orders.length>50) throw Error(\"Select 1–50 parcels\");\n const used=new Set();\n const orders=payload.orders.map((o,i)=>{\n   const awb=text(o.awb,10), orderId=text(o.orderId,40);\n   const d=deliveryDate.slice(2).replaceAll(\"-\",\"\");\n   if (!new RegExp(\"^S\"+d+\"[0-9]{3}$\").test(awb)||awb.endsWith(\"000\")||used.has(awb)) throw Error(\"Invalid or duplicate AWB\");\n   used.add(awb);\n   const postal=text(o.postal,6), address=text(o.address,500), phone=text(o.phone,20).replace(/[\\s()-]/g,\"\");\n   if (!/^\\d{6}$/.test(postal) || !new RegExp(\"(^|\\\\D)\"+postal+\"(?!\\\\d)\").test(address)||!/^[+]65[89]\\d{7}$/.test(phone)) throw Error(\"Check postal/address/phone at stop \"+(i+1));\n   if (![\"COD\",\"PAYNOW\",\"PAYLATER\"].includes(o.payment)) throw Error(\"Check payment at stop \"+(i+1));\n   const amount=text(o.amount,12);\n   if(!/^\\d{1,7}\\.\\d{2}$/.test(amount)) throw Error(\"Check amount\");\n   if(!Array.isArray(o.items)||o.items.length<1||o.items.length>6) throw Error(\"Check item lines\");\n   const items=o.items.map(it=>{\n    if(!Number.isInteger(it.qty)||it.qty<1||it.qty>999) throw Error(\"Check quantity\");\n    return {product:text(it.product,200),variant:text(it.variant,200,false),qty:it.qty};\n   });\n   return {awb,orderId,postal,address,phone,customer:text(o.customer,120),payment:o.payment,amount,seller:text(o.seller,120),notes:text(o.notes??\"\",500,false),items};\n });\n return {schema:SCHEMA,runnerFp:payload.runnerFp,deliveryDate,start:payload.start,end:payload.end,orders};\n}\n","type":"text/javascript; charset=utf-8"},"/style.css":{"body":":root{font-family:system-ui,Arial,sans-serif;color:#e8effa;background:#081b33;color-scheme:dark}\nmain{width:min(760px,92vw);margin:30px auto}header{padding:18px 0;border-bottom:1px solid #324359}h1{margin:12px 0 4px;font-size:clamp(24px,5vw,38px)}h1 span{color:#e4bc69}.badge{font-size:11px;font-weight:700;letter-spacing:.07em;color:#f2c778}p{color:#c7d6e9;line-height:1.6}section{background:#102b45;border:1px solid #314b63;border-radius:16px;margin:16px 0;padding:20px}h2{margin:0 0 8px;font-size:19px}label{display:block;margin-top:16px;font-weight:600}input{display:block;width:100%;box-sizing:border-box;margin-top:7px;border-radius:10px;border:1px solid #4c6680;background:#0a2035;padding:12px;color:#fff}button{display:block;background:#e4bc69;color:#122337;font-weight:700;padding:12px 18px;margin-top:18px;border:0;border-radius:10px;min-height:44px;cursor:pointer}button:disabled{opacity:.5;cursor:wait}table{width:100%;border-collapse:collapse;margin-top:12px;font-size:13px}td,th{padding:7px;text-align:left;border-bottom:1px solid #314b63}th{color:#e4bc69}#status{white-space:pre-wrap}#summary{color:#f2d59c}\n","type":"text/css; charset=utf-8"}};
function serveAsset(path){const asset=STATIC_ASSETS[path];return new Response(asset.body,{headers:{"Content-Type":asset.type,"Cache-Control":"no-store","X-Content-Type-Options":"nosniff","X-Frame-Options":"DENY","Referrer-Policy":"no-referrer","Strict-Transport-Security":"max-age=31536000","Content-Security-Policy":"default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"}});}
export const SCHEMA = 1;
export const MAX_BODY = 160000;
const text = (value,max,required=true) => {
 if (typeof value !== "string" || value.length > max || (required && !value.trim()) || /[\u0000-\u0008\u000b\u000c\u000e-\u001f]/.test(value)) throw new Error("Invalid text field");
 return value.trim();
};
export function validateBatch(payload, allowAuto = false) {
 if (!payload || payload.schema !== SCHEMA || !(/^[0-9a-f]{64}$/.test(payload.runnerFp||"") || (allowAuto && payload.runnerFp==="AUTO"))) throw Error("Invalid batch or runner");
 const deliveryDate=text(payload.deliveryDate,10);
 if (!/^20\d\d-\d\d-\d\d$/.test(deliveryDate) || new Date(deliveryDate+"T00:00:00Z").toISOString().slice(0,10)!==deliveryDate) throw Error("Invalid delivery date");
 if (!["WOODLANDS","TUAS"].includes(payload.start) || !["WOODLANDS","TUAS","LAST_DELIVERY"].includes(payload.end)) throw Error("Invalid checkpoints");
 if (!Array.isArray(payload.orders)|| payload.orders.length<1 || payload.orders.length>50) throw Error("Select 1–50 parcels");
 const used=new Set();
 const orders=payload.orders.map((o,i)=>{
   const awb=text(o.awb,10), orderId=text(o.orderId,40);
   const d=deliveryDate.slice(2).replaceAll("-","");
   if (!new RegExp("^S"+d+"[0-9]{3}$").test(awb)||awb.endsWith("000")||used.has(awb)) throw Error("Invalid or duplicate AWB");
   used.add(awb);
   const postal=text(o.postal,6), address=text(o.address,500), phone=text(o.phone,20).replace(/[\s()-]/g,"");
   if (!/^\d{6}$/.test(postal) || !new RegExp("(^|\\D)"+postal+"(?!\\d)").test(address)||!/^[+]65[89]\d{7}$/.test(phone)) throw Error("Check postal/address/phone at stop "+(i+1));
   if (!["COD","PAYNOW","PAYLATER"].includes(o.payment)) throw Error("Check payment at stop "+(i+1));
   const amount=text(o.amount,12);
   if(!/^\d{1,7}\.\d{2}$/.test(amount)) throw Error("Check amount");
   if(!Array.isArray(o.items)||o.items.length<1||o.items.length>6) throw Error("Check item lines");
   const items=o.items.map(it=>{
    if(!Number.isInteger(it.qty)||it.qty<1||it.qty>999) throw Error("Check quantity");
    return {product:text(it.product,200),variant:text(it.variant,200,false),qty:it.qty};
   });
   return {awb,orderId,postal,address,phone,customer:text(o.customer,120),payment:o.payment,amount,seller:text(o.seller,120),notes:text(o.notes??"",500,false),items};
 });
 return {schema:SCHEMA,runnerFp:payload.runnerFp,deliveryDate,start:payload.start,end:payload.end,orders};
}

const encoder=new TextEncoder(); const decoder=new TextDecoder();
const encode=bytes=>btoa(String.fromCharCode(...bytes)).replaceAll("+","-").replaceAll("/","_").replaceAll("=","");
const decode=s=>Uint8Array.from(atob(s.replaceAll("-","+").replaceAll("_","/").padEnd(Math.ceil(s.length/4)*4,"=")),c=>c.charCodeAt(0));
const sha=async s=>Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",typeof s==="string"?encoder.encode(s):s)),b=>b.toString(16).padStart(2,"0")).join("");
const json=(x,status=200)=>new Response(JSON.stringify(x),{status,headers:{"Content-Type":"application/json","Cache-Control":"no-store","X-Content-Type-Options":"nosniff","Referrer-Policy":"no-referrer","X-Frame-Options":"DENY","Strict-Transport-Security":"max-age=31536000"}});
const reject=(status,error)=>json({error},status);
const allowed=(fp,env)=>(env.ALLOWED_TEST_RUNNERS||"").split(",").map(x=>x.trim()).includes(fp);
const validOrigin=env=>/^https:\/\/sg-delivery-link-testing\.[a-z0-9-]+\.workers\.dev$/.test(env.PUBLIC_ORIGIN||"");
const ttl=48*3600*1000;
const constantEqual=(a,b)=>{if(a.length!==b.length)return false;let d=0;for(let i=0;i<a.length;i++)d|=a.charCodeAt(i)^b.charCodeAt(i);return d===0;};
async function adminPublisher(req,env){
 const token=req.headers.get("Authorization")||"";
 return !!env.PUBLISH_TOKEN && env.PUBLISH_TOKEN.length>=32 && token.length<512 && constantEqual(await sha(token),await sha("Bearer "+env.PUBLISH_TOKEN));
}
async function sellerPublisher(req,env){
 const header=req.headers.get("Authorization")||"";
 const match=/^Bearer ([0-9a-f]{64})$/.exec(header);
 if(!match)return false;
 try {const row=await env.DB.prepare("SELECT revoked FROM seller_credentials WHERE token_hash=?").bind(await sha(match[1])).first();return !!row&&row.revoked===0;}
 catch{return false;}
}
const randomHex=n=>Array.from(crypto.getRandomValues(new Uint8Array(n)),b=>b.toString(16).padStart(2,"0")).join("");
function derToRaw(der) {
 // Java's SHA256withECDSA uses an ASN.1 DER SEQUENCE of two positive integers.
 if(der.length<8||der.length>72||der[0]!==0x30||der[1]!==der.length-2)throw Error("Bad proof");
 let i=2;const out=new Uint8Array(64);
 for(let j=0;j<2;j++){
   if(der[i++]!==2)throw Error("Bad proof");
   let n=der[i++];if(n<1||n>33||i+n>der.length)throw Error("Bad proof");
   if(der[i]&128)throw Error("Bad proof");
   if(n>1&&der[i]===0){if(!(der[i+1]&128))throw Error("Bad proof");i++;n--;}
   if(n>32)throw Error("Bad proof");
   out.set(der.slice(i,i+n),j*32+32-n);i+=n;
 }
 if(i!==der.length)throw Error("Bad proof");return out;
}
async function authenticate(req,env,now){
 const pub=req.headers.get("X-Device")||"",nonce=req.headers.get("X-Nonce")||"",time=req.headers.get("X-Time")||"",proof=req.headers.get("X-Proof")||"";
 if(!/^[A-Za-z0-9_-]{80,160}$/.test(pub)||!/^[0-9a-f]{32}$/.test(nonce)||!/^\d{13}$/.test(time)||!/^[A-Za-z0-9_-]{10,120}$/.test(proof)||Math.abs(now-Number(time))>120000)return null;
 try{
   const bytes=decode(pub),fp=await sha(bytes);
   if(!allowed(fp,env))return null;
   const key=await crypto.subtle.importKey("spki",bytes,{name:"ECDSA",namedCurve:"P-256"},false,["verify"]);
   const msg="GET\n"+new URL(req.url).pathname+"\n"+time+"\n"+nonce;
   if(!await crypto.subtle.verify({name:"ECDSA",hash:"SHA-256"},key,derToRaw(decode(proof)),encoder.encode(msg)))return null;
   const result=await env.DB.prepare("INSERT OR IGNORE INTO nonces(key,expires) VALUES(?,?)").bind(fp+":"+nonce,now+240000).run();
   if(result.meta.changes!==1)return null;
   return fp;
 } catch{return null;}
}
async function readBody(req) {
 const reader=req.body?.getReader();if(!reader)throw Error("Missing data");
 let size=0, chunks=[];while(true){const {done,value}=await reader.read();if(done)break;size+=value.length;if(size>MAX_BODY){await reader.cancel();throw Error("Batch too large");}chunks.push(value);}
 let a=new Uint8Array(size),i=0;for(const chunk of chunks){a.set(chunk,i);i+=chunk.length;}return JSON.parse(decoder.decode(a));
}
async function cryptoKey(env){
 if(!/^[A-Za-z0-9_-]{43}$/.test(env.DATA_KEY||""))throw Error("Missing data key");
 return crypto.subtle.importKey("raw",decode(env.DATA_KEY),"AES-GCM",false,["encrypt","decrypt"]);
}
async function cleanup(env,now){
 await env.DB.batch([
 env.DB.prepare("DELETE FROM batches WHERE expires <= ?").bind(now),
 env.DB.prepare("DELETE FROM awb_reservations WHERE expires <= ?").bind(now),
 env.DB.prepare("DELETE FROM nonces WHERE expires <= ?").bind(now)]);
 // Existing V1 deployments continue working even before seller onboarding is initialized.
 try { await env.DB.prepare("DELETE FROM seller_invites WHERE expires <= ?").bind(now).run(); } catch {}
}
async function ensureSellerSchema(env){
 await env.DB.batch([
  env.DB.prepare("CREATE TABLE IF NOT EXISTS seller_invites (code_hash TEXT PRIMARY KEY,seller_id TEXT NOT NULL,label TEXT NOT NULL,expires INTEGER NOT NULL,redeemed INTEGER NOT NULL DEFAULT 0)").bind(),
  env.DB.prepare("CREATE INDEX IF NOT EXISTS seller_invite_expiry ON seller_invites(expires)").bind(),
  env.DB.prepare("CREATE TABLE IF NOT EXISTS seller_credentials (token_hash TEXT PRIMARY KEY,seller_id TEXT NOT NULL UNIQUE,label TEXT NOT NULL,created INTEGER NOT NULL,revoked INTEGER NOT NULL DEFAULT 0)").bind()
 ]);
}
export default {
 async fetch(req,env){
  const url=new URL(req.url),now=Date.now(),path=url.pathname;
  if(path==="/health"&&req.method==="GET")return json({status:"ok",service:"SG Delivery Link TESTING"});
  if(!validOrigin(env)||url.origin!==env.PUBLIC_ORIGIN) return reject(503,"Testing service not configured");
  // Android App Links associates only the exact trusted testing signing certificate.
  if(path==="/.well-known/assetlinks.json"&&req.method==="GET"){
   const cert=String(env.APP_LINK_SHA256||"").toUpperCase();
   if(!/^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(cert))return reject(404,"App link verification not configured");
   return json([{relation:["delegate_permission/common.handle_all_urls"],target:{
    namespace:"android_app",package_name:"com.izzyan.sgdeliveryplanner.testing.b914",sha256_cert_fingerprints:[cert]}}]);
  }
  // Never reveal delivery data on browser link previews.
  if(/^\/d\/[A-Za-z0-9_-]{43}$/.test(path)&&req.method==="GET")
    return new Response("SG Delivery TESTING. Open this link with the SG Delivery app. If your phone opens a browser, copy the link into Import Delivery Link.",{headers:{"Content-Type":"text/plain;charset=utf-8","Cache-Control":"no-store","Referrer-Policy":"no-referrer","X-Content-Type-Options":"nosniff","X-Frame-Options":"DENY"}});
  // Only the testing administrator can approve a one-time seller enrollment.
  if(path==="/v2/sellers/invite"&&req.method==="POST"){
   if(!await adminPublisher(req,env))return reject(403,"Administrator authorization required");
   try{
    const body=await readBody(req);
    if(typeof body?.label!=="string"||!body.label.trim()||body.label.length>80||/[\u0000-\u001f]/.test(body.label))return reject(400,"Enter a seller name");
    await ensureSellerSchema(env);
    const code=encode(crypto.getRandomValues(new Uint8Array(16))),sellerId=randomHex(16),expires=now+15*60*1000;
    await env.DB.prepare("INSERT INTO seller_invites(code_hash,seller_id,label,expires,redeemed) VALUES(?,?,?,?,0)").bind(await sha(code),sellerId,body.label.trim(),expires).run();
    return json({activationCode:code,sellerId,expires},201);
   }catch{return reject(503,"Unable to create seller activation");}
  }
  // Excel activates once. The credential is returned directly to the signed-in
  // Windows user and stored in Credential Manager; it is never shown in a cell.
  if(path==="/v2/sellers/activate"&&req.method==="POST"){
   let code;try{code=(await readBody(req)).activationCode;}catch{return reject(400,"Invalid activation code");}
   if(typeof code!=="string"||!/^[A-Za-z0-9_-]{22}$/.test(code))return reject(400,"Invalid activation code");
   try{
    const hash=await sha(code),invite=await env.DB.prepare("SELECT seller_id,label,expires,redeemed FROM seller_invites WHERE code_hash=?").bind(hash).first();
    if(!invite||invite.redeemed!==0||invite.expires<=now)return reject(404,"Activation code invalid or expired");
    const credential=randomHex(32),tokenHash=await sha(credential);
    const result=await env.DB.batch([
     env.DB.prepare("INSERT INTO seller_credentials(token_hash,seller_id,label,created,revoked) SELECT ?,seller_id,label,?,0 FROM seller_invites WHERE code_hash=? AND redeemed=0 AND expires>?").bind(tokenHash,now,hash,now),
     env.DB.prepare("UPDATE seller_invites SET redeemed=? WHERE code_hash=? AND redeemed=0 AND expires>?").bind(now,hash,now)
    ]);
    if(result[0].meta.changes!==1||result[1].meta.changes!==1)return reject(404,"Activation code invalid or expired");
    return json({credential,sellerId:invite.seller_id},201);
   }catch{return reject(503,"Unable to activate seller");}
  }
  if(path==="/v2/sellers/revoke"&&req.method==="POST"){
   if(!await adminPublisher(req,env))return reject(403,"Administrator authorization required");
   try{
    const id=(await readBody(req)).sellerId;
    if(typeof id!=="string"||!/^[0-9a-f]{32}$/.test(id))return reject(400,"Invalid seller");
    const r=await env.DB.prepare("UPDATE seller_credentials SET revoked=1 WHERE seller_id=? AND revoked=0").bind(id).run();
    return json({revoked:r.meta.changes===1});
   }catch{return reject(503,"Unable to revoke seller");}
  }
  if((path==="/v1/batches"||path==="/v2/batches")&&req.method==="POST"){
   if(!await adminPublisher(req,env)&&!(path==="/v2/batches"&&await sellerPublisher(req,env)))return reject(403,"Publisher authorization required");
   let payload;try{payload=validateBatch(await readBody(req),path==="/v2/batches");}catch{return reject(400,"Invalid batch data. Review Excel and recalculate.");}
   if(payload.runnerFp!=="AUTO"&&!allowed(payload.runnerFp,env))return reject(403,"Runner is not authorized for testing");
   try{
    await cleanup(env,now);
    const id=encode(crypto.getRandomValues(new Uint8Array(32))),idHash=await sha(id),iv=crypto.getRandomValues(new Uint8Array(12)),expires=now+ttl;
    const content={...payload,batchId:id,expires};
    const cipher=new Uint8Array(await crypto.subtle.encrypt({name:"AES-GCM",iv,additionalData:encoder.encode(idHash)},await cryptoKey(env),encoder.encode(JSON.stringify(content))));
    // Convert in chunks, because large batches must not exceed JS argument limits.
    let bin="";for(let i=0;i<cipher.length;i+=8192)bin+=String.fromCharCode(...cipher.subarray(i,i+8192));
    const ciphertext=btoa(bin);
    const stmts=[env.DB.prepare("INSERT INTO batches(id_hash,runner_fp,expires,iv,ciphertext) VALUES(?,?,?,?,?)").bind(idHash,payload.runnerFp,expires,encode(iv),ciphertext)];
    for(const parcel of payload.orders)stmts.push(env.DB.prepare("INSERT INTO awb_reservations(awb,batch_hash,expires) VALUES(?,?,?)").bind(parcel.awb,idHash,Math.max(expires,Date.parse(payload.deliveryDate+"T00:00:00Z")+7*86400000)));
    await env.DB.batch(stmts);
    return json({link:env.PUBLIC_ORIGIN+"/d/"+id,expires,count:payload.orders.length},201);
   }catch(e){if(/UNIQUE constraint|constraint failed/i.test(String(e?.message)))return reject(409,"AWB already assigned. Use the original batch link or a new AWB sequence.");return reject(503,"Unable to publish batch");}
  }
  const m=/^\/v1\/batches\/([A-Za-z0-9_-]{43})$/.exec(path);
  if(m&&req.method==="GET"){
   const fp=await authenticate(req,env,now);if(!fp)return reject(403,"Authorized runner required");
   try{
    const key=await sha(m[1]),row=await env.DB.prepare("SELECT runner_fp,expires,iv,ciphertext FROM batches WHERE id_hash=?").bind(key).first();
    if(!row||row.expires<=now)return reject(404,"Batch not found or expired");
    // AUTO links may be claimed once by an authorized testing device. Claim atomically
    // before decrypting; concurrent requests cannot read the same unassigned batch.
    if(row.runner_fp==="AUTO"){
     const claim=await env.DB.prepare("UPDATE batches SET runner_fp=? WHERE id_hash=? AND runner_fp='AUTO' AND expires>?").bind(fp,key,now).run();
     if(claim.meta.changes!==1){
      const winner=await env.DB.prepare("SELECT runner_fp FROM batches WHERE id_hash=?").bind(key).first();
      if(winner?.runner_fp!==fp)return reject(404,"Batch not found or expired");
     }
    } else if(row.runner_fp!==fp)return reject(404,"Batch not found or expired");
    const data=await crypto.subtle.decrypt({name:"AES-GCM",iv:decode(row.iv),additionalData:encoder.encode(key)},await cryptoKey(env),decode(row.ciphertext));
    const decoded=JSON.parse(decoder.decode(data));
    if(decoded.runnerFp!=="AUTO"&&decoded.runnerFp!==fp)return reject(404,"Batch not found or expired");
    return json({...decoded,runnerFp:fp});
   }catch{return reject(503,"Batch unavailable");}
  }
  if(req.method==="GET"&&Object.hasOwn(STATIC_ASSETS,path))return serveAsset(path);
  return reject(404,"Not found");
 },
 async scheduled(_event,env){await cleanup(env,Date.now());}
};

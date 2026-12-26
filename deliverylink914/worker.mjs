import {validateBatch,MAX_BODY} from "./contract.mjs";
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
async function publisher(req,env){
 const token=req.headers.get("Authorization")||"";
 return !!env.PUBLISH_TOKEN && env.PUBLISH_TOKEN.length>=32 && token.length<512 && constantEqual(await sha(token),await sha("Bearer "+env.PUBLISH_TOKEN));
}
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
  if((path==="/v1/batches"||path==="/v2/batches")&&req.method==="POST"){
   if(!await publisher(req,env))return reject(403,"Publisher authorization required");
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
  if(env.ASSETS&&req.method==="GET"&&(path==="/"||path==="/seller.mjs"||path==="/xlsx.mjs"||path==="/contract.mjs"||path==="/style.css"))return env.ASSETS.fetch(req);
  return reject(404,"Not found");
 },
 async scheduled(_event,env){await cleanup(env,Date.now());}
};

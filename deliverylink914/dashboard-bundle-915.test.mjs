import {test} from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {readFileSync} from "node:fs";
import {generateKeyPairSync,createHash,randomBytes,sign} from "node:crypto";
import worker from "./dashboard-bundle-915.mjs";
import {extractBatchFromCells} from "./public/xlsx.mjs";
const origin="https://sg-delivery-link-testing.example-account.workers.dev";
function device(){
 const keys=generateKeyPairSync("ec",{namedCurve:"prime256v1"}),spki=keys.publicKey.export({type:"spki",format:"der"});
 return {keys,spki,fp:createHash("sha256").update(spki).digest("hex")};
}
const a=device(),b=device(),notAllowed=device(),token=randomBytes(32).toString("hex");
function env(){
 const db=new DatabaseSync(":memory:");db.exec(readFileSync(new URL("./schema.sql",import.meta.url),"utf8"));
 const DB={prepare(sql){return{bind(...params){return{run:async()=>({meta:{changes:Number(db.prepare(sql).run(...params).changes)}}),first:async()=>db.prepare(sql).get(...params),sql,params}}}},batch:async(stmts)=>{
 db.exec("BEGIN");try{const out=stmts.map(x=>({meta:{changes:Number(db.prepare(x.sql).run(...x.params).changes)}}));db.exec("COMMIT");return out;}catch(e){db.exec("ROLLBACK");throw e;}}};
 return {db,DB,ALLOWED_TEST_RUNNERS:a.fp+","+b.fp,PUBLISH_TOKEN:token,DATA_KEY:randomBytes(32).toString("base64url"),PUBLIC_ORIGIN:origin};
}
function fixture(n=50){
 const postals=["330068","510101","520217","530535","560214","600276","644273","670655","760144"];
 return {schema:1,runnerFp:a.fp,deliveryDate:"2026-12-26",start:"WOODLANDS",end:"TUAS",orders:Array.from({length:n},(_,i)=>({
 awb:"S261226"+String(i+1).padStart(3,"0"),orderId:"ORD-261226-"+String(i+1).padStart(3,"0"),postal:postals[i%9],
 customer:"SYNTHETIC "+(i+1),address:"TEST ADDRESS Singapore "+postals[i%9],phone:"+6580000000",
 payment:["COD","PAYNOW","PAYLATER"][i%3],amount:"55.00",seller:"TEST STORE",notes:"Synthetic only",items:[{product:"TEST ITEM",variant:"L / GREY",qty:1}]}))};
}
const publish=(e,p=fixture(),t=token)=>worker.fetch(new Request(origin+"/v1/batches",{method:"POST",headers:{Authorization:"Bearer "+t,"Content-Type":"application/json"},body:JSON.stringify(p)}),e);
function signed(path,d=a,nonce=randomBytes(16).toString("hex"),time=Date.now().toString()){
 let proof=sign("sha256",Buffer.from("GET\n"+path+"\n"+time+"\n"+nonce),d.keys.privateKey).toString("base64url");
 return new Request(origin+path,{headers:{"X-Device":d.spki.toString("base64url"),"X-Nonce":nonce,"X-Time":time,"X-Proof":proof}});
}
test("50 parcels: authenticate, encrypt, publish, assigned runner retrieves all, unique AWBs and duplicate postcodes retained",async()=>{
 const e=env(),p=fixture(),publishResult=await publish(e,p);assert.equal(publishResult.status,201);
 const res=await publishResult.json();assert.equal(res.count,50);assert.match(res.link,/\/d\/[A-Za-z0-9_-]{43}$/);assert(!res.link.includes("SYNTHETIC"));
 const stored=e.db.prepare("SELECT * FROM batches").get();assert(!JSON.stringify(stored).includes("SYNTHETIC"));assert.equal(e.db.prepare("SELECT COUNT(*) n FROM awb_reservations").get().n,50);
 const path="/v1/batches/"+res.link.split("/").pop(),r=await worker.fetch(signed(path),e);
 assert.equal(r.status,200);const body=await r.json();assert.deepEqual(body.orders,p.orders);assert.equal(body.runnerFp,a.fp);assert.equal(body.end,"TUAS");
 assert.equal((await worker.fetch(new Request(res.link),e)).status,200);assert(!(await (await worker.fetch(new Request(res.link),e)).text()).includes("SYNTHETIC"));
 assert.equal((await worker.fetch(signed(path,b),e)).status,404);
 assert.equal((await worker.fetch(signed(path,notAllowed),e)).status,403);
 assert.equal((await worker.fetch(new Request(origin+path),e)).status,403);
 const replay=signed(path);assert.equal((await worker.fetch(replay.clone(),e)).status,200);assert.equal((await worker.fetch(replay,e)).status,403);
 assert.equal((await publish(e,p)).status,409);assert.equal(e.db.prepare("SELECT COUNT(*) n FROM batches").get().n,1);
 e.db.prepare("UPDATE batches SET expires=?").run(Date.now()-1);
 assert.equal((await worker.fetch(signed(path),e)).status,404);
});
test("reject publisher, malformed/incomplete/duplicate batch and unauthorized runner",async()=>{
 const e=env();assert.equal((await publish(e,fixture(1),"wrong")).status,403);
 let p=fixture(1);p.runnerFp=notAllowed.fp;assert.equal((await publish(e,p)).status,403);
 p=fixture(1);p.orders[0].postal="123456";assert.equal((await publish(e,p)).status,400);
 p=fixture(2);p.orders[1].awb=p.orders[0].awb;assert.equal((await publish(e,p)).status,400);
 assert.equal((await publish(e,fixture(51))).status,400);
 assert.equal(e.db.prepare("SELECT COUNT(*) n FROM batches").get().n,0);
});
test("Excel cached sheets map by AWB, not postal and reject demo/manual or CHECK state",()=>{
 const p=fixture(2),cells={"Batch Input":{G2:"2",B3:"2",E3:"0",G3:"2",H3:"OK",B2:"46382"},"Batch Data":{},"Map Optimization":{A4:"Batch Input",K4:"READY",I4:"2",C4:"Woodlands",F4:"Tuas"}};
 p.orders[1].postal=p.orders[0].postal;p.orders[1].address=p.orders[0].address;
 for(const [i,o] of p.orders.entries()){
  const r=i+5;Object.assign(cells["Batch Data"],Object.fromEntries(Object.entries({P:o.awb,Q:o.orderId,L:o.postal,E:o.customer,G:o.address,N:o.phone,J:o.payment,K:o.amount,B:o.seller,R:o.notes,I:o.items[0].product,V:o.items[0].variant,AB:"1",S:"1",U:"READY"}).map(([col,v])=>[col+r,v])));
  const m=11-i;Object.assign(cells["Map Optimization"],{["F"+m]:String(2-i),["G"+m]:o.postal,["I"+m]:o.awb});
 }
 const extracted=extractBatchFromCells(cells,a.fp);assert.equal(extracted.deliveryDate,p.deliveryDate);assert.deepEqual(extracted.orders,p.orders.reverse());assert.equal(extracted.end,"TUAS");
 cells["Map Optimization"].A4="Manual";assert.throws(()=>extractBatchFromCells(cells,a.fp));
 cells["Map Optimization"].A4="Batch Input";cells["Batch Input"].E3="1";assert.throws(()=>extractBatchFromCells(cells,a.fp));
});


test("V2 auto assignment: first authorized runner claims exactly once, others cannot read",async()=>{
 const e=env(),p=fixture(3);p.runnerFp="AUTO";
 const publishV2=()=>worker.fetch(new Request(origin+"/v2/batches",{method:"POST",headers:{Authorization:"Bearer "+token,"Content-Type":"application/json"},body:JSON.stringify(p)}),e);
 assert.equal((await publish(e,p)).status,400);
 const result=await publishV2();assert.equal(result.status,201);
 const link=(await result.json()).link; const path="/v1/batches/"+link.split("/").pop();
 assert.equal((await worker.fetch(signed(path,notAllowed),e)).status,403);
 const [x,y]=await Promise.all([worker.fetch(signed(path,a),e),worker.fetch(signed(path,b),e)]);
 assert.deepEqual([x.status,y.status].sort(),[200,404]);
 const winner=x.status===200?a:b, loser=x.status===200?b:a;
 const response=await (x.status===200?x:y).json();
 assert.equal(response.runnerFp,winner.fp);assert.deepEqual(response.orders,p.orders);
 assert.equal((await worker.fetch(signed(path,loser),e)).status,404);
 assert.equal((await worker.fetch(signed(path,winner),e)).status,200);
 assert.equal((await publishV2()).status,409);
});


test("Verified Android link declarations contain only the configured testing package and signer",async()=>{
 const e=env(),path=origin+"/.well-known/assetlinks.json";
 assert.equal((await worker.fetch(new Request(path),e)).status,404);
 e.APP_LINK_SHA256=Array(32).fill("AB").join(":");
 const response=await worker.fetch(new Request(path),e);
 assert.equal(response.status,200);const body=await response.json();
 assert.equal(body[0].target.package_name,"com.izzyan.sgdeliveryplanner.testing.b914");
 assert.deepEqual(body[0].target.sha256_cert_fingerprints,[e.APP_LINK_SHA256]);
});


test("Seller activation is one-time, reusable credential is never a workbook input, revoke works",async()=>{
 const e=env();
 const call=(path,body,credential=token)=>worker.fetch(new Request(origin+path,{method:"POST",headers:{"Content-Type":"application/json",Authorization:credential?"Bearer "+credential:""},body:JSON.stringify(body)}),e);
 assert.equal((await call("/v2/sellers/invite",{label:"Synthetic seller"},"")).status,403);
 const invitation=await call("/v2/sellers/invite",{label:"Synthetic seller"});
 assert.equal(invitation.status,201);
 const invite=await invitation.json();
 const [a,b]=await Promise.all([call("/v2/sellers/activate",{activationCode:invite.activationCode},""),call("/v2/sellers/activate",{activationCode:invite.activationCode},"")]);
 assert.deepEqual([a.status,b.status].sort(),[201,404]);
 const registration=await (a.status===201?a:b).json();
 assert.match(registration.credential,/^[0-9a-f]{64}$/);
 assert(!JSON.stringify(e.db.prepare("SELECT * FROM seller_credentials").get()).includes(registration.credential));
 const batch=fixture(1);batch.runnerFp="AUTO";
 assert.equal((await call("/v2/batches",batch,registration.credential)).status,201);
 assert.equal((await call("/v1/batches",batch,registration.credential)).status,403);
 assert.equal((await call("/v2/sellers/invite",{label:"Other"},registration.credential)).status,403);
 assert.equal((await call("/v2/sellers/revoke",{sellerId:registration.sellerId})).status,200);
 assert.equal((await call("/v2/batches",batch,registration.credential)).status,403);
 const expired=await (await call("/v2/sellers/invite",{label:"Expired"})).json();
 e.db.prepare("UPDATE seller_invites SET expires=0 WHERE seller_id=?").run(expired.sellerId);
 assert.equal((await call("/v2/sellers/activate",{activationCode:expired.activationCode},"")).status,404);
});


test("Existing V1 database stays compatible and first authorized invite adds seller schema",async()=>{
 const e=env();e.db.exec("DROP TABLE seller_invites; DROP TABLE seller_credentials;");
 assert.equal((await publish(e,fixture(1))).status,201);
 const res=await worker.fetch(new Request(origin+"/v2/sellers/invite",{method:"POST",headers:{Authorization:"Bearer "+token,"Content-Type":"application/json"},body:JSON.stringify({label:"New test seller"})}),e);
 assert.equal(res.status,201);
 assert.equal(e.db.prepare("SELECT count(*) n FROM seller_invites").get().n,1);
 assert.equal(e.db.prepare("SELECT count(*) n FROM seller_credentials").get().n,0);
});

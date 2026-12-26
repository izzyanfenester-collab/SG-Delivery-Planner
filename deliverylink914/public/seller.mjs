import {workbookCells,extractBatchFromCells} from "./xlsx.mjs";
import {validateBatch} from "./contract.mjs";
const $=id=>document.getElementById(id);
let batch=null;const status=s=>{$("status").textContent=s};
function clear(){batch=null;$("preview").hidden=true;$("result").hidden=true;$("link").value="";$("orders").replaceChildren();}
for(const id of ["file","runner"])$(id).addEventListener("change",clear);
$("review").addEventListener("click",async()=>{
 clear();$("review").disabled=true;
 try{
  if(!$("file").files.length)throw Error("Choose the saved Excel workbook.");
  const runner=$("runner").value.trim().toLowerCase();
  batch=validateBatch(extractBatchFromCells(await workbookCells($("file").files[0]),runner));
  $("summary").textContent=batch.orders.length+" parcels | "+batch.deliveryDate+" | "+batch.start+" to "+batch.end;
  for(const [i,o] of batch.orders.entries()){const tr=document.createElement("tr");for(const value of [i+1,o.awb,o.postal,o.payment]){const td=document.createElement("td");td.textContent=value;tr.append(td)}$("orders").append(tr)}
  $("preview").hidden=false;status("All batch checks passed. Review before publishing.");
 }catch(e){status(e.message);batch=null}finally{$("review").disabled=false}
});
$("generate").addEventListener("click",async()=>{
 if(!batch)return;
 $("generate").disabled=true;$("result").hidden=true;
 try{
  const token=$("token").value.trim();if(!token)throw Error("Enter your publisher access token.");
  const response=await fetch("/v1/batches",{method:"POST",headers:{"Authorization":"Bearer "+token,"Content-Type":"application/json"},body:JSON.stringify(batch),cache:"no-store",redirect:"error"});
  const result=await response.json();
  if(!response.ok)throw Error(result.error||"Unable to publish");
  $("link").value=result.link;$("expires").textContent="Valid until "+new Date(result.expires).toLocaleString("en-SG",{timeZone:"Asia/Singapore"})+" SGT.";
  $("result").hidden=false;status("Batch link created.");
 }catch(e){status(e.message)}finally{$("generate").disabled=false;$("token").value=""}
});
$("copy").addEventListener("click",async()=>{try{await navigator.clipboard.writeText($("link").value);$("copy").textContent="Copied"}catch{$("link").select();status("Select and copy the link.")}});

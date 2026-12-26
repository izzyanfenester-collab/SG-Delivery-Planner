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

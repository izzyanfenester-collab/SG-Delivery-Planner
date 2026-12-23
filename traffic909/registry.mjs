import {createHash,randomBytes} from 'node:crypto'
import {pathToFileURL} from 'node:url'
const digest=s=>createHash('sha256').update(s).digest('hex')
const key=fp=>'sg911:device:'+fp
const ticket=code=>'sg911:code:'+digest(code)
export async function redis(...command){
  const url=new URL(process.env.UPSTASH_REDIS_REST_URL)
  if(url.protocol!=='https:'||!url.hostname.endsWith('.upstash.io')||!process.env.UPSTASH_REDIS_REST_TOKEN)throw Error('Configuration')
  const r=await fetch(url,{method:'POST',redirect:'error',signal:AbortSignal.timeout(6000),
    headers:{Authorization:'Bearer '+process.env.UPSTASH_REDIS_REST_TOKEN,'Content-Type':'application/json'},
    body:JSON.stringify(command)})
  if(!r.ok)throw Error('Registry offline')
  const data=await r.json()
  if(data.error||!Object.hasOwn(data,'result'))throw Error('Registry error')
  return data.result
}
export const redeem=`
local old=redis.call('GET',KEYS[1])
if old and old~='deleted' then return old end
if not old and ARGV[2]=='1' then return 'legacy' end
if redis.call('GET',KEYS[2])~='issued' then return 'invalid' end
local label=redis.call('GET',KEYS[3])
if label then
  redis.call('SET',KEYS[4],label)
  redis.call('DEL',KEYS[3])
end
redis.call('SET',KEYS[1],ARGV[1])
redis.call('DEL',KEYS[2])
return ARGV[1]`
export function registry(run=redis){
  return async(fp,legacy,code)=>{
    if(!/^[a-f0-9]{64}$/.test(fp))throw Error('Identity')
    let value
    if(code){
      if(!/^[a-f0-9]{32}$/.test(code))return 'invalid'
      value=await run('EVAL',redeem,4,key(fp),ticket(code),"sg911:label:"+digest(code),"sg911:name:"+fp,String(Date.now()),legacy?'1':'0')
    }else value=await run('GET',key(fp))
    if(value==='deleted')return 'required'
    if(value==='legacy'&&legacy)return 'legacy'
    if(value===null)return legacy?'legacy':'required'
    if(value==='revoked'||value==='invalid'||/^\d{13}$/.test(value))return value
    throw Error('Unknown registry response')
  }
}
export async function admin(action,fp,run=redis){
  if(action==='issue'){
    const code=randomBytes(16).toString('hex')
    if(await run('SET',ticket(code),'issued','EX',900,'NX')!=='OK')throw Error('Issue failed')
    return code
  }
  if(!/^[a-f0-9]{64}$/.test(fp||''))throw Error('Device ID required')
  if(action==='revoke')return run('SET',key(fp),'revoked')
  if(action==='status')return run('GET',key(fp))
  throw Error('Unknown action')
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href){
  try{console.log(await admin(process.argv[2],process.argv[3]))}
  catch{console.error('Check credentials, registry and arguments');process.exitCode=1}
}
export async function checkRegistry(){
  const fp=randomBytes(32).toString('hex')
  const other=randomBytes(32).toString('hex')
  const code=await admin('issue')
  try{
    const stamp=await registry()(fp,false,code)
    if(!/^\d{13}$/.test(stamp)||await registry()(fp,false)!==stamp||
       await registry()(other,false,code)!=='invalid')throw Error('Registration check failed')
    await admin('revoke',fp)
    if(await registry()(fp,true)!=='revoked'||await registry()(other,true)!=='legacy')throw Error('Revocation check failed')
  }finally{
    await redis('DEL',key(fp))
    await redis('DEL',key(other))
    await redis('DEL',ticket(code))
  }
  console.log('SG911 registry verified: activation, read, reuse rejection, revocation, legacy and cleanup')
}

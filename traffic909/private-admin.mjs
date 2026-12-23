import {createHash,createPublicKey,randomBytes,verify} from 'node:crypto'
import {redis} from './registry.mjs'
const hash=value=>createHash('sha256').update(value).digest('hex')
const valid=id=>typeof id==='string'&&/^[a-f0-9]{64}$/.test(id)
const prefix='sg911:'
const paths=new Set(['/v1/private-admin/status','/v1/private-admin/devices','/v1/private-admin/issue','/v1/private-admin/revoke'])
const nameValid=name=>typeof name==='string'&&name.trim().length>0&&name.length<=60&&!/[\x00-\x1f\x7f]/.test(name)
export function adminKeys(env=process.env){return new Set((env.ADMIN_ANDROID_KEYS||'').split(/[,\s]+/).filter(valid))}
async function devices(run,legacy){
  const ids=new Set(legacy)
  let cursor='0',rounds=0
  do {
    if(++rounds>100||ids.size>1000)throw Error('Registry limit')
    const [next,batch]=await run('SCAN',cursor,'MATCH',prefix+'device:*','COUNT',100)
    for(const key of batch){const id=key.slice((prefix+'device:').length);if(valid(id))ids.add(id)}
    cursor=String(next)
  }while(cursor!=='0')
  if(ids.size>1000)throw Error('Registry limit')
  const rows=[]
  const all=[...ids].sort()
  for(let i=0;i<all.length;i+=100){
    const block=all.slice(i,i+100)
    const values=type=>run('MGET',...block.map(id=>prefix+type+':'+id))
    const [states,names,seen,dates]=await Promise.all(['device','name','seen','date'].map(values))
    block.forEach((id,j)=>{
      const state=states[j]
      if(!state&&!legacy.has(id))return
      rows.push({id,name:names[j]||null,last:seen[j]||null,date:dates[j]||(/^\d{13}$/.test(state)?state:null),
        status:state==='revoked'?'Revoked':/^\d{13}$/.test(state)?'Active':!state?'Legacy':'Unknown'})
    })
  }
  return rows
}
export function privateAdmin(legacy,{keys=adminKeys(),run=redis,clock=Date.now,stats=()=>({}),audit=event=>console.log(JSON.stringify({component:'sg-private-admin',event}))}={}){
  // Separate allowlist and signed domain; runner credentials cannot authorize admin operations.
  let minute=-1,attempts=0
  const rates=new Map()
  const log=event=>{try{audit(event)}catch{}}
  return async(req,res)=>{
    const reply=(status,data={})=>{res.writeHead(status,{'Content-Type':'application/json; charset=utf-8','Cache-Control':'no-store','X-Robots-Tag':'noindex, nofollow','X-Content-Type-Options':'nosniff','X-Frame-Options':'DENY'});res.end(JSON.stringify(data))}
    try {
      if(!keys.size||!paths.has(req.url))return reply(404)
      if(req.method!=='POST'||req.headers['content-type']!=='application/json'||req.headers['transfer-encoding'])return reply(405)
      const length=Number(req.headers['content-length'])
      if(!Number.isInteger(length)||length<2||length>1024)return reply(413)
      const now=clock(),bucket=Math.floor(now/60000)
      if(bucket!==minute){minute=bucket;attempts=0;rates.clear()}
      if(++attempts>120)return reply(429)
      const h=req.headers,pubText=h['x-admin-key'],proof=h['x-admin-proof'],time=h['x-admin-time'],nonce=h['x-admin-nonce']
      if(typeof pubText!=='string'||!/^[A-Za-z0-9_-]{80,160}$/.test(pubText)||typeof proof!=='string'||!/^[A-Za-z0-9_-]{80,120}$/.test(proof)||!/^\d{13}$/.test(time)||!/^\w{32}$/.test(nonce)||!/^[a-f0-9]{32}$/.test(nonce)||Math.abs(now-Number(time))>=90000)return reply(401)
      const bytes=Buffer.from(pubText,'base64url'),fp=hash(bytes)
      if(!keys.has(fp))return reply(403)
      let pk
      try{pk=createPublicKey({key:bytes,type:'spki',format:'der'});if(pk.asymmetricKeyDetails?.namedCurve!=='prime256v1')return reply(401)}
      catch{return reply(401)}
      const chunks=[];let size=0
      for await(const chunk of req){size+=chunk.length;if(size>1024)return reply(413);chunks.push(chunk)}
      if(size!==length)return reply(400)
      const body=Buffer.concat(chunks)
      const payload=['SG-DELIVERY-ADMIN-V1','POST',req.url,time,nonce,hash(body)].join('\n')
      if(!verify('sha256',Buffer.from(payload),pk,Buffer.from(proof,'base64url')))return reply(401)
      const rate=(rates.get(fp)||0)+1;rates.set(fp,rate)
      if(rate>20)return reply(429)
      // Atomic replay guard survives process restarts; fail closed if Redis is unavailable.
      if(await run('SET','sgadmin:nonce:'+fp+':'+nonce,'1','EX',180,'NX')!=='OK')return reply(409)
      let input
      try{input=JSON.parse(body.toString('utf8'))}catch{return reply(400)}
      if(!input||typeof input!=='object'||Array.isArray(input))return reply(400)
      if(req.url.endsWith('/status')){
        return reply(200,{api:'Online',registry:'Online',traffic:stats()})
      }
      if(req.url.endsWith('/devices'))return reply(200,{devices:await devices(run,legacy)})
      if(req.url.endsWith('/issue')){
        if(!nameValid(input.name))return reply(400)
        const code=randomBytes(16).toString('hex'),suffix=hash(code)
        const ok=await run('EVAL',`
          if redis.call('EXISTS',KEYS[1])==1 then return 0 end
          redis.call('SET',KEYS[2],ARGV[1],'EX',900)
          redis.call('SET',KEYS[1],'issued','EX',900)
          return 1`,2,prefix+'code:'+suffix,prefix+'label:'+suffix,input.name.trim())
        if(ok!==1)return reply(503)
        log('code_issued')
        return reply(200,{code,expiresIn:900})
      }
      const id=input.id
      if(!valid(id))return reply(400)
      // Revocation preserves original activation date; cannot accidentally revoke unknown nonlegacy ID.
      const ok=await run('EVAL',`
        local old=redis.call('GET',KEYS[1])
        if not old and ARGV[1]~='1' then return 0 end
        if old and old~='revoked' then redis.call('SET',KEYS[2],old) end
        redis.call('SET',KEYS[1],'revoked')
        return 1`,2,prefix+'device:'+id,prefix+'date:'+id,legacy.has(id)?'1':'0')
      if(ok!==1)return reply(404)
      log('device_revoked')
      return reply(200,{status:'Revoked'})
    } catch{return reply(503)}
  }
}

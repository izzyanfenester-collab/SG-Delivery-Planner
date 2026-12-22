import {randomBytes,createHash} from 'node:crypto'
import {readFileSync} from 'node:fs'
import {redis} from './registry.mjs'
const origin='https://sg-delivery-traffic-909.onrender.com'
const redirect_uri=origin+'/admin/callback'
const page=readFileSync(new URL('./admin.html',import.meta.url),'utf8')
const random=()=>randomBytes(32).toString('base64url')
const hash=s=>createHash('sha256').update(s)
const valid=s=>typeof s==='string'&&/^[a-f0-9]{64}$/.test(s)
const prefix='sg911:'
const SESSION_MS=3600000,IDLE_MS=900000
const ownerId=337263998
// Fixed, bounded windows. Never trust forwarding/IP headers provided by clients.
function take(buckets,key,limit,now){
  let b=buckets.get(key)
  if(!b||now>=b.until)buckets.set(key,b={count:0,until:now+60000})
  return ++b.count<=limit
}
function sessionKey(value){
  return typeof value==='string'&&/^[A-Za-z0-9_-]{43}$/.test(value)?hash(value).digest('hex'):null
}
function defaultAudit(event){console.log(JSON.stringify({component:'sg-delivery-admin',event}))}
async function list(run,kind){
  let cursor='0'
  const keys=new Set()
  do{
    const [next,batch]=await run('SCAN',cursor,'MATCH',prefix+kind+':*','COUNT',200)
    for(const k of batch)if(valid(k.split(':')[2]))keys.add(k.split(':')[2])
    cursor=String(next)
  }while(cursor!=='0')
  return [...keys]
}
export async function dashboard(run,allowed){
  const ids=[...new Set([...allowed,...await list(run,'device')])]
  const tickets=await list(run,'code')
  const values=(type,keys)=>keys.length?run('MGET',...keys.map(id=>prefix+type+':'+id)):[]
  const [states,names,last,dates,pending]=await Promise.all([
    values('device',ids),values('name',ids),values('seen',ids),values('date',ids),values('code',tickets)])
  return {pending:pending.filter(v=>v==='issued').length,devices:ids.flatMap((id,i)=>{
    const state=states[i]
    if(!state&&!allowed.has(id))return []
    return [{id,name:names[i],last:last[i],date:dates[i]||(/^\d{13}$/.test(state)?state:null),
      status:state==='revoked'?'Revoked':state?'Active':'Legacy'}]
  })}
}
export function panel(allowed,{run=redis,request=fetch,env=process.env,clock=Date.now,audit=defaultAudit}={}){
  const client_id=env.ADMIN_GITHUB_CLIENT_ID,client_secret=env.ADMIN_GITHUB_CLIENT_SECRET
  const sessions=new Map(),flows=new Map(),publicRates=new Map()
  // Only static event labels; no URL, cookies, code, token, device ID or runner name.
  const log=event=>{try{audit(event)}catch{}}
  async function github(url,options){
    const r=await request(url,{...options,redirect:'error',signal:AbortSignal.timeout(10000)})
    if(!r.ok)throw Error('OAuth')
    return r.json()
  }
  return async(req,res)=>{
    const end=(s,data)=>{res.writeHead(s,{'Content-Type':'application/json'});res.end(JSON.stringify(data))}
    const go=location=>res.writeHead(303,{location}).end()
    const cookie=(k,v,t)=>res.appendHeader('Set-Cookie','__Host-'+k+'='+v+'; Secure; HttpOnly; SameSite=Lax; Path=/; Max-Age='+t)
    const get=k=>(req.headers.cookie||'').split(/; */).find(x=>x.startsWith('__Host-'+k+'='))?.split('=')[1]
    res.setHeader('Referrer-Policy','no-referrer')
    res.setHeader('X-Frame-Options','DENY')
    res.setHeader('X-Robots-Tag','noindex, nofollow')
    res.setHeader('Permissions-Policy','camera=(), microphone=(), geolocation=(), payment=()')
    res.setHeader('X-Content-Type-Options','nosniff')
    const nonce=random()
    res.setHeader('Content-Security-Policy',"default-src 'none'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; script-src 'nonce-"+nonce+"'; style-src 'nonce-"+nonce+"'")
    try{
      const {pathname:p,searchParams:q}=new URL(req.url,origin)
      const now=clock(),sid=sessionKey(get('sgadmin'))
      for(const [k,v] of sessions)if(v.until<=now||v.idle<=now)sessions.delete(k)
      for(const [k,v] of flows)if(v.until<=now)flows.delete(k)
      const session=sessions.get(sid)
      const limited=()=>{res.setHeader('Retry-After','60');return end(429)}
      const deny=()=>{log('oauth_denied');return go('/admin?error=1')}
      if(req.method==='GET'&&(p==='/admin'||p==='/admin/')){
        const mode=session?'open':client_id&&client_secret?'login':'setup'
        res.writeHead(200,{'Content-Type':'text/html; charset=utf-8'})
        return res.end(page.replaceAll('NONCE',nonce).replace('MODE',mode))
      }
      if(!client_id||!client_secret)return end(503)
      if(req.method==='GET'&&p==='/admin/login'){
        if(!take(publicRates,'login',30,now)||flows.size>=256)return limited()
        const state=random(),verifier=random(),binding=random()
        flows.set(state,{binding,verifier,until:now+300000})
        cookie('sgflow',binding,300)
        return go('https://github.com/login/oauth/authorize?'+new URLSearchParams({client_id,state,redirect_uri,
          code_challenge:hash(verifier).digest('base64url'),code_challenge_method:'S256',scope:'',allow_signup:'false'}))
      }
      if(req.method==='GET'&&p==='/admin/callback'){
        if(!take(publicRates,'callback',60,now))return limited()
        const state=q.get('state'),flow=flows.get(state),code=q.get('code')
        if(!code||!flow||flow.binding!==get('sgflow'))return deny()
        flows.delete(state)
        cookie('sgflow','',0)
        const token=await github('https://github.com/login/oauth/access_token',{method:'POST',headers:{Accept:'application/json'},
          body:new URLSearchParams({client_id,client_secret,code,redirect_uri,code_verifier:flow.verifier})})
        if(!token.access_token)return deny()
        const user=await github('https://api.github.com/user',{headers:{Authorization:'Bearer '+token.access_token,'User-Agent':'SG-Delivery-Admin'}})
        if(user.id!==ownerId)return deny()
        const secret=random(),issued=clock()
        sessions.delete(sid)
        if(sessions.size>=32)sessions.delete(sessions.keys().next().value)
        sessions.set(sessionKey(secret),{until:issued+SESSION_MS,idle:issued+IDLE_MS,rates:new Map()})
        cookie('sgadmin',secret,SESSION_MS/1000)
        log('login_success')
        return go('/admin')
      }
      if(!session)return end(401)
      if(req.method!=='POST'||req.headers.origin!==origin||req.headers['content-type']!=='application/json')return end(403)
      if(p==='/admin/logout'){sessions.delete(sid);cookie('sgadmin','',0);log('logout');return end(200,{})}
      const limits={'/admin/list':30,'/admin/issue':10,'/admin/name':20,'/admin/revoke':10}
      if(!Object.hasOwn(limits,p))return end(404)
      if(!take(session.rates,p,limits[p],now))return limited()
      session.idle=Math.min(session.until,now+IDLE_MS)
      if(p==='/admin/list')return end(200,await dashboard(run,allowed))
      if(Number(req.headers['content-length']||0)>1024)return end(413)
      const chunks=[];let bytes=0
      for await(const chunk of req){bytes+=chunk.length;if(bytes>1024)return end(413);chunks.push(chunk)}
      let input
      try{input=JSON.parse(Buffer.concat(chunks).toString('utf8'))}catch{return end(400)}
      if(!input||typeof input!=='object'||Array.isArray(input))return end(400)
      const {id,name}=input
      if(p==='/admin/issue'){
        if(typeof name!=='string'||!name.trim()||name.length>60)return end(400)
        const code=randomBytes(16).toString('hex'),suffix=hash(code).digest('hex')
        const ok=await run('EVAL',`
          if redis.call('EXISTS',KEYS[1])==1 then return 0 end
          redis.call('SET',KEYS[2],ARGV[1],'EX',900)
          redis.call('SET',KEYS[1],'issued','EX',900)
          return 1`,2,prefix+'code:'+suffix,prefix+'label:'+suffix,name.trim())
        if(ok!==1)return end(503)
        log('code_issued')
        return end(200,{code})
      }
      if(!valid(id)||(!allowed.has(id)&&!await run('GET',prefix+'device:'+id)))return end(404)
      if(p==='/admin/revoke'){
        await run('EVAL',`
          local old=redis.call('GET',KEYS[1])
          if old and old~='revoked' then redis.call('SET',KEYS[2],old) end
          return redis.call('SET',KEYS[1],'revoked')`,2,prefix+'device:'+id,prefix+'date:'+id)
        log('device_revoked')
        return end(200,{})
      }
      if(p==='/admin/name'&&typeof name==='string'&&name.trim()&&name.length<=60){
        await run('SET',prefix+'name:'+id,name.trim())
        log('device_renamed')
        return end(200,{})
      }
      return end(400)
    }catch{return end(503)}
  }
}

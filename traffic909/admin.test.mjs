import {test} from 'node:test'
import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
import {once} from 'node:events'
import {panel} from './admin.mjs'
import {registry} from './registry.mjs'
import {service} from './server.mjs'
import {randomBytes} from 'node:crypto'

const origin='https://sg-delivery-traffic-909.onrender.com'
async function start(t,options){
 const server=service({},()=>403,panel(new Set(),options))
 server.listen(0,'127.0.0.1')
 await once(server,'listening')
 t.after(()=>server.close())
 let cookie=''
 const call=async(path,data,source=origin)=>{
   const r=await fetch('http://127.0.0.1:'+server.address().port+'/admin'+path,{
    redirect:'manual',headers:{cookie,origin:source,'content-type':'application/json'},
    method:data?'POST':'GET',body:JSON.stringify(data)})
   for(const c of r.headers.getSetCookie())cookie=c.split(';')[0]
   return r
 }
 const login=async()=>{
   const url=new URL((await call('/login')).headers.get('location'))
   assert.equal(url.searchParams.get('code_challenge_method'),'S256')
   const callback='/callback?code=test&state='+url.searchParams.get('state')
   return (await call(callback)).headers.get('location')
 }
 return {login,call}
}
const env={ADMIN_GITHUB_CLIENT_ID:'mock',ADMIN_GITHUB_CLIENT_SECRET:'mock'}
const auth=id=>async url=>Response.json(url.endsWith('/user')?{id}:{access_token:'test'})
test('unconfigured, anonymous, invalid state, wrong owner and cross-origin requests denied',async t=>{
 const off=await start(t,{env:{}})
 assert.equal((await off.call('/issue',{})).status,503)
 const stranger=await start(t,{env,request:auth(1)})
 assert.equal(await stranger.login(),'/admin?error=1')
 assert.equal((await stranger.call('/list',{})).status,401)
 const {call,login}=await start(t,{env,request:auth(337263998)})
 assert.equal((await call('/callback?state=bad&code=test')).headers.get('location'),'/admin?error=1')
 assert.equal(await login(),'/admin')
 assert.equal((await call('/issue',{},'https://example.org')).status,403)
 assert.equal((await call('/logout',{})).status,200)
 assert.equal((await call('/list',{})).status,401)
})
test('isolated Redis - issue, race, name, list, revoke, expiry', {skip:process.env.CI_REDIS_TEST!=='yes'},async t=>{
 const run=async(...args)=>JSON.parse(execFileSync('redis-cli',['--json',...args.map(String)],{encoding:'utf8'}))
 const {call,login}=await start(t,{env,request:auth(337263998),run})
 await login()
 const post=async(p,d={})=>(await call('/'+p,d)).json()
 const {code}=await post('issue',{name:'Runner A'})
 assert.match(code,/^[0-9a-f]{32}$/)
 assert.equal((await post('list')).pending,1)
 const key=(await run('KEYS','sg911:code:*'))[0]
 assert.ok(await run('TTL',key)>890)
 const lookup=registry(run),ids=[0,1].map(()=>randomBytes(32).toString('hex'))
 const results=await Promise.all(ids.map(id=>lookup(id,false,code)))
 assert.equal(results.filter(x=>x==='invalid').length,1)
 const {devices,pending}=await post('list')
 assert.equal(pending,0)
 assert.equal(devices.length,1)
 const [{id,name,date}]=devices
 assert.equal(name,'Runner A')
 assert.equal(await lookup(id,false),date)
 await post('name',{id,name:'B'})
 await post('revoke',{id})
 assert.equal(await lookup(id,true),'revoked')
 assert.equal((await post('list')).devices[0].name,'B')
 const next=await post('issue',{name:'C'})
 await run('EXPIRE',(await run('KEYS','sg911:code:*'))[0],0)
 assert.equal(await lookup('a'.repeat(64),false,next.code),'invalid')
})

test('portal security headers and owner-only identity, no password form',async t=>{
 const {call}=await start(t,{env})
 const r=await call('')
 assert.equal(r.status,200)
 assert.equal(r.headers.get('strict-transport-security'),'max-age=31536000')
 assert.equal(r.headers.get('x-frame-options'),'DENY')
 assert.equal(r.headers.get('referrer-policy'),'no-referrer')
 assert.equal(r.headers.get('cache-control'),'no-store')
 assert.match(r.headers.get('content-security-policy'),/frame-ancestors 'none'/)
 assert.doesNotMatch(await r.text(),/type=["']password/)
 const login=await call('/login')
 const cookie=login.headers.getSetCookie()[0]
 assert.match(cookie,/Secure; HttpOnly; SameSite=Lax; Path=\//)
 const u=new URL(login.headers.get('location'))
 assert.equal(u.origin,'https://github.com')
 assert.equal(u.searchParams.get('scope'),'')
})
test('login rate limiting cannot be evaded by restarting an OAuth flow',async t=>{
 let now=1797975000000
 const {call}=await start(t,{env,clock:()=>now})
 for(let i=0;i<30;i++)assert.equal((await call('/login')).status,303)
 const denied=await call('/login')
 assert.equal(denied.status,429)
 assert.equal(denied.headers.get('retry-after'),'60')
 now+=60000
 assert.equal((await call('/login')).status,303)
})
test('admin session expires after inactivity and cannot be revived by a request',async t=>{
 let now=1797975000000
 const {call,login}=await start(t,{env,request:auth(337263998),clock:()=>now,run:async()=>['0',[]]})
 assert.equal(await login(),'/admin')
 now+=14*60000
 assert.equal((await call('/list',{})).status,200)
 now+=16*60000
 assert.equal((await call('/list',{})).status,401)
})
test('issue throttling, static audit events and no secret leakage',async t=>{
 const records=[]
 const {call,login}=await start(t,{env,request:auth(337263998),audit:e=>records.push(e),run:async()=>1})
 await login()
 for(let i=0;i<10;i++){
   const r=await call('/issue',{name:'Secret Runner Name'})
   assert.equal(r.status,200)
   const {code}=await r.json()
   assert.match(code,/^[0-9a-f]{32}$/)
   assert.ok(!JSON.stringify(records).includes(code))
 }
 assert.equal((await call('/issue',{name:'Secret Runner Name'})).status,429)
 assert.equal((await call('/logout',{})).status,200)
 assert.deepEqual(records,['login_success',...Array(10).fill('code_issued'),'logout'])
})
test('malformed admin inputs are rejected before Redis writes',async t=>{
 let calls=0
 const {call,login}=await start(t,{env,request:auth(337263998),run:async()=>{calls++;return 1}})
 await login()
 for(const data of [[],{name:''},{name:'x'.repeat(61)}, {name:1}]){
   assert.equal((await call('/issue',data)).status,400)
 }
 assert.equal((await call('/issue',{name:'x'.repeat(1100)})).status,413)
 assert.equal((await call('/revoke',{id:'invalid'})).status,404)
 assert.equal((await call('/evil',{})).status,404)
 assert.equal(calls,0)
})

test('API-only deployment exposes no browser admin panel',async t=>{
 const server=service({},()=>403,null)
 server.listen(0,'127.0.0.1')
 await once(server,'listening')
 t.after(()=>server.close())
 const base='http://127.0.0.1:'+server.address().port
 assert.equal((await fetch(base+'/health')).status,204)
 assert.equal((await fetch(base+'/admin')).status,404)
 assert.equal((await fetch(base+'/admin/login')).status,404)
 assert.equal((await fetch(base+'/v1/registration')).status,403)
})

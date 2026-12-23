import test from 'node:test'
import assert from 'node:assert/strict'
import {generateKeyPairSync,createHash,randomBytes,sign} from 'node:crypto'
import {service} from './server.mjs'
import {privateAdmin} from './private-admin.mjs'
const hash=value=>createHash('sha256').update(value).digest('hex')
const key=()=>generateKeyPairSync('ec',{namedCurve:'prime256v1'})
const admin=key(),runner=key()
const fp=k=>hash(k.publicKey.export({type:'spki',format:'der'}))
const runnerId=fp(runner)
const now=1760000000000
const memory=new Map([['sg911:device:'+runnerId,String(now)]])
const run=async(cmd,...args)=>{
  if(cmd==='SET'){
    if(args.includes('NX')&&memory.has(args[0]))return null
    memory.set(args[0],args[1]);return 'OK'
  }
  if(cmd==='SCAN')return ['0',[...memory.keys()].filter(k=>k.startsWith('sg911:device:'))]
  if(cmd==='MGET')return args.map(k=>memory.get(k)||null)
  if(cmd==='EVAL'){
    const [,count,k1,k2,value]=args;assert.equal(count,2)
    if(k1.startsWith('sg911:code:')){if(memory.has(k1))return 0;memory.set(k1,'issued');memory.set(k2,value);return 1}
    const old=memory.get(k1);if(!old&&value!=='1')return 0
    if(old&&old!=='revoked')memory.set(k2,old)
    memory.set(k1,'revoked');return 1
  }
  throw Error('Unexpected command')
}
function signed(k,path,body='{}',time=String(now),nonce=randomBytes(16).toString('hex')){
  const payload=['SG-DELIVERY-ADMIN-V1','POST',path,time,nonce,hash(body)].join('\n')
  return {'content-type':'application/json','x-admin-key':k.publicKey.export({type:'spki',format:'der'}).toString('base64url'),
    'x-admin-time':time,'x-admin-nonce':nonce,'x-admin-proof':sign('sha256',Buffer.from(payload),k.privateKey).toString('base64url')}
}
test('private admin HTTP: disabled, roles, expiry, body binding, restart replay, issue/list/revoke and legacy preservation',async()=>{
  const keys=new Set(),legacy=new Set([runnerId]),logs=[]
  let handler=privateAdmin(legacy,{keys,run,clock:()=>now,audit:e=>logs.push(e)})
  const s=service({},()=>403,null,(req,res)=>handler(req,res))
  await new Promise(resolve=>s.listen(0,'127.0.0.1',resolve))
  const origin='http://127.0.0.1:'+s.address().port
  const status='/v1/private-admin/status',issue='/v1/private-admin/issue',list='/v1/private-admin/devices',revoke='/v1/private-admin/revoke'
  const post=(path,body='{}',headers=signed(admin,path,body))=>fetch(origin+path,{method:'POST',headers,body})
  try{
    assert.equal((await post(status)).status,404);keys.add(fp(admin))
    assert.equal((await post(status,'{}',signed(runner,status))).status,403)
    assert.equal((await post(status,'{}',{'content-type':'application/json'})).status,401)
    assert.equal((await post(status,'{}',signed(admin,status,'{}',String(now-90000)))).status,401)
    assert.equal((await post(issue,'{"name":"tampered"}',signed(admin,issue,'{"name":"Runner"}'))).status,401)
    assert.equal((await post(list,'{}',signed(admin,status))).status,401)
    const headers=signed(admin,status)
    assert.equal((await post(status,'{}',headers)).status,200)
    handler=privateAdmin(legacy,{keys,run,clock:()=>now,audit:e=>logs.push(e)})
    assert.equal((await post(status,'{}',headers)).status,409)
    const resp=await post(issue,'{"name":"Runner A"}');assert.equal(resp.status,200)
    const data=await resp.json();assert.match(data.code,/^[a-f0-9]{32}$/);assert.equal(data.expiresIn,900)
    assert.equal(memory.get('sg911:code:'+hash(data.code)),'issued')
    assert.equal(memory.get('sg911:label:'+hash(data.code)),'Runner A')
    const before=await (await post(list)).json();assert.equal(before.devices[0].status,'Active')
    assert.equal((await post(revoke,JSON.stringify({id:'a'.repeat(64)}))).status,404)
    assert.equal((await post(revoke,JSON.stringify({id:runnerId}))).status,200)
    assert.equal(memory.get('sg911:device:'+runnerId),'revoked')
    assert.equal(memory.get('sg911:date:'+runnerId),String(now))
    const after=await (await post(list)).json();assert.equal(after.devices[0].status,'Revoked')
    assert.deepEqual(logs,['code_issued','device_revoked'])
    assert.equal((await fetch(origin+'/health')).status,204)
    assert.equal((await fetch(origin+'/admin')).status,404)
    handler=privateAdmin(legacy,{keys,run:async()=>{throw Error('down')},clock:()=>now})
    assert.equal((await post(status)).status,503)
  }finally{await new Promise(resolve=>s.close(resolve))}
})

test('real isolated Redis: code TTL, atomic redemption, revocation and replay after handler restart',{skip:process.env.CI_REDIS_TEST!=='yes'},async()=>{
  const {execFileSync}=await import('node:child_process')
  const {registry}=await import('./registry.mjs')
  const run=async(...args)=>JSON.parse(execFileSync('redis-cli',['-n','9','--json',...args.map(String)],{encoding:'utf8'}))
  await run('FLUSHDB')
  const keys=new Set([fp(admin)]),legacy=new Set()
  let handler=privateAdmin(legacy,{keys,run,clock:()=>now,audit:()=>{}})
  const s=service({},()=>403,null,(req,res)=>handler(req,res))
  await new Promise(resolve=>s.listen(0,'127.0.0.1',resolve))
  const origin='http://127.0.0.1:'+s.address().port
  const path='/v1/private-admin/issue',body='{"name":"CI Runner"}',headers=signed(admin,path,body)
  const post=(path,body='{}',headers=signed(admin,path,body))=>fetch(origin+path,{method:'POST',headers,body})
  try {
    const response=await post(path,body,headers);assert.equal(response.status,200)
    const {code}=await response.json()
    const ttl=await run('TTL','sg911:code:'+hash(code));assert.ok(ttl>0&&ttl<=900)
    const redeem=registry(run)
    const state=await redeem(runnerId,false,code);assert.match(state,/^\d{13}$/)
    assert.equal(await run('GET','sg911:name:'+runnerId),'CI Runner')
    assert.equal(await redeem('a'.repeat(64),false,code),'invalid')
    handler=privateAdmin(legacy,{keys,run,clock:()=>now,audit:()=>{}})
    assert.equal((await post(path,body,headers)).status,409)
    const list=await (await post('/v1/private-admin/devices')).json();assert.equal(list.devices[0].name,'CI Runner')
    assert.equal((await post('/v1/private-admin/revoke',JSON.stringify({id:runnerId}))).status,200)
    assert.equal(await redeem(runnerId,false),'revoked')
  } finally {await new Promise(resolve=>s.close(resolve));await run('FLUSHDB')}
})

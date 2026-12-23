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
    const [,count,k1,k2]=args
    if(k1.startsWith('sg911:code:')){assert.equal(count,2);if(memory.has(k1))return 0;memory.set(k1,'issued');memory.set(k2,args[4]);return 1}
    assert.equal(count,5)
    const [name,seen,revision,op,legacy,expected,next]=args.slice(4)
    const old=memory.get(k1)
    if(old==='deleted'||(!old&&legacy!=='1'))return 'missing'
    if(expected&&expected!==(memory.get(revision)||old||'legacy'))return 'stale'
    if(op==='delete'){
      for(const k of [k1,k2,name,seen,revision])memory.delete(k)
      if(legacy==='1')memory.set(k1,'deleted')
      return 'Deleted'
    }
    if(op==='unrevoke'){
      if(old!=='revoked')return 'stale'
      if(!memory.get(k2))return 'invalid'
      memory.set(k1,memory.get(k2));memory.set(revision,next);return 'Active'
    }
    if(old&&old!=='revoked')memory.set(k2,old)
    memory.set(k1,'revoked');memory.set(revision,next);return 'Revoked'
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

test('new actions require the admin signature, exact route, valid ID and current revision',async t=>{
  const target='a'.repeat(64), stamp='1762000001000'
  memory.set('sg911:device:'+target,stamp)
  const logs=[]
  const s=service({},()=>403,null,privateAdmin(new Set(),{keys:new Set([fp(admin)]),run,clock:()=>now,audit:e=>logs.push(e)}))
  await new Promise(resolve=>s.listen(0,'127.0.0.1',resolve))
  t.after(()=>s.close())
  const origin='http://127.0.0.1:'+s.address().port
  const call=(op,input={},signer=admin,as=op)=>{
    const path='/v1/private-admin/'+op,body=JSON.stringify(input)
    return fetch(origin+path,{method:'POST',headers:signed(signer,'/v1/private-admin/'+as,body),body})
  }
  const row=async()=>(await (await call('devices')).json()).devices.find(d=>d.id===target)
  const initial={id:target,revision:stamp}
  for(const op of ['unrevoke','delete']){
    assert.equal((await call(op,initial,runner)).status,403)
    assert.equal((await call(op,initial,admin,'revoke')).status,401)
    assert.equal((await call(op,{id:target})).status,400)
    assert.equal((await call(op,{...initial,id:'*'})).status,400)
  }
  assert.equal((await call('unrevoke',initial)).status,409)
  assert.equal((await call('revoke',initial)).status,200)
  const revoked=await row();assert.equal(revoked.status,'Revoked')
  assert.equal((await call('delete',initial)).status,409)
  const again={id:target,revision:revoked.revision}
  assert.equal((await call('unrevoke',again)).status,200)
  const active=await row();assert.equal(active.status,'Active');assert.equal(active.date,stamp)
  assert.equal((await call('delete',again)).status,409)
  assert.equal((await call('delete',{id:target,revision:active.revision})).status,200)
  assert.equal(await row(),undefined)
  assert.deepEqual(logs,['device_revoked','device_unrevoked','device_deleted'])
})

async function setupIsolated(t,legacy=new Set()){
  const {execFileSync}=await import('node:child_process')
  const {registry}=await import('./registry.mjs')
  // Redis database 8 is private to this disposable CI container. Never use the production client.
  const run=async(...args)=>JSON.parse(execFileSync('redis-cli',['-h','127.0.0.1','-n','8','--json',...args.map(String)],{encoding:'utf8'}))
  const logs=[]
  const options={keys:new Set([fp(admin)]),run,audit:e=>logs.push(e),clock:()=>now}
  const s=service({},()=>403,null,privateAdmin(legacy,options))
  await new Promise(resolve=>s.listen(0,'127.0.0.1',resolve))
  t.after(async()=>{await new Promise(resolve=>s.close(resolve));await run('FLUSHDB')})
  const origin='http://127.0.0.1:'+s.address().port
  const request=async(op,input={},headers)=>{
    const path='/v1/private-admin/'+op,body=JSON.stringify(input)
    const r=await fetch(origin+path,{method:'POST',body,headers:headers||signed(admin,path,body)})
    return {http:r.status,...await r.json()}
  }
  const row=async id=>(await request('devices')).devices.find(d=>d.id===id)
  return {run,request,row,logs,lookup:registry(run)}
}
const isolated={skip:process.env.CI_REDIS_TEST!=='yes'}
test('Redis: V1 revoked runner is restored using the original activation date and device, no code',isolated,async t=>{
  const {run,request,row,lookup,logs}=await setupIsolated(t)
  const id=runnerId,stamp='1762110000000',last='1763000000000'
  await run('MSET','sg911:device:'+id,'revoked','sg911:date:'+id,stamp,'sg911:seen:'+id,last,'sg911:name:'+id,'Sam')
  const before=await row(id)
  assert.equal(before.status,'Revoked')
  const input={id,revision:before.revision}
  const headers=signed(admin,'/v1/private-admin/unrevoke',JSON.stringify(input))
  assert.deepEqual(await request('unrevoke',input,headers),{http:200,status:'Active'})
  assert.equal((await request('unrevoke',input,headers)).http,409)
  assert.equal(await lookup(id,false),stamp)
  const after=await row(id)
  assert.equal(after.status,'Active');assert.equal(after.name,'Sam')
  assert.equal(after.date,stamp);assert.equal(after.last,last)
  assert.deepEqual(logs,['device_unrevoked'])
  assert.equal((await request('delete',input)).http,409)
  assert.equal((await request('revoke',{id,revision:after.revision})).http,200)
  assert.equal((await request('unrevoke',input)).http,409)
  assert.equal(await lookup(id,false),'revoked')
})
test('Redis: delete active runner, drop only that identity and its metadata, require fresh code on return',isolated,async t=>{
  const {run,request,row,lookup,logs}=await setupIsolated(t)
  const {markSeen}=await import('./runner-access.mjs')
  const id=runnerId,other='7'.repeat(64)
  const code=(await request('issue',{name:'Same name'})).code
  const stamp=await lookup(id,false,code)
  const keep=await lookup(other,false,(await request('issue',{name:'Same name'})).code)
  assert.equal(await markSeen(run,id,stamp,now),1)
  const {revision}=await row(id),input={id,revision}
  assert.deepEqual(await request('delete',input),{http:200,status:'Deleted'})
  assert.equal((await request('delete',input)).http,404)
  assert.equal((await request('unrevoke',input)).http,404)
  assert.equal(await markSeen(run,id,stamp,now),0)
  assert.equal(await lookup(id,false),'required')
  assert.equal(await lookup(id,false,code),'invalid')
  assert.equal(await row(id),undefined)
  for(const kind of ['device','name','date','seen','revision'])assert.equal(await run('GET','sg911:'+kind+':'+id),null)
  assert.equal(await lookup(other,false),keep);assert.equal((await row(other)).name,'Same name')
  const newCode=(await request('issue',{name:'Returning'})).code
  assert.match(await lookup(id,false,newCode),/^\d{13}$/)
  assert.equal((await row(id)).name,'Returning')
  assert.equal((await request('delete',input)).http,409)
  assert.deepEqual(logs,['code_issued','code_issued','device_deleted','code_issued'])
})
test('Redis: legacy revoke, restore, delete and one-time re-enrolment never reopen deleted allowlist access',isolated,async t=>{
  const id=runnerId
  const {run,request,row,lookup}=await setupIsolated(t,new Set([id]))
  const {markSeen}=await import('./runner-access.mjs')
  const send=async action=>request(action,{id,revision:(await row(id)).revision})
  assert.equal((await row(id)).status,'Legacy')
  assert.equal((await send('revoke')).status,'Revoked')
  assert.equal(await lookup(id,true),'revoked')
  assert.equal((await send('unrevoke')).status,'Legacy')
  assert.equal(await lookup(id,true),'legacy')
  assert.equal(await markSeen(run,id,'legacy',now),1)
  assert.equal((await send('delete')).status,'Deleted')
  assert.equal(await lookup(id,true),'required');assert.equal(await lookup(id,false),'required')
  assert.equal(await markSeen(run,id,'legacy',now),0)
  assert.equal(await row(id),undefined)
  assert.equal(await lookup(id,true,'1'.repeat(32)),'invalid')
  const code=(await request('issue',{name:'Re-enrolled'})).code
  const stamp=await lookup(id,true,code);assert.match(stamp,/^\d{13}$/)
  assert.equal(await lookup('c'.repeat(64),false,code),'invalid')
  assert.equal((await row(id)).name,'Re-enrolled')
  assert.equal((await send('revoke')).status,'Revoked')
  assert.equal((await send('unrevoke')).status,'Active')
  assert.equal(await lookup(id,true),stamp)
})
test('Redis: missing or corrupt date fails closed. Revoked runner can still be deleted',isolated,async t=>{
  const {run,request,row,lookup}=await setupIsolated(t)
  const id=runnerId
  await run('SET','sg911:device:'+id,'revoked')
  const input={id,revision:(await row(id)).revision}
  assert.equal((await request('unrevoke',input)).http,422)
  await run('SET','sg911:date:'+id,'not-a-date')
  assert.equal((await request('unrevoke',input)).http,422)
  assert.equal(await lookup(id,false),'revoked')
  assert.equal((await request('delete',input)).http,200)
  assert.equal(await run('GET','sg911:date:'+id),null)
  assert.equal(await lookup(id,false),'required')
})
test('Redis: two admin confirmations for one snapshot cannot both change access',isolated,async t=>{
  const {run,request,row,lookup}=await setupIsolated(t)
  const id=runnerId
  await run('MSET','sg911:device:'+id,'revoked','sg911:date:'+id,'1762110000000')
  const input={id,revision:(await row(id)).revision}
  const results=await Promise.all(['delete','unrevoke'].map(op=>request(op,input)))
  assert.equal(results.filter(r=>r.http===200).length,1)
  assert.equal(await lookup(id,false),results[0].http===200?'required':'1762110000000')
})

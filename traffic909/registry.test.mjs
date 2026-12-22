import {test} from 'node:test'
import assert from 'node:assert/strict'
import {execFileSync} from 'node:child_process'
import {admin,registry} from './registry.mjs'
import {authorizer} from './server.mjs'
import {createHash,generateKeyPairSync,randomBytes,sign} from 'node:crypto'
const run=async(...cmd)=>JSON.parse(execFileSync('docker',['exec','registry911','redis-cli','--json',...cmd.map(String)],{encoding:'utf8'}))
const hash=x=>createHash('sha256').update(x).digest('hex')
test('atomic registration, restart, replay, expiry and selective revocation',async()=>{
  const {publicKey,privateKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'})
  const pub=publicKey.export({type:'spki',format:'der'})
  const fp=hash(pub), other=hash('other')
  const code=await admin('issue',null,run)
  const path='/v1/activate',time=String(Date.now()),nonce=randomBytes(16).toString('hex')
  const proof=sign('sha256',Buffer.from(['POST',path,time,nonce,hash(code)].join('\n')),privateKey)
  const headers={'x-device':pub.toString('base64url'),'x-time':time,'x-nonce':nonce,'x-proof':proof.toString('base64url'),'x-activation':code}
  const auth=authorizer(new Set(),Date.now,registry(run))
  assert.equal(await auth(path,{...headers,'x-activation':'bad'},'ip'),401)
  const result=await auth(path,headers,'ip')
  assert.match(result.state,/^\d{13}$/)
  assert.equal(await auth(path,headers,'ip'),401)
  assert.equal(await registry(run)(other,false,code),'invalid')
  assert.equal(await registry(run)(fp,false),result.state)
  assert.equal(await registry(run)(other,true),'legacy')
  const next=await admin('issue',null,run)
  assert.equal(await registry(run)(fp,false,next),result.state)
  assert.equal(await run('EXPIRE','sg911:code:'+hash(next),0),1)
  assert.equal(await registry(run)(other,false,next),'invalid')
  await admin('revoke',fp,run)
  assert.equal(await registry(run)(fp,true),'revoked')
  assert.equal(await registry(run)(other,true),'legacy')
  assert.equal(await registry(run)(other,false),'required')
})
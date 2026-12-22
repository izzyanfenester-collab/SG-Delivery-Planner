import {test} from 'node:test'
import assert from 'node:assert/strict'
import {cache,authorizer,service} from './server.mjs'
import {randomBytes,generateKeyPairSync,createHash,sign} from 'node:crypto'
import {gunzipSync} from 'node:zlib'
import {once} from 'node:events'
const secret = randomBytes(16).toString('hex')
const page = value => ({status:200,json:async()=>({value})})
const speed = i=>({LinkID:i,RoadName:'ECP',RoadCategory:'1',SpeedBand:'2',MinimumSpeed:'10',MaximumSpeed:'19',
  StartLat:'1.30',StartLon:'103.81',EndLat:'1.30',EndLon:'103.82'})
const incident={Type:'Accident',Message:'Accident on ECP',Latitude:1.30,Longitude:103.81}
const image={CameraID:4,Latitude:1.32,Longitude:103.78,ImageLink:'https://dm-traffic-camera-itsc.s3.amazonaws.com/abc.jpg'}
const many=Array.from({length:500},(_,i)=>speed(i))
test('F • 40 concurrent devices share one 1,001-row, three-page refresh',async()=>{
  const urls=[]
  const s=cache({secret,get:async (url,opt)=>{
    urls.push(url)
    assert.equal(opt.headers.AccountKey,secret)
    assert.equal(opt.headers.Accept,'application/json')
    assert.equal(opt.redirect,'error')
    const start=Number(new URL(url).searchParams.get('$skip')||0)
    return page(Array.from({length:start===1000?1:500},(_,i)=>speed(i+start)))
  }})
  const results=await Promise.all(Array.from({length:40},()=>s.read('speeds')))
  assert.equal(new Set(results).size,1)
  assert.equal(results[0].count,1001)
  assert.deepEqual(urls,['','?$skip=500','?$skip=1000'].map(q=>'https://datamall2.mytransport.sg/ltaodataservice/v4/TrafficSpeedBands'+q))
  assert.equal(gunzipSync(results[0].body).includes(secret),false)
})
for(const [feed,ms,record] of [['speeds',300000,speed(1)],['incidents',120000,incident],['cameras',60000,image]]) {
  test(feed+' independent cache, deduplication and expiry',async()=>{
    let now=123
    const s=cache({secret,now:()=>now,get:async()=>page([record,record])})
    const first=await s.read(feed)
    assert.equal(first.count,1)
    now+=ms-1
    assert.equal(await s.read(feed),first)
    now++
    assert.equal((await s.read(feed)).when,now)
    assert.equal(s.stats.pages,2)
  })
}
for (const [kind,fail] of Object.entries({
  timeout:()=>{throw Error('network')},unauthorized:()=>({status:401}),rateLimit:()=>({status:429}),
  partial:()=>({status:206}),corrupt:()=>page([{}]),invalid:()=>page([{...speed(1),EndLon:0}]),
  truncated:()=>page([speed(1)]),repeated:()=>page(many),empty:()=>page([]),
  secondPage:u=>u.includes('skip')?{status:500}:page(many)
}))test('retain timestamp, back off and recover after '+kind,async()=>{
  let now=0,broken=false
  const s=cache({secret,now:()=>now,get:async url=>broken?fail(url):page(many.slice(0,400))})
  const good=await s.read('speeds')
  assert.equal(good.count,400)
  broken=true
  now=300000
  assert.equal(await s.read('speeds'),good)
  broken=false
  now+=14999
  assert.equal(await s.read('speeds'),good)
  now++
  assert.equal((await s.read('speeds')).when,now)
})
test('incidents clear only on a successful empty list',async()=>{
  let t=0
  const s=cache({secret,now:()=>t,get:async()=>t===0?page([incident]):t===120000?{status:503}:page([])})
  const r=await s.read('incidents')
  t+=120000
  assert.equal(await s.read('incidents'),r)
  t+=20000
  assert.equal((await s.read('incidents')).count,0)
})
test('untrusted image URL and missing server secret fail closed',async()=>{
  const s=cache({secret,get:async()=>page([{...image,ImageLink:'https://untrusted.invalid/'}])})
  assert.equal(await s.read('cameras'),undefined)
  const blank=cache({get:async()=>page([incident])})
  assert.equal(await blank.read('incidents'),undefined)
  assert.equal(blank.stats.pages,0)
})
const {publicKey,privateKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'})
const pub=publicKey.export({type:'spki',format:'der'})
const allowed=new Set([createHash('sha256').update(pub).digest('hex')])
function headers(time=Date.now()){
  const nonce=randomBytes(16).toString('hex')
  const proof=sign('sha256',Buffer.from(['GET','/v1/incidents',time,nonce].join('\n')),privateKey)
  return {'x-device':pub.toString('base64url'),'x-time':String(time),'x-nonce':nonce,'x-proof':proof.toString('base64url')}
}
test('per-device throttle, signature binding, age, deny by default and replay',()=>{
  const h=headers()
  const a=authorizer(allowed)
  assert.equal(authorizer(new Set())('/v1/incidents',h,'ip'),403)
  assert.equal(a('/v1/speeds',h,'ip'),401)
  assert.equal(a('/v1/incidents',headers(Date.now()-120000),'ip'),401)
  assert.equal(a('/v1/incidents',h,'ip'),200)
  assert.equal(a('/v1/incidents',h,'ip'),401)
  for(let i=0;i<20;i++)assert.equal(a('/v1/incidents',headers(),'ip'),200)
  assert.equal(a('/v1/incidents',headers(),'ip'),429)
})
test('HTTP integration with simulated upstream, conditional GET and fixed paths',async t=>{
  const s=cache({secret,get:async()=>page([incident])})
  const server=service(s,authorizer(allowed)).listen(0,'127.0.0.1')
  t.after(()=>server.close())
  await once(server,'listening')
  const url='http://127.0.0.1:'+server.address().port+'/v1/incidents'
  assert.equal((await fetch(url)).status,401)
  assert.equal((await fetch(url+'?location=private')).status,404)
  assert.equal(s.stats.pages,0)
  const data=await fetch(url,{headers:headers()})
  assert.equal(data.status,200)
  assert.equal((await data.json())[0][4],incident.Message)
  const r=await fetch(url,{headers:{...headers(),'if-none-match':data.headers.get('etag')}})
  assert.equal(r.status,304)
  assert.equal(r.headers.get('X-Accessed'),data.headers.get('X-Accessed'))
  assert.equal(s.stats.pages,1)
})

import {panel} from './admin.mjs'
import {privateAdmin} from './private-admin.mjs'
import {markSeen} from './runner-access.mjs'
import {redis} from './registry.mjs'
import {registry,checkRegistry} from './registry.mjs'
// Single-instance shared cache. Only this process knows the upstream credential.
import {createServer} from 'node:http'
import {createHash, createPublicKey, verify} from 'node:crypto'
import {gzip} from 'node:zlib'
import {promisify} from 'node:util'
import {pathToFileURL} from 'node:url'

const compress = promisify(gzip)
const hash = bytes => createHash('sha256').update(bytes).digest('hex')
const root = 'https://datamall2.mytransport.sg/ltaodataservice/'
export const feeds = new Map([
  ['speeds', ['v4/TrafficSpeedBands', 300000]],
  ['incidents', ['TrafficIncidents', 120000]],
  ['cameras', ['Traffic-Imagesv2', 60000]]
])
function check(condition) { if (!condition) throw Error('Invalid response') }
function number(v, min, max) {
  check((typeof v === 'number' || (typeof v === 'string' && v.trim())) && Number.isFinite(+v) && +v >= min && +v <= max)
  return +v
}
const lat = n => number(n, 1.10, 1.6)
const lon = n => number(n, 103.5, 104.3)
function field(value, max = 200) {
  check(typeof value === 'string' && value.trim().length && value.length <= max)
  return value.trim()
}
function id(value) { return field(typeof value === 'number' ? String(value) : value, 48) }
function normalize(feed, r) {
  if (feed === 'speeds') {
    const band = number(r.SpeedBand, 0, 8)
    const low = band ? number(r.MinimumSpeed, 0, 150) : 0
    const high = band && band < 8 ? number(r.MaximumSpeed, low, 150) : low
    check(Number.isInteger(band) && (band === 0 || (low === (band-1)*10 && high <= low+10)))
    return [id(r.LinkID), field(r.RoadName || 'Unnamed'), number(r.RoadCategory, 0, 99),
      band, low, high, lat(r.StartLat), lon(r.StartLon), lat(r.EndLat), lon(r.EndLon)]
  }
  const position = [lat(r.Latitude), lon(r.Longitude)]
  if (feed === 'incidents') {
    const data = [field(r.Type), ...position, field(r.Message, 1500)]
    return [hash(JSON.stringify(data)).slice(0,24), ...data]
  }
  const link = new URL(field(r.ImageLink, 4096))
  check(link.protocol === 'https:' && !link.username && !link.password && !link.port &&
    (/^dm-traffic-camera-itsc\.s3([.-]ap-southeast-1)?\.amazonaws\.com$/.test(link.hostname) ||
     link.hostname.endsWith('.gov.sg')))
  return [id(r.CameraID), ...position, link.href]
}

export function cache({secret, get = fetch, now = Date.now}) {
  const slots = new Map()
  const stats = {pages:0, failures:0, completed:0, responses:0, bytes:0}
  async function collect(feed, previous) {
    check(secret && feeds.has(feed))
    const records = new Map()
    const start = now()
    const signal = AbortSignal.timeout(180000)
    for (let skip = 0; ; skip += 500) {
      if (skip >= 300000) throw Error('pagination_limit')
      const path = root + feeds.get(feed)[0] + (skip ? '?$skip=' + skip : '')
      stats.pages++
      const reply = await get(path,{signal, redirect:'error',headers:{AccountKey:secret,Accept:'application/json'}})
      if (reply.status !== 200) throw Error('upstream_http_' + reply.status)
      const {value:rows} = await reply.json()
      check(Array.isArray(rows) && rows.length <= 500)
      const before = records.size
      for (const r of rows) {
        const row = normalize(feed,r)
        if (records.has(row[0])) check(JSON.stringify(row) === JSON.stringify(records.get(row[0])))
        else records.set(row[0],row)
      }
      check(rows.length === 0 || records.size > before)
      if (rows.length < 500) break
    }
    check(feed === 'incidents' || records.size > 0)
    if (previous && feed !== 'incidents') check(records.size >= previous.count * 0.90)
    const bytes = Buffer.from(JSON.stringify([...records.values()]))
    check(bytes.length <= 24000000)
    const body = await compress(bytes)
    return {body, when:start, count:records.size, tag:'"' + hash(bytes) + '"'}
  }
  function read(feed) {
    check(feeds.has(feed))
    let slot = slots.get(feed)
    if (!slot) slots.set(feed,slot = {due:0, strikes:0})
    if (slot.loading) return slot.loading
    if (now() < slot.due) return Promise.resolve(slot.snapshot)
    slot.loading = collect(feed,slot.snapshot).then(snapshot => {
      slot.snapshot = snapshot
      slot.strikes = 0
      slot.due = snapshot.when + feeds.get(feed)[1]
      stats.completed++
      return snapshot
    }).catch(error => {
      const reason = /^(pagination_limit|upstream_http_\d{3}|Invalid response)$/.test(error.message) ? error.message : (error.name === 'TimeoutError' ? 'timeout' : 'fetch_or_parse_error')
      console.warn('traffic refresh failed', feed, reason)
      stats.failures++
      slot.due = now() + Math.min(feeds.get(feed)[1], 15000 * 2 ** Math.min(slot.strikes++,5))
      return slot.snapshot
    }).finally(() => { slot.loading = null })
    return slot.loading
  }
  return {read,stats}
}

export function authorizer(allowed, now=Date.now,lookup=null) {
  const replays = new Map(), clients = new Map()
  function limit(id, max) {
    const t = now()
    let rate = clients.get(id)
    if (!rate || t >= rate.end) {
      if (clients.size > 4096) {
        for (const [k,v] of clients) if (v.end <= t) clients.delete(k)
        if (clients.size > 4096) return false
      }
      clients.set(id,rate={count:0,end:t+60000})
    }
    return ++rate.count <= max
  }
  return (path, h, ip) => {
    if (!limit('ip/'+ip,300)) return 429
    try {
      const pub = Buffer.from(h['x-device'],'base64url')
      const fp = hash(pub)
      if (!lookup && !allowed.has(fp)) return 403
      if (!limit(fp,24)) return 429
      const time = h['x-time'], nonce = h['x-nonce']
      check(/^\d{13}$/.test(time) && Math.abs(now()-Number(time)) < 90000 && /^[a-f0-9]{32}$/.test(nonce))
      const pk = createPublicKey({key:pub,type:'spki',format:'der'})
      check(pk.asymmetricKeyDetails?.namedCurve === 'prime256v1')
      const activating=path==='/v1/activate'
      const code=activating?h['x-activation']:null
      const payload=activating?['POST',path,time,nonce,hash(code)]:['GET',path,time,nonce]
      check(verify('sha256',Buffer.from(payload.join('\n')),pk,Buffer.from(h['x-proof'],'base64url')))
      for (const [key,end] of replays) if (end <= now()) replays.delete(key)
      check(!replays.has(fp+nonce))
      replays.set(fp+nonce, now()+180000)
      if(lookup)return lookup(fp,allowed.has(fp),code).then(state=>{
        if(state==='revoked')return 410
        if(state==='invalid')return 422
        if(state==='required')return 403
        return {state}
      }).catch(()=>503)
      return 200
    } catch { return 401 }
  }
}

export function service(store, authorize, handleAdmin=null,handlePrivateAdmin=null) {
  return createServer({maxHeaderSize:4096,requestTimeout:10000},async (req,res) => {
    const end = status => res.writeHead(status).end()
    res.setHeader('cache-control','no-store')
    res.setHeader('Strict-Transport-Security','max-age=31536000')
    res.setHeader('X-Content-Type-Options','nosniff')
    res.setHeader('Referrer-Policy','no-referrer')
    if(handlePrivateAdmin && req.url.startsWith('/v1/private-admin/'))return handlePrivateAdmin(req,res)
    if(handleAdmin && req.url.startsWith('/admin'))return handleAdmin(req,res)
    const activation=req.url==='/v1/activate'
    const registration=req.url==='/v1/registration'
    if (req.method !== (activation?'POST':'GET') || req.headers['transfer-encoding'] || Number(req.headers['content-length'] || 0)) return end(405)
    if (req.url === '/health') return end(204)
    const feed = req.url.match(/^\/v1\/(speeds|incidents|cameras)$/)?.[1]
    if (!feed && !activation && !registration) return end(404)
    const result = await authorize(req.url,req.headers,req.socket.remoteAddress)
    if(result===403 && registration)res.setHeader("X-Registration","required")
    if(result===410 && registration)res.setHeader("X-Registration","revoked")
    if (typeof result==='number' && result!==200)return end(result)
    if(activation||registration){
      if(!result.state)return end(503)
      res.setHeader('X-Registration',result.state)
      return end(204)
    }
    try {
      const item = await store.read(feed)
      if (!item) return end(503)
      res.setHeader('X-Accessed',String(item.when))
      res.setHeader('X-Records',String(item.count))
      res.setHeader('ETag',item.tag)
      if (req.headers['if-none-match'] === item.tag) return end(304)
      store.stats.responses++
      store.stats.bytes += item.body.length
      res.writeHead(200,{'Content-Encoding':'gzip','Content-Type':'application/json','Content-Length':item.body.length})
      res.end(item.body)
    } catch { return end(503) }
  })
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const store = cache({secret:process.env.LTA_ACCOUNT_KEY})
  if (process.argv.includes('--verify')) {
    for (const feed of feeds.keys()) {
      const data = await store.read(feed)
      if (!data) process.exitCode=1
      console.log(feed, data ? {count:data.count,accessed:new Date(data.when).toISOString()} : 'unverified')
    }
  } else {
    const allowed = new Set((process.env.TRAFFIC_ALLOWED_KEYS || '').toLowerCase().split(/[,\s]+/).filter(v=>/^[0-9a-f]{64}$/.test(v)))
    if (!process.env.LTA_ACCOUNT_KEY || !process.env.UPSTASH_REDIS_REST_URL || !process.env.UPSTASH_REDIS_REST_TOKEN) throw Error('Private server configuration required')
    try{await checkRegistry()}catch{console.error('SG911 registry preflight failed');process.exit(1)}
    const lookup=registry(),seen=new Map()
    async function tracked(fp,legacy,code){
      const state=await lookup(fp,legacy,code)
      const now=Date.now()
      if((state==='legacy'||/^\d{13}$/.test(state))&&now-(seen.get(fp)||0)>300000){
        if(seen.size>=4096){
          for(const [id,stamp] of seen)if(now-stamp>=300000)seen.delete(id)
          if(seen.size>=4096)seen.delete(seen.keys().next().value)
        }
        seen.set(fp,now)
        markSeen(redis,fp,state,now).then(ok=>{if(ok!==1)seen.delete(fp)}).catch(()=>seen.delete(fp))
      }
      return state
    }
    service(store,authorizer(allowed,Date.now,tracked),process.env.ADMIN_PANEL_ENABLED==='true'?panel(allowed):null,privateAdmin(allowed,{stats:()=>({...store.stats})})).listen(Number(process.env.PORT || 10000),'0.0.0.0')
    setInterval(()=>console.log('aggregate usage since startup',store.stats), 900000).unref()
  }
}

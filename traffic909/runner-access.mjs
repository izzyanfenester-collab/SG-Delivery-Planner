// Changes apply only to the exact registration shown on the admin phone.
// KEYS = device, date, name, seen, revision. ARGV = operation, legacy, expected revision, new revision.
export const mutateRunner = `
local op=ARGV[1]
local legacy=ARGV[2]=='1'
local state=redis.call('GET',KEYS[1])
if state=='deleted' or (not state and not legacy) then return 'missing' end
local rev=redis.call('GET',KEYS[5]) or state or 'legacy'
if ARGV[3]~='' and rev~=ARGV[3] then return 'stale' end
local function stamp(v) return v and #v==13 and string.match(v,'^%d+$') end
if state and state~='revoked' and not stamp(state) then return 'invalid' end
if op=='delete' then
  -- Old environment allowlists would otherwise silently readmit a removed phone.
  if legacy then redis.call('SET',KEYS[1],'deleted')
  else redis.call('DEL',KEYS[1]) end
  redis.call('DEL',KEYS[2],KEYS[3],KEYS[4],KEYS[5])
  return 'Deleted'
end
if op=='revoke' then
  if state=='revoked' then return 'Revoked' end
  if state then redis.call('SET',KEYS[2],state)
  else redis.call('DEL',KEYS[2]) end
  redis.call('SET',KEYS[1],'revoked')
  redis.call('SET',KEYS[5],ARGV[4])
  return 'Revoked'
end
if op~='unrevoke' or state~='revoked' then return 'stale' end
local date=redis.call('GET',KEYS[2])
if stamp(date) then
  redis.call('SET',KEYS[1],date)
elseif legacy and not date then
  redis.call('DEL',KEYS[1])
else
  return 'invalid'
end
redis.call('SET',KEYS[5],ARGV[4])
if date then return 'Active' end
return 'Legacy'`

// A delayed last-seen write must not bring back metadata after deletion.
const recordSeen = `
local state=redis.call('GET',KEYS[1])
if state==ARGV[1] or (not state and ARGV[1]=='legacy') then
  redis.call('SET',KEYS[2],ARGV[2])
  return 1
end
return 0`
export function markSeen(run,id,state,now){
  return run('EVAL',recordSeen,2,'sg911:device:'+id,'sg911:seen:'+id,state,String(now))
}

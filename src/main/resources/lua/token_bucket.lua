-- 令牌桶限流：桶里最多 capacity 个令牌，每秒补 rate 个；每次请求拿走 1 个，拿不到就拒绝。
-- 整个脚本在 Redis 里一次执行完，"读剩余 → 补令牌 → 扣一个 → 写回"中间不会插进别的请求
-- KEYS[1] 桶的 key；ARGV[1] 容量；ARGV[2] 每秒补充数量。返回 1 = 放行，0 = 拒绝
local capacity = tonumber(ARGV[1])
local rate = tonumber(ARGV[2])

-- 用 Redis 自己的时钟（毫秒）：多台应用服务器各自的时钟可能有偏差，统一用 Redis 的才不会算错
local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(bucket[1]) or capacity   -- 第一次来：桶是满的
local ts = tonumber(bucket[2]) or now

-- 按距离上次请求过去的时间补令牌，最多补满
tokens = math.min(capacity, tokens + (now - ts) / 1000 * rate)

local allowed = 0
if tokens >= 1 then
    tokens = tokens - 1
    allowed = 1
end

redis.call('HSET', KEYS[1], 'tokens', tokens, 'ts', now)
-- 桶从空到满需要 capacity / rate 秒；这段时间没人来，桶就是满的，key 可以删掉省内存
redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / rate * 1000) + 1000)
return allowed
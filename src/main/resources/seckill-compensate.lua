-- 订单消息发送失败时，撤销本次尚未落库的秒杀资格。
-- ARGV[1]：优惠券 ID
-- ARGV[2]：用户 ID
local voucherId = ARGV[1]
local userId = ARGV[2]

local stockKey = 'seckill:stock:' .. voucherId
local orderKey = 'seckill:order:' .. voucherId

-- 只有用户仍在 Redis 资格集合中时才恢复一次库存，避免重复补偿导致超卖。
if redis.call('sismember', orderKey, userId) == 1 then
    redis.call('srem', orderKey, userId)
    redis.call('incrby', stockKey, 1)
    return 1
end

return 0

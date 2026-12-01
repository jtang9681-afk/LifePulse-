-- KEYS[1]：库存 key
-- KEYS[2]：已购买用户 Set 的 key
-- ARGV[1]：当前用户 ID

-- 1. 检查库存（本次测试会提前设置库存）
local stock = tonumber(redis.call('get', KEYS[1]))
if stock <= 0 then
    return 1
end

-- 2. 检查是否重复购买
local bought = redis.call('sismember', KEYS[2], ARGV[1])
if bought == 1 then
    return 2
end

-- 3. 扣减库存
redis.call('decr', KEYS[1])

-- 4. 记录用户已购买
redis.call('sadd', KEYS[2], ARGV[1])

-- 5. 返回资格校验成功
return 0
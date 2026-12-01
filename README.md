# LifePulse 智享生活平台

LifePulse 是基于 Java 17 / Spring Boot 3.5 的生活服务平台后端，覆盖商户查询、优惠券秒杀、探店笔记、关注推送等模块，并集成大模型探店分析与基于 MCP 工具调用的智能客服。

## 技术栈

Java 17、Spring Boot 3.5、MyBatis-Plus、MySQL、Redis、Caffeine、Redisson、Lua、RabbitMQ、Spring Security、JWT、Spring AI、MCP

## 核心模块

### 1. 商户缓存
- 查询链路：`Caffeine 本地缓存 -> Redisson Bloom Filter -> Redis（逻辑过期）-> MySQL 回源`。
- Bloom Filter 拦截不存在的商户 ID，异常时 fail-open 交由数据库判断，避免误伤有效商户。
- 商户更新在事务提交后失效 Caffeine 与 Redis 两级缓存，并延迟二次删除。
- 相关代码：`ShopServiceImpl`、`ShopBloomFilterService`、`CacheClient`、`LocalCacheConfig`。

### 2. 探店分析
- 单篇笔记：调用大模型生成摘要、情感倾向、关键词与商户改进建议。
- 商户汇总：选取最近最多 10 篇笔记生成体验概览、亮点、注意事项，并返回来源笔记 ID。
- 基于商户信息、笔记内容与模型配置计算 SHA-256 指纹，结果缓存于 Redis，输入变化后重新分析。
- 相关代码：`AiService#analyzeBlog`、`AiService#analyzeShop`。

### 3. 智能客服与 MCP
- 模型按需调用白名单 MCP 工具（`find_shop_by_id`、`list_shop_vouchers`），不做固定预查询。
- 后端校验工具名与商户 ID（必须等于当前选中商户），MCP 调用携带内部令牌，单轮对话最多 3 轮工具调用。
- 会话历史以 `userId + conversationId + shopId` 隔离，通过 Redis List + Lua 原子追加与裁剪。
- 相关代码：`AiService#chat`、`OpenAiCompatibleProvider`、`CustomerMcpClient`、`ai-chat-history.lua`。

### 4. 秒杀与并发
- 启动时预热秒杀库存到 Redis；`seckill.lua` 原子完成库存校验与一人一单资格校验。
- 校验通过后通过 RabbitMQ 异步下单；消息发送失败时执行 `seckill-compensate.lua` 回滚 Redis 库存与资格。
- 消费者手动 ACK，基于订单 ID 做幂等校验，并在同一事务中创建订单、扣减数据库库存（`stock > 0` 防超卖）；配置死信队列。
- 相关代码：`VoucherOrderServiceImpl`、`SeckillVoucherListener`、`QueueConfig`。

## 快速启动

### 环境要求
- JDK 17+、Maven 3.9+
- MySQL 8、Redis；RabbitMQ 可选（默认 `RABBITMQ_ENABLED=false` 不启动消费者）

### 初始化数据库
执行 `src/main/resources/db/lifepulse.sql` 创建 `lifepulse` 库表。

### 配置环境变量
所有凭据均通过环境变量注入，不要写入配置文件：

| 环境变量 | 说明 |
| --- | --- |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | MySQL 连接 |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接 |
| `RABBITMQ_ENABLED` / `RABBITMQ_HOST` / `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | RabbitMQ 连接与消费者开关 |
| `JWT_SECRET` | JWT 签名密钥 |
| `DEEPSEEK_API_KEY` | OpenAI 兼容模型 API Key |
| `MCP_INTERNAL_TOKEN` | MCP 内部调用令牌 |

### 启动

```bash
mvn spring-boot:run
```

服务默认监听 `http://localhost:8081`，MCP SSE 端点为 `/mcp`。

## 测试

```bash
mvn test
```

依赖真实大模型或外部服务的集成测试（如 `RealAiMcpIntegrationTest`）需要先配置对应环境变量。

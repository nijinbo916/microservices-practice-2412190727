# 第 11 周 · RabbitMQ 异步消息

> 作业目标：在个人微服务系统中引入 RabbitMQ，用领域事件解耦一个跨服务业务流程。
> 结论先行：**领域事件 `appointment.created`（appointment-service 生产 → doctor-service 消费）已上线并实测通过：
> `message-test.sh` 13 项断言全部通过，创建预约后通知在 1–3 秒内异步到达医生侧，坏消息被正确拒绝。**

## 0. 做了什么

| 项 | 内容 |
|---|---|
| 领域事件 | `appointment.created`（预约创建成功通知），设计见 [`docs/messaging.md`](../../messaging.md) |
| 中间件 | `compose.yaml` 新增 `rabbitmq:4.3.6-management`（AMQP 5672 / 管理台 15672，durable 队列，数据卷持久化） |
| 生产者 | appointment-service：预约落库成功后发布事件；publisher-confirm + returns 回调全部落日志 |
| 消费者 | doctor-service：`@RabbitListener` 消费，落库到医生侧 `doctor_notification` 表，`GET /api/notifications` 可查 |
| 失败处理 | 发布失败只记日志不阻塞预约（best-effort）；坏消息拒绝且不重回队列；消费幂等（eventId 去重） |
| 验证脚本 | `scripts/message-test.sh`：就绪检查 → 触发预约 → 轮询异步结果 → 日志证据 → 坏消息拒绝，13 项断言 |

## 1. 设计领域事件

**场景**：创建预约（appointment-service）落库成功后，医生侧（doctor-service）需要知道"有新预约"。
这是典型的异步解耦：通知晚几秒到达无影响、失败不应阻塞预约主流程——与必须同步的跨服务校验
（远端 404/503 必须中止写入）形成对照。

| 项 | 值 |
|---|---|
| 事件 | `AppointmentCreatedEvent`（eventType = `appointment.created`） |
| 生产者 | appointment-service（`AppointmentEventPublisher`） |
| 消费者 | doctor-service（`AppointmentCreatedListener`） |
| Exchange | `petclinic.appointment.events`（topic，durable） |
| Routing Key | `appointment.created` |
| Queue | `petclinic.doctor.appointment-created.queue`（durable，队名带业务含义） |

**消息 JSON 示例**（事件携带宠物名/医生名快照，消费方无需回调查询）：

```json
{
  "eventId": "3f2b8c1e-7a4d-4f6e-9b2a-8c1d5e6f7a8b",
  "eventType": "appointment.created",
  "appointmentId": 12,
  "petId": 1,
  "petName": "豆豆",
  "doctorId": 1,
  "doctorName": "赵医生",
  "slotStart": "2026-12-01T09:30:00",
  "slotEnd": "2026-12-01T10:00:00",
  "reason": "食欲不振，需要检查",
  "occurredAt": "2026-11-30T13:20:05.123"
}
```

完整设计说明（含拓扑图、失败语义、可靠性表）：[`docs/messaging.md`](../../messaging.md)

**运行命令**：

```bash
cp .env.example .env && docker compose up -d --build
bash scripts/message-test.sh
```

**结果**：见第 3、4 节截图与脚本输出（`docs/homework/week-11/logs/`）。

## 2. 集成 RabbitMQ

**Compose**（`compose.yaml`）：

```yaml
rabbitmq:
  image: rabbitmq:4.3.6-management
  container_name: petclinic-rabbitmq
  environment:
    RABBITMQ_DEFAULT_USER: ${RABBITMQ_USER:-petclinic}
    RABBITMQ_DEFAULT_PASS: ${RABBITMQ_PASSWORD}
  ports:
    - "${RABBITMQ_AMQP_PORT:-5672}:5672"
    - "${RABBITMQ_MGMT_PORT:-15672}:15672"
  healthcheck:
    test: ["CMD-SHELL", "rabbitmq-diagnostics -q ping"]
```

doctor-service / appointment-service 均 `depends_on: rabbitmq: service_healthy`，
连接参数走环境变量（`RABBITMQ_HOST=rabbitmq`，密码只存 `.env`，不入库）。

**生产者**（appointment-service）：

- `RabbitMqConfig`：声明 Topic 交换机 `petclinic.appointment.events`、`Jackson2JsonMessageConverter`；
- `AppointmentEventPublisher.publishAppointmentCreated()`：`convertAndSend` 包 try/catch，
  **发布失败只记 `[mq-publish]` 错误日志，不向业务抛出**——预约已落库，通知是尽力而为；
- `AppointmentService.createAppointment()` 落库后调用发布器，事件携带校验环节已取得的宠物名/医生名快照。

**消费者**（doctor-service）：

- `RabbitMqConfig`：声明 durable 队列 `petclinic.doctor.appointment-created.queue` 并绑定交换机；
- `AppointmentCreatedListener`（`@RabbitListener`）：
  - 消息按 JSON 字符串接收、本地解析（消费方不依赖生产者的类，只有消息契约）；
  - **幂等**：同一 `eventId` 只落一条，重复投递跳过；
  - **失败处理**：解析/落库异常记 `[mq-consume]` 错误日志并抛
    `AmqpRejectAndDontRequeueException`，配合 yml 的
    `listener.simple.default-requeue-rejected: false`，坏消息不重回队列、不会死循环。

**验证方法**：`bash scripts/message-test.sh`（第 4 节），或手动创建一条预约后 1–3 秒内
`curl http://localhost:8082/api/notifications/appointment/{id}` 看到通知记录。

## 3. 可观察证据

三类证据截图见 [`screenshots/`](screenshots/)，原始输出见 [`logs/`](logs/)：

| 证据 | 截图 | 说明 |
|---|---|---|
| 全链路断言 | `01-message-test-all-pass.png` | `message-test.sh` 13 项断言全部通过（就绪 / 发布 / 消费 / 证据 / 坏消息） |
| 生产日志 | `02-producer-confirm.png` | appointment 的 `[mq-publish]` 发布记录与 Broker `[mq-confirm]` 回执 |
| 消费日志 | `03-consumer-reject.png` | doctor 的 `[mq-consume]` 消费记录与坏消息拒绝入库 |
| API 异步结果 | `04-notification-api.png` | `GET /api/notifications` 返回异步落库的通知（含 eventId / 快照 / receivedAt） |
| Broker 状态 | `05-broker-queue.png` | 15672 管理台：队列 durable=True、1 个消费者、ready=0 |
| 事件设计 | `06-event-class.png` | 领域事件 `AppointmentCreatedEvent` 源码（快照字段 + 幂等 eventId） |

**运行命令**：

```bash
bash scripts/message-test.sh                 # 全链路 13 项断言
curl -u $RABBITMQ_USER:$RABBITMQ_PASSWORD http://localhost:15672/api/queues   # 管理台 API
```

**结果**：队列 `petclinic.doctor.appointment-created.queue` 存在且 durable；
创建预约 → 生产日志 `[mq-publish]` → Broker `[mq-confirm]` → 消费日志 `[mq-consume]`
→ `GET /api/notifications/appointment/{id}` 返回通知，全链路 1–3 秒完成。

## 4. 测试

**脚本**：[`scripts/message-test.sh`](../../../scripts/message-test.sh)（可重复执行，13 项断言）：

1. RabbitMQ 就绪：容器 healthy、管理台 API 可达、队列存在且 durable；
2. 触发：网关登录 → 创建预约（随机时段与 reason，不与历史冲突）；
3. 消费：轮询 `GET /api/notifications/appointment/{id}` 至事件到达（最长 30s，实测 1–3s）；
4. 证据：`[mq-publish]` / `[mq-confirm]` / `[mq-consume]` 日志齐全、通知计数变化；
5. **失败处理专项**：向队列直接投递非法 JSON → 消费者记"拒绝入库"日志、队列 `ready=0`
   （坏消息未无限重回队列）。

**运行命令与输出**：

```bash
bash scripts/message-test.sh
# 全部通过：13 项（完整输出见 logs/message-test-output.txt）
```

**结果**：`message-test.sh` 13 项断言全部通过；单元测试层面，
doctor/appointment 既有 17 个用例回归通过（消息为新增行为，不影响原规则）。

## 5. 边界与下一步

- **best-effort 语义**：本版发布失败只落日志、不做本地消息表补偿——主流程与通知解耦后，
  通知丢失需要靠日志发现与手动补发；生产化方向是本地消息表 + 定时补偿。
- **无死信队列**：坏消息直接拒绝丢弃；生产化方向是绑定 DLX 做死信归档。
- **消费幂等按 eventId**：够覆盖本场景（一次预约一个事件）；跨服务Saga 场景还需更完整的幂等表。

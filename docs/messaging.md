# 消息设计：预约创建领域事件（第 11 周 · RabbitMQ）

## 一、场景选择：为什么是「预约创建后通知医生侧」

创建预约（appointment-service）是本项目跨服务交互最重的写流程：
跨服务校验 → 时段冲突检测 → 每日上限 → 落库。落库成功后，**医生侧并不需要同步知道这件事**
——预约流程不该因为"通知失败"而失败，通知也不需要立即被处理，这正是异步解耦的典型场景：

- **同步调用**（校验宠物/医生）保留：校验失败必须阻止写入，语义是"必须成功"。
- **异步事件**（落库后广播）新增：通知只是"锦上添花"，晚几秒到达无影响，失败可重试、可观测。

| 项 | 值 | 说明 |
| --- | --- | --- |
| 事件名称 | `AppointmentCreatedEvent` | 领域事件：一条新预约已创建 |
| 事件类型标记 | `appointment.created` | 消息体里的 `eventType` 字段 |
| 生产者服务 | `appointment-service` | 预约落库成功后发布 |
| 消费者服务 | `doctor-service` | 接收后写入医生侧通知表，并提供查询接口 |
| Exchange | `petclinic.appointment.events` | Topic 类型，durable |
| Routing Key | `appointment.created` | 与 Queue 绑定 |
| Queue | `petclinic.doctor.appointment-created.queue` | durable；队列名带业务含义（医生侧·预约创建通知），不是 test |

队列名、交换机名均以 `petclinic.` 开头标明项目归属；队列名说清"谁消费、消费什么"。

## 二、消息 JSON 示例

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

设计要点：

- `eventId` 为 UUID，消费方可用它做幂等键（本版按 appointmentId 去重）。
- 事件**携带快照字段**（`petName` / `doctorName`）：消费方拿到消息即可展示，不需要反过来回调生产者——否则解耦就白做了。
- 序列化用 Jackson JSON（`Jackson2JsonMessageConverter`），消费方按 `__TypeId__` 头反序列化；即使消费方没有生产者的类，也能按 Map/JSON 读取。

## 三、可靠性与失败处理

| 环节 | 措施 |
| --- | --- |
| 生产者连接确认 | `publisher-confirm-type: correlated`，Broker 回执 `ack`/`nack` 都打日志（`[mq-confirm]` 前缀） |
| 路由失败 | `publisher-returns: true` + ReturnCallback：消息发出去但路由不到队列时打 `[mq-return]` 错误日志 |
| 发布异常 | `convertAndSend` 包 try/catch：**发布失败只记日志，不影响预约结果**——预约已经落库成功，通知是尽力而为（best-effort），这是解耦的语义 |
| 消费失败 | 监听方法整体 try/catch：反序列化/落库异常记 `[mq-consume]` 错误日志并抛 `AmqpRejectAndDontRequeueException`，坏消息不重回队列（避免死循环刷屏） |
| 观测入口 | 消费落库后可通过 `GET /api/notifications` 查询异步结果；RabbitMQ 管理台 15672 可看队列堆积/速率 |

## 四、拓扑

```
appointment-service                          doctor-service
┌──────────────────┐                        ┌────────────────────────┐
│ AppointmentEvent │  publish               │ AppointmentCreated     │
│ Publisher        │ ──────────────▶        │ Listener (@RabbitListe)│
│ (confirm/return  │   Exchange:            │   │ try/catch + 日志   │
│  日志)           │   petclinic.appointment│   ▼                    │
└──────────────────┘   .events (topic)      │ doctor_notification 表 │
                        routing key:        │ GET /api/notifications │
                        appointment.created │                        │
                        └────▶ petclinic.doctor.appointment-created.queue
```

复现命令：

```bash
docker compose up -d rabbitmq           # 起消息中间件（管理台 15672）
bash scripts/message-test.sh            # 触发一次完整 发送 → 消费 → 查询
```

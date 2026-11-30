#!/usr/bin/env bash
# =====================================================================
# 第 11 周 · 异步消息验证脚本（可重复执行）
#
# 覆盖一条完整的发送 → 消费 → 查询链路：
#   1) RabbitMQ 就绪：容器 healthy、管理台 API 可达、队列存在
#   2) 触发：通过网关登录并创建一条新预约（appointment-service 发布事件）
#   3) 消费：轮询 doctor-service GET /api/notifications/appointment/{id} 直到事件到达
#   4) 证据：生产/消费/Broker 确认日志、通知计数变化
#   5) 失败处理：向队列投递一条非法 JSON，确认被拒绝且不重回队列
#
# 用法：仓库根目录下  bash scripts/message-test.sh
# 依赖：栈已启动（docker compose up -d），.env 已存在
# =====================================================================
set -uo pipefail
cd "$(dirname "$0")/.."

set -a; . ./.env; set +a

GW="http://localhost:${GATEWAY_PORT:-8080}"
DOC="http://localhost:${DOCTOR_PORT:-8082}"
MGMT="http://localhost:${RABBITMQ_MGMT_PORT:-15672}"
AUTH="$MGMT/api"   # 管理台 HTTP API

PASS=0; FAIL=0
ok()   { PASS=$((PASS+1)); echo "  [PASS] $1"; }
bad()  { FAIL=$((FAIL+1)); echo "  [FAIL] $1"; FAIL_EXIT=1; }
FAIL_EXIT=0

code() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

echo "=============================================================="
echo " 1) RabbitMQ 就绪"
echo "=============================================================="
[ "$(docker compose ps -q rabbitmq | xargs docker inspect -f '{{.State.Health.Status}}' 2>/dev/null)" = "healthy" ] \
  && ok "rabbitmq 容器 healthy" || bad "rabbitmq 容器不健康"

OV=$(curl -s -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" "$AUTH/overview")
echo "$OV" | grep -q '"rabbitmq_version"' && ok "管理台 API 可达（rabbitmq_version=$(echo "$OV" | grep -o '"rabbitmq_version":"[^"]*"' | head -1 | cut -d'"' -f4)）" \
  || bad "管理台 API 不可达"

QENC=$(python -c "import urllib.parse;print(urllib.parse.quote('petclinic.doctor.appointment-created.queue',safe=''))")
QJSON=$(curl -s -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" "$AUTH/queues/%2F/$QENC")
echo "$QJSON" | grep -q '"name"' && ok "队列 petclinic.doctor.appointment-created.queue 存在（durable=$(echo "$QJSON" | python -c 'import sys,json;print(json.load(sys.stdin)["durable"])')）" \
  || bad "队列不存在"

echo ""
echo "=============================================================="
echo " 2) 触发：登录 → 创建预约（生产者发布事件）"
echo "=============================================================="
TOKEN=$(curl -s -X POST "$GW/api/auth/login" -H 'Content-Type: application/json' \
  -d "{\"username\":\"admin\",\"password\":\"${APP_SEED_PASSWORD}\"}" \
  | python -c 'import sys,json;print(json.load(sys.stdin).get("accessToken",""))')
[ -n "$TOKEN" ] && ok "网关登录取得 token" || bad "登录失败"

START=$(python -c "
import datetime,time
# 用当前纳秒时间戳生成偏移，保证每次运行落在不同的 30 分钟槽，避免与历史预约号源冲突
n=time.time_ns()
days=2+(n//1000)%5
slot=(n//1000000)%180
d=datetime.date.today()+datetime.timedelta(days=days)
t=datetime.datetime.combine(d,datetime.time(9,0))+datetime.timedelta(minutes=slot)
e=t+datetime.timedelta(minutes=30)
print(t.strftime('%Y-%m-%dT%H:%M:%S'),e.strftime('%Y-%m-%dT%H:%M:%S'))")
read -r T1 T2 <<< "$START"
REASON="消息测试-$(date +%H%M%S)-$RANDOM"
RESP=$(curl -s -X POST "$GW/api/appointments" -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" \
  -d "{\"petId\":1,\"doctorId\":1,\"slotStart\":\"$T1\",\"slotEnd\":\"$T2\",\"reason\":\"$REASON\"}")
APPT_ID=$(echo "$RESP" | python -c 'import sys,json;print(json.load(sys.stdin).get("id",""))')
case "$APPT_ID" in ''|*[!0-9]*) bad "创建预约失败：$RESP";; *) ok "预约创建成功 id=$APPT_ID（reason=$REASON）";; esac

echo ""
echo "=============================================================="
echo " 3) 消费：轮询医生侧通知接口（异步结果）"
echo "=============================================================="
GOT=""
for i in $(seq 1 30); do
  GOT=$(curl -s "$DOC/api/notifications/appointment/$APPT_ID")
  echo "$GOT" | grep -q '"eventId"' && break
  sleep 1
done
echo "$GOT" | grep -q '"eventId"' \
  && ok "通知已异步到达（等待 ${i}s）：$(echo "$GOT" | python -c 'import sys,json;d=json.load(sys.stdin);print("eventId="+d["eventId"][:8]+"… petName="+str(d["petName"])+" doctorName="+str(d["doctorName"]))')" \
  || bad "30s 内未消费到事件：$GOT"
echo "$GOT" | grep -q '"appointmentId"' \
  && [ "$(echo "$GOT" | python -c 'import sys,json;print(json.load(sys.stdin)["appointmentId"])')" = "$APPT_ID" ] \
  && ok "通知 appointmentId 与预约一致" || bad "通知内容不匹配"

COUNT=$(curl -s "$DOC/api/notifications/count")
case "$COUNT" in *[!0-9]*|"") bad "通知计数异常：$COUNT";; *) ok "医生侧通知总数 count=$COUNT";; esac

echo ""
echo "=============================================================="
echo " 4) 证据：日志与 Broker 确认"
echo "=============================================================="
docker compose logs appointment-service 2>/dev/null | grep -q "\[mq-publish\] 已发布" \
  && ok "appointment-service 日志含 [mq-publish] 发布记录" || bad "生产日志缺失"
docker compose logs appointment-service 2>/dev/null | grep -q "\[mq-confirm\] Broker 已确认接收" \
  && ok "appointment-service 日志含 Broker confirm 确认" || bad "confirm 日志缺失"
docker compose logs doctor-service 2>/dev/null | grep -q "\[mq-consume\] 已消费" \
  && ok "doctor-service 日志含 [mq-consume] 消费记录" || bad "消费日志缺失"

echo ""
echo "=============================================================="
echo " 5) 失败处理：非法 JSON 直接投进队列 → 应被拒绝且不重回队列"
echo "=============================================================="
BEFORE_RDY=$(curl -s -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" "$AUTH/queues/%2F/$QENC" | python -c 'import sys,json;print(json.load(sys.stdin)["messages_ready"])')
# RabbitMQ 4.x 的队列 publish 路径已移除，改从交换机发布（绑定关系会把消息路由到目标队列）
curl -s -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" -X POST "$AUTH/exchanges/%2F/petclinic.appointment.events/publish" \
  -H 'Content-Type: application/json' \
  -d "{\"payload\":\"{{{not-json\",\"payload_encoding\":\"string\",\"routing_key\":\"appointment.created\",\"properties\":{\"content_type\":\"application/json\",\"delivery_mode\":2}}" >/dev/null
sleep 3
AFTER_LOG=$(docker compose logs doctor-service 2>/dev/null | grep -c "消息不是合法 JSON，拒绝入库")
[ "$AFTER_LOG" -ge 1 ] && ok "坏消息被消费者拒绝（[mq-consume] 拒绝入库 日志 $AFTER_LOG 条）" || bad "未发现拒绝日志"
AFTER_RDY=$(curl -s -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" "$AUTH/queues/%2F/$QENC" | python -c 'import sys,json;print(json.load(sys.stdin)["messages_ready"])')
[ "$AFTER_RDY" = "0" ] && ok "队列 ready=0，坏消息未无限重回队列" || bad "队列 ready=$AFTER_RDY（可能死循环重投）"

echo ""
echo "=============================================================="
[ $FAIL -eq 0 ] && echo " 全部通过：$PASS 项" || echo " 通过 $PASS 项，失败 $FAIL 项"
echo "=============================================================="
exit $FAIL_EXIT

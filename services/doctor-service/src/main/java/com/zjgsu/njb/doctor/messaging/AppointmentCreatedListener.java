package com.zjgsu.njb.doctor.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zjgsu.njb.doctor.domain.DoctorNotification;
import com.zjgsu.njb.doctor.repository.DoctorNotificationRepository;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * appointment.created 事件的消费者（第 11 周 · RabbitMQ）。
 *
 * <p>收到消息后写入医生侧通知表（doctor_notification），可通过
 * {@code GET /api/notifications} 查询——这就是"API 调用后异步结果发生变化"的证据。</p>
 *
 * <p><b>失败处理</b>：整体 try/catch——解析或落库失败记 {@code [mq-consume]} 错误日志；
 * 消息体不合法（解析不出来）抛 {@link AmqpRejectAndDontRequeueException}，
 * 坏消息直接拒绝且不重回队列（yml 里 default-requeue-rejected: false），
 * 避免同一条坏消息无限循环刷屏。</p>
 *
 * <p><b>幂等</b>：同一 eventId 只落一条，重复投递（如消费者重启后消息重发）直接跳过。</p>
 */
@Component
public class AppointmentCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(AppointmentCreatedListener.class);

    /** 队列名带业务含义：医生侧 · 预约创建通知（不用 test 这类无意义名字）。 */
    public static final String QUEUE = "petclinic.doctor.appointment-created.queue";

    private final DoctorNotificationRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public AppointmentCreatedListener(DoctorNotificationRepository repository) {
        this.repository = repository;
    }

    /**
     * 监听方法参数用 String：生产者发的是 JSON（Jackson2JsonMessageConverter），
     * 这里显式按 JSON 解析成本地 DTO——消费方不依赖生产者的类，只有消息契约。
     */
    @RabbitListener(queues = QUEUE)
    @Transactional
    public void onAppointmentCreated(String jsonBody) {
        JsonNode node;
        try {
            node = objectMapper.readTree(jsonBody);
        } catch (Exception parseError) {
            // 坏消息：不是合法 JSON，拒绝且不重回队列
            log.error("[mq-consume] 消息不是合法 JSON，拒绝入库 body={}", jsonBody, parseError);
            throw new AmqpRejectAndDontRequeueException("invalid event json", parseError);
        }

        String eventId = node.path("eventId").asText(null);
        Long appointmentId = node.path("appointmentId").asLong(-1);
        if (eventId == null || appointmentId <= 0) {
            log.error("[mq-consume] 消息缺少 eventId/appointmentId，拒绝入库 body={}", jsonBody);
            throw new AmqpRejectAndDontRequeueException("missing eventId/appointmentId");
        }

        // 幂等：重复投递只处理一次
        if (repository.findByEventId(eventId).isPresent()) {
            log.info("[mq-consume] 事件重复投递，跳过 eventId={} appointmentId={}", eventId, appointmentId);
            return;
        }

        try {
            DoctorNotification notification = new DoctorNotification(
                    eventId,
                    appointmentId,
                    node.path("petId").asLong(),
                    node.path("petName").asText(null),
                    node.path("doctorId").asLong(),
                    node.path("doctorName").asText(null),
                    LocalDateTime.parse(node.path("slotStart").asText(),
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    LocalDateTime.parse(node.path("occurredAt").asText(),
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                    LocalDateTime.now());
            repository.save(notification);
            log.info("[mq-consume] 已消费 appointment.created eventId={} appointmentId={} 宠物[{}] 预约医生[{}] 于 {}",
                    eventId, appointmentId, node.path("petName").asText("-"),
                    node.path("doctorName").asText("-"), notification.getReceivedAt());
        } catch (Exception e) {
            log.error("[mq-consume] 消费落库失败 eventId={} appointmentId={} reason={}",
                    eventId, appointmentId, e.getMessage(), e);
            throw new AmqpRejectAndDontRequeueException("consume failed: " + e.getMessage(), e);
        }
    }
}

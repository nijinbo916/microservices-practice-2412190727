package com.zjgsu.njb.appointment.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 领域事件发布器（第 11 周）：预约落库成功后向 RabbitMQ 发布 appointment.created。
 *
 * <p><b>失败语义（best-effort）</b>：预约已经落库成功，发布失败只记错误日志、
 * 不影响预约结果——通知是异步的锦上添花，不能反过来阻塞主流程。
 * 这正是用消息队列做解耦的意义：主流程与通知的成败互相独立。</p>
 */
@Component
public class AppointmentEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AppointmentEventPublisher.class);

    /** 交换机：Topic 类型，项目内统一以 petclinic. 开头。 */
    public static final String EXCHANGE = "petclinic.appointment.events";
    /** 路由键：与 doctor-service 的通知队列绑定。 */
    public static final String ROUTING_KEY = "appointment.created";

    private final RabbitTemplate rabbitTemplate;

    public AppointmentEventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    /** 发布事件；失败仅记日志，绝不向调用方抛异常。 */
    public void publishAppointmentCreated(AppointmentCreatedEvent event) {
        try {
            rabbitTemplate.convertAndSend(EXCHANGE, ROUTING_KEY, event);
            log.info("[mq-publish] 已发布 {} eventId={} appointmentId={} → exchange={} routingKey={}",
                    event.eventType(), event.eventId(), event.appointmentId(), EXCHANGE, ROUTING_KEY);
        } catch (AmqpException e) {
            // 解耦语义：主流程成功、通知失败，记日志供排查与补偿，不抛出
            log.error("[mq-publish] 发布失败（不影响预约结果）eventId={} appointmentId={} reason={}",
                    event.eventId(), event.appointmentId(), e.getMessage());
        }
    }
}

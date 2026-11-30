package com.zjgsu.njb.appointment.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.zjgsu.njb.appointment.event.AppointmentEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 装配（第 11 周 · 生产者侧）。
 *
 * <ul>
 *   <li>声明 Topic 交换机 {@code petclinic.appointment.events}（durable）；</li>
 *   <li>消息体用 Jackson JSON 序列化（消费方按 JSON 字符串解析，不依赖本服务的类）；</li>
 *   <li>publisher confirm / return 回调全部落日志，Broker 回执 nack 或
 *       消息路由不到队列时在日志里可查（可靠性证据）。</li>
 * </ul>
 *
 * confirm / return 开关由 yml 的 {@code spring.rabbitmq.publisher-confirm-type: correlated}
 * 与 {@code publisher-returns: true} 开启，这里挂回调并显式定义 RabbitTemplate
 * （不用 Boot 4 改了包名的 Customizer 接口，避免版本绑定）。
 */
@Configuration
public class RabbitMqConfig {

    private static final Logger log = LoggerFactory.getLogger(RabbitMqConfig.class);

    @Bean
    public TopicExchange appointmentEventsExchange() {
        // durable 交换机，Broker 重启后仍在
        return new TopicExchange(AppointmentEventPublisher.EXCHANGE, true, false);
    }

    @Bean
    public MessageConverter jacksonMessageConverter() {
        // 事件含 LocalDateTime 字段：显式注册 JavaTimeModule 并关闭时间戳写法，
        // 否则 new 一个默认 mapper 会序列化失败（Failed to convert Message content）。
        // 本服务的 Jackson 自动配置未暴露 ObjectMapper bean，故这里自行构造。
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return new Jackson2JsonMessageConverter(mapper);
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         MessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setMandatory(true); // 路由不到任何队列时触发 ReturnsCallback
        // Broker 确认回调：ack / nack 都记录（correlated 模式）
        template.setConfirmCallback((correlationData, ack, cause) -> {
            if (ack) {
                log.info("[mq-confirm] Broker 已确认接收 correlation={}",
                        correlationData == null ? "-" : correlationData.getId());
            } else {
                log.error("[mq-confirm] Broker 回执 nack correlation={} cause={}",
                        correlationData == null ? "-" : correlationData.getId(), cause);
            }
        });
        // 不可路由回调：消息发出去了但没有任何队列绑上这个 routing key
        template.setReturnsCallback(returned -> log.error(
                "[mq-return] 消息不可路由 exchange={} routingKey={} replyCode={} replyText={}",
                returned.getExchange(), returned.getRoutingKey(),
                returned.getReplyCode(), returned.getReplyText()));
        return template;
    }
}

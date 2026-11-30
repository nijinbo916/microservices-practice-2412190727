package com.zjgsu.njb.doctor.config;

import com.zjgsu.njb.doctor.messaging.AppointmentCreatedListener;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 装配（第 11 周 · 消费者侧）。
 *
 * <p>声明本服务要消费的队列并绑定到生产者的交换机：
 * 队列 durable（Broker 重启不丢），routing key {@code appointment.created}。
 * 交换机如果已由 appointment-service 声明，这里再声明一次是幂等的，谁先启动都能工作。</p>
 */
@Configuration
public class RabbitMqConfig {

    /** 与生产者约定一致的交换机名。 */
    public static final String APPOINTMENT_EVENTS_EXCHANGE = "petclinic.appointment.events";
    /** 与生产者约定一致的路由键。 */
    public static final String APPOINTMENT_CREATED_KEY = "appointment.created";

    @Bean
    public TopicExchange appointmentEventsExchange() {
        return new TopicExchange(APPOINTMENT_EVENTS_EXCHANGE, true, false);
    }

    @Bean
    public Queue appointmentCreatedQueue() {
        // durable 队列，名字带业务含义：医生侧 · 预约创建通知
        return new Queue(AppointmentCreatedListener.QUEUE, true);
    }

    @Bean
    public Binding appointmentCreatedBinding(Queue appointmentCreatedQueue,
                                             TopicExchange appointmentEventsExchange) {
        return BindingBuilder.bind(appointmentCreatedQueue)
                .to(appointmentEventsExchange)
                .with(APPOINTMENT_CREATED_KEY);
    }
}

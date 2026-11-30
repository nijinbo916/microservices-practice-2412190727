package com.zjgsu.njb.appointment.event;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 领域事件：预约创建成功（第 11 周 · RabbitMQ）。
 *
 * <p>事件携带快照字段（petName / doctorName），消费方拿到消息即可展示，
 * 不需要反过来回调生产者查询——否则解耦就白做了。</p>
 *
 * @param eventId       事件唯一标识（UUID），消费方可用于幂等
 * @param eventType     事件类型标记，固定为 {@code appointment.created}
 * @param appointmentId 预约 ID（本服务落库后的主键）
 * @param petId         宠物 ID（逻辑外键，只存 ID 不存副本，名字走快照字段）
 * @param petName       宠物名快照（发布时校验环节已从 pet-service 取得）
 * @param doctorId      医生 ID（逻辑外键）
 * @param doctorName    医生名快照
 * @param slotStart     预约开始时间
 * @param slotEnd       预约结束时间
 * @param reason        预约原因
 * @param occurredAt    事件发生时间（落库成功那一刻）
 */
public record AppointmentCreatedEvent(
        UUID eventId,
        String eventType,
        Long appointmentId,
        Long petId,
        String petName,
        Long doctorId,
        String doctorName,
        LocalDateTime slotStart,
        LocalDateTime slotEnd,
        String reason,
        LocalDateTime occurredAt) {

    public static final String TYPE = "appointment.created";

    public static AppointmentCreatedEvent of(Long appointmentId, Long petId, String petName,
                                             Long doctorId, String doctorName,
                                             LocalDateTime slotStart, LocalDateTime slotEnd,
                                             String reason) {
        return new AppointmentCreatedEvent(UUID.randomUUID(), TYPE, appointmentId,
                petId, petName, doctorId, doctorName, slotStart, slotEnd, reason,
                LocalDateTime.now());
    }
}

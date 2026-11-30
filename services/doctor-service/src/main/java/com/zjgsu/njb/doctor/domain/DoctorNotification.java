package com.zjgsu.njb.doctor.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * 医生侧的预约创建通知（第 11 周）。
 *
 * <p>由 RabbitMQ 消费 appointment.created 事件落库而来：
 * 事件里携带的 petName / doctorName 是生产者的快照，本服务不需要回调对方查询。</p>
 *
 * <p>表由 JPA {@code ddl-auto: update} 自动创建在医生专属库 petclinic_doctor，
 * 与医生主数据同库但职责独立（消息的异步结果）。</p>
 */
@Entity
@Table(name = "doctor_notification")
public class DoctorNotification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 事件唯一标识（UUID），幂等用。 */
    @Column(nullable = false, length = 64, unique = true)
    private String eventId;

    /** 关联的预约 ID（逻辑外键，指向 appointment-service 的库）。 */
    @Column(nullable = false)
    private Long appointmentId;

    @Column(nullable = false)
    private Long petId;

    /** 宠物名快照，来自事件消息。 */
    @Column(length = 100)
    private String petName;

    @Column(nullable = false)
    private Long doctorId;

    /** 医生名快照，来自事件消息。 */
    @Column(length = 100)
    private String doctorName;

    @Column(nullable = false)
    private LocalDateTime slotStart;

    /** 事件发生时间（生产者落库成功那一刻）。 */
    @Column(nullable = false)
    private LocalDateTime occurredAt;

    /** 本服务消费到消息的时间。 */
    @Column(nullable = false)
    private LocalDateTime receivedAt;

    protected DoctorNotification() {
    }

    public DoctorNotification(String eventId, Long appointmentId, Long petId, String petName,
                              Long doctorId, String doctorName,
                              LocalDateTime slotStart, LocalDateTime occurredAt,
                              LocalDateTime receivedAt) {
        this.eventId = eventId;
        this.appointmentId = appointmentId;
        this.petId = petId;
        this.petName = petName;
        this.doctorId = doctorId;
        this.doctorName = doctorName;
        this.slotStart = slotStart;
        this.occurredAt = occurredAt;
        this.receivedAt = receivedAt;
    }

    public Long getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public Long getAppointmentId() {
        return appointmentId;
    }

    public Long getPetId() {
        return petId;
    }

    public String getPetName() {
        return petName;
    }

    public Long getDoctorId() {
        return doctorId;
    }

    public String getDoctorName() {
        return doctorName;
    }

    public LocalDateTime getSlotStart() {
        return slotStart;
    }

    public LocalDateTime getOccurredAt() {
        return occurredAt;
    }

    public LocalDateTime getReceivedAt() {
        return receivedAt;
    }
}

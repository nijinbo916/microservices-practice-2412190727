package com.zjgsu.njb.doctor.repository;

import com.zjgsu.njb.doctor.domain.DoctorNotification;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 医生侧通知的存取（消费 RabbitMQ 事件落库）。 */
public interface DoctorNotificationRepository extends JpaRepository<DoctorNotification, Long> {

    /** 按事件 ID 幂等查询：同一事件重复投递只落一条。 */
    Optional<DoctorNotification> findByEventId(String eventId);

    /** 按预约 ID 查询（测试脚本用它确认异步结果到达）。 */
    Optional<DoctorNotification> findByAppointmentId(Long appointmentId);

    /** 通知列表（按消费时间倒序）。 */
    List<DoctorNotification> findTop20ByOrderByReceivedAtDesc();

    long countByDoctorId(Long doctorId);
}

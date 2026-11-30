package com.zjgsu.njb.doctor.web;

import com.zjgsu.njb.doctor.domain.DoctorNotification;
import com.zjgsu.njb.doctor.repository.DoctorNotificationRepository;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 医生侧通知查询（第 11 周）：异步消费结果的观测入口。
 *
 * <p>预约创建是 appointment-service 的事，通知记录出现在这里 = RabbitMQ
 * 发送和消费整个链路真实发生过。</p>
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final DoctorNotificationRepository repository;

    public NotificationController(DoctorNotificationRepository repository) {
        this.repository = repository;
    }

    /** 最近 20 条通知（按消费时间倒序）。 */
    @GetMapping
    public List<DoctorNotification> list() {
        return repository.findTop20ByOrderByReceivedAtDesc();
    }

    /** 按预约 ID 查：验证某次预约的事件确实被消费了。 */
    @GetMapping("/appointment/{appointmentId}")
    public DoctorNotification byAppointment(@PathVariable Long appointmentId) {
        return repository.findByAppointmentId(appointmentId).orElse(null);
    }

    /** 当前通知总数。 */
    @GetMapping("/count")
    public long count() {
        return repository.count();
    }
}

package com.casms.notification.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.dto.ImpactNotificationAggregateResponse;
import com.casms.notification.dto.NotificationResponse;
import com.casms.notification.entity.ImpactNotificationOutbox;
import com.casms.notification.entity.Notification;
import com.casms.notification.repository.ImpactNotificationOutboxRepository;
import com.casms.notification.repository.NotificationRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseImpactTask;
import com.casms.ship.repository.CruiseImpactTaskRepository;
import com.casms.ship.repository.CruiseRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final ImpactNotificationOutboxRepository outboxRepository;
    private final BookingRepository bookingRepository;
    private final BookingPassengerRepository bookingPassengerRepository;
    private final CruiseRepository cruiseRepository;
    private final CruiseImpactTaskRepository cruiseImpactTaskRepository;
    private final UserRepository userRepository;
    private final NotificationSseHub sseHub;

    @Transactional(readOnly = true)
    public List<NotificationResponse> listMine(CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        return notificationRepository.findByRecipientUserUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public long countUnread(CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        return notificationRepository.countByRecipientUserUserIdAndReadAtIsNull(userId);
    }

    public SseEmitter subscribe(CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        // Never touch JPA/DB inside the SSE controller request thread so OSIV does not hold a Hikari connection open.
        return sseHub.subscribe(userId);
    }

    @Transactional
    public NotificationResponse markRead(UUID notificationId, CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        Notification notification =
                notificationRepository
                        .findByNotificationIdAndRecipientUserUserId(notificationId, userId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Notification", notificationId));
        if (notification.getReadAt() == null) {
            notification.setReadAt(Instant.now());
        }
        NotificationResponse response = toResponse(notificationRepository.save(notification));
        long unread = notificationRepository.countByRecipientUserUserIdAndReadAtIsNull(userId);
        afterCommit(() -> sseHub.publishUnreadCount(userId, unread));
        return response;
    }

    @Transactional
    public long markAllRead(CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        List<Notification> unreadItems = notificationRepository.findByRecipientUserUserIdAndReadAtIsNull(userId);
        if (!unreadItems.isEmpty()) {
            Instant now = Instant.now();
            for (Notification item : unreadItems) {
                item.setReadAt(now);
            }
            notificationRepository.saveAll(unreadItems);
        }
        afterCommit(() -> sseHub.publishUnreadCount(userId, 0L));
        return unreadItems.size();
    }

    @Transactional
    public NotificationResponse notifyUser(
            User recipient, String type, String title, String content, UUID bookingPassengerId) {
        if (recipient == null || recipient.getUserId() == null) return null;
        Notification n = new Notification();
        n.setRecipientUser(recipient);
        n.setBookingPassengerId(bookingPassengerId);
        n.setNotificationType(type);
        n.setTitle(title);
        n.setContent(content);
        Notification saved = notificationRepository.save(n);
        NotificationResponse response = toResponse(saved);
        UUID userId = recipient.getUserId();
        long unread = notificationRepository.countByRecipientUserUserIdAndReadAtIsNull(userId);
        afterCommit(() -> sseHub.publishNotification(userId, response, unread));
        return response;
    }

    @Transactional
    public void notifyRole(
            Role role, String type, String title, String content) {
        if (role == null) return;
        userRepository.findByStatus(UserStatus.ACTIVE).stream()
                .filter(u -> u.hasRole(role))
                .forEach(u -> notifyUser(u, type, title, content, null));
    }

    @Transactional
    public void notifyUserId(UUID userId, String type, String title, String content) {
        if (userId == null) return;
        userRepository.findById(userId).ifPresent(u -> notifyUser(u, type, title, content, null));
    }

    private void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            task.run();
                        }
                    });
        } else {
            task.run();
        }
    }

    /**
     * BE-19: Phát thông báo tác động tới toàn bộ hành khách của chuyến đi bị ảnh hưởng (Outbox
     * Pattern) Đảm bảo tính Idempotent trên từng (eventIdentity, bookingId, notificationType) để
     * chống gửi trùng lặp. Tách bạch rõ giữa "task created" và "customer notified" (chỉ RESOLVED
     * task khi đã phát thành công).
     */
    @Transactional
    public ImpactNotificationAggregateResponse dispatchImpactNotifications(
            UUID cruiseId, String eventIdentity, UUID actorId) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        String effectiveEventIdentity =
                (eventIdentity != null && !eventIdentity.isBlank())
                        ? eventIdentity
                        : "EVT-" + cruise.getCruiseCode() + "-IMPACT-" + System.currentTimeMillis();

        List<Booking> activeBookings =
                bookingRepository.findByCruiseCruiseIdAndBookingStatusNot(
                        cruiseId, BookingStatus.Cancelled);

        // Tìm CruiseImpactTask liên quan nếu có
        CruiseImpactTask notificationTask =
                cruiseImpactTaskRepository
                        .findByCruiseCruiseIdAndCategory(cruiseId, "PASSENGER_NOTIFICATION")
                        .stream()
                        .findFirst()
                        .orElse(null);

        long sentCount = 0;
        for (Booking booking : activeBookings) {
            User recipient = booking.getBookedByUser();
            if (recipient == null) continue;

            String notificationType = "CRUISE_SCHEDULE_CHANGE";
            if (outboxRepository.existsByEventIdentityAndBooking_BookingIdAndNotificationType(
                    effectiveEventIdentity, booking.getBookingId(), notificationType)) {
                // Đã phát thông báo trước đó cho sự kiện này (Idempotent) -> Không gửi trùng
                continue;
            }

            String title =
                    String.format(
                            "[CASMS] Thông báo điều chỉnh chuyến khởi hành %s (%s)",
                            cruise.getCruiseName(), cruise.getCruiseCode());
            String content =
                    String.format(
                            "Kính gửi Quý khách,\n"
                                + "Chuyến khởi hành %s (Mã đặt chỗ: %s) có sự điều chỉnh lịch trình"
                                + " khởi hành sang thời gian mới: %s.\n"
                                + "Quý khách có thể yêu cầu đổi lịch hoặc hoàn tiền theo điều kiện"
                                + " hợp đồng đã ký kết.\n"
                                + "Trân trọng cảm ơn.",
                            cruise.getCruiseName(),
                            booking.getBookingReference(),
                            cruise.getDepartureDatetime());

            // 1. Lưu bản ghi Outbox đáng tin cậy với Channel Semantics rõ ràng
            ImpactNotificationOutbox outbox =
                    ImpactNotificationOutbox.builder()
                            .cruise(cruise)
                            .task(notificationTask)
                            .booking(booking)
                            .recipientUser(recipient)
                            .eventIdentity(effectiveEventIdentity)
                            .notificationType(notificationType)
                            .title(title)
                            .content(content)
                            .status("IN_APP_DELIVERED")
                            .deliveryChannel("IN_APP")
                            .deliverySemantics(
                                    "IN_APP_DELIVERED (Thông báo gửi vào hộp thư trong ứng dụng của"
                                        + " hành khách; phạm vi chính thức in-app only)")
                            .inAppDeliveredAt(Instant.now())
                            .sentAt(Instant.now())
                            .build();

            // 2. Đồng bộ vào bảng Notification để hiển thị cho User
            Notification notif = new Notification();
            notif.setRecipientUser(recipient);
            notif.setNotificationType(notificationType);
            notif.setTitle(title);
            notif.setContent(content);
            Notification saved = notificationRepository.save(notif);
            outbox.setNotification(saved);
            outboxRepository.save(outbox);
            long unread = notificationRepository.countByRecipientUserUserIdAndReadAtIsNull(recipient.getUserId());
            NotificationResponse response = toResponse(saved);
            afterCommit(() -> sseHub.publishNotification(recipient.getUserId(), response, unread));

            sentCount++;
        }

        // Tách bạch rõ rệt: task CREATED != in-app notified != external delivered != ACK
        if (notificationTask != null) {
            long totalBookings = activeBookings.size();
            long totalAck = outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "ACK");
            boolean allAck = totalAck >= totalBookings && totalBookings > 0;

            if (allAck) {
                notificationTask.setStatus("RESOLVED");
                notificationTask.setResolvedAt(Instant.now());
                if (actorId != null) {
                    userRepository.findById(actorId).ifPresent(notificationTask::setResolvedBy);
                }
                notificationTask.setEvidence(
                        String.format(
                                "Toàn bộ %d đơn đặt chỗ đã xác nhận/đọc thông báo (ACK hoàn tất).",
                                totalBookings));
                notificationTask.setResolutionNotes(
                        "Khách hàng đã nhận và xác nhận đầy đủ thông báo tác động.");
            } else {
                notificationTask.setStatus("IN_PROGRESS");
                notificationTask.setEvidence(
                        String.format(
                                "Đã phát %d thông báo in-app (IN_APP_DELIVERED). Kênh: IN_APP"
                                    + " (in-app only). Đang chờ hành khách xác nhận đọc (ACK:"
                                    + " %d/%d).",
                                sentCount, totalAck, totalBookings));
                notificationTask.setResolutionNotes(
                        "Thông báo tác động đã được đưa vào hộp thư In-App; chưa hoàn tất ACK từ"
                            + " khách hàng.");
            }
            cruiseImpactTaskRepository.save(notificationTask);
        }

        log.info(
                "Dispatched {} impact notifications for cruise {}",
                sentCount,
                cruise.getCruiseCode());
        return getImpactAggregate(cruiseId);
    }

    /**
     * BE-19 / BE-H15: Thống kê tổng hợp trạng thái phát thông báo tác động (Safe Aggregate, không
     * để lộ PII)
     */
    @Transactional(readOnly = true)
    public ImpactNotificationAggregateResponse getImpactAggregate(UUID cruiseId) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        long totalBookings =
                bookingRepository.countByCruiseCruiseIdAndBookingStatus(
                                cruiseId, BookingStatus.Confirmed)
                        + bookingRepository.countByCruiseCruiseIdAndBookingStatus(
                                cruiseId, BookingStatus.Draft);
        long totalPassengers = bookingPassengerRepository.countActivePassengersByCruiseId(cruiseId);

        long inAppDeliveredCount =
                outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "IN_APP_DELIVERED");
        long sentCount =
                outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "SENT")
                        + inAppDeliveredCount;
        long pendingCount = outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "PENDING");
        long failedCount = outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "FAILED");
        long ackCount = outboxRepository.countByCruise_CruiseIdAndStatus(cruiseId, "ACK");

        String deliveryStatus;
        if (sentCount == 0 && ackCount == 0) {
            deliveryStatus = "NOT_STARTED";
        } else if (pendingCount > 0 || (sentCount + ackCount < totalBookings)) {
            deliveryStatus = "IN_PROGRESS";
        } else {
            deliveryStatus = "COMPLETED";
        }

        Instant lastDispatched =
                outboxRepository.findByCruise_CruiseId(cruiseId).stream()
                        .map(ImpactNotificationOutbox::getSentAt)
                        .filter(Objects::nonNull)
                        .max(Instant::compareTo)
                        .orElse(null);

        return ImpactNotificationAggregateResponse.builder()
                .cruiseId(cruise.getCruiseId())
                .cruiseCode(cruise.getCruiseCode())
                .totalImpactedBookings(totalBookings)
                .totalImpactedPassengers(totalPassengers)
                .notificationsSentCount(sentCount)
                .inAppDeliveredCount(inAppDeliveredCount)
                .notificationsPendingCount(pendingCount)
                .notificationsFailedCount(failedCount)
                .notificationsAcknowledgedCount(ackCount)
                .deliveryStatus(deliveryStatus)
                .deliveryChannel("IN_APP")
                .deliverySemantics(
                        "Phạm vi chính thức gửi thông báo In-App. Ghi nhận thành công khi bản ghi"
                            + " Notification được lưu vào hệ thống.")
                .lastDispatchedAt(lastDispatched)
                .build();
    }

    /** BE-19 / BE-H15: Khách hàng xác nhận đã nhận/đọc thông báo tác động (ACK) */
    @Transactional
    public NotificationResponse acknowledgeNotification(
            UUID notificationId, CasmsPrincipal principal) {
        UUID userId = requireUserId(principal);
        Notification notification =
                notificationRepository
                        .findByNotificationIdAndRecipientUserUserId(notificationId, userId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Notification", notificationId));
        Instant now = Instant.now();
        if (notification.getReadAt() == null) {
            notification.setReadAt(now);
            notificationRepository.save(notification);
            long unread = notificationRepository.countByRecipientUserUserIdAndReadAtIsNull(userId);
            afterCommit(() -> sseHub.publishUnreadCount(userId, unread));
        }

        // Cập nhật ACK vào Outbox nếu tương ứng
        List<ImpactNotificationOutbox> outboxes =
                outboxRepository.findByNotification_NotificationIdAndRecipientUser_UserId(notificationId, userId)
                        .filter(outbox -> outbox.getAcknowledgedAt() == null)
                        .stream().toList();
        for (ImpactNotificationOutbox o : outboxes) {
            o.setStatus("ACK");
            o.setAcknowledgedAt(now);
            outboxRepository.save(o);
        }

        // Tự động chuyển task sang RESOLVED nếu tất cả đơn đặt chỗ liên quan đã ACK
        outboxes.stream()
                .map(ImpactNotificationOutbox::getTask)
                .filter(Objects::nonNull)
                .distinct()
                .forEach(
                        task -> {
                            long remainingUnack =
                                    outboxRepository.countByCruise_CruiseIdAndStatus(
                                                    task.getCruise().getCruiseId(),
                                                    "IN_APP_DELIVERED")
                                            + outboxRepository.countByCruise_CruiseIdAndStatus(
                                                    task.getCruise().getCruiseId(), "SENT");
                            if (remainingUnack == 0) {
                                task.setStatus("RESOLVED");
                                task.setResolvedAt(now);
                                task.setEvidence(
                                        "Tất cả hành khách đã xác nhận đọc thông báo (ACK hoàn"
                                            + " tất).");
                                cruiseImpactTaskRepository.save(task);
                            }
                        });

        return toResponse(notification);
    }

    private NotificationResponse toResponse(Notification notification) {
        return new NotificationResponse(
                notification.getNotificationId(),
                notification.getBookingPassengerId(),
                notification.getNotificationType(),
                notification.getTitle(),
                notification.getContent(),
                notification.getCreatedAt(),
                notification.getReadAt());
    }

    private UUID requireUserId(CasmsPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required");
        }
        return principal.getUserId();
    }
}

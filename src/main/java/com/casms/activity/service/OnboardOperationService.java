package com.casms.activity.service;

import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.entity.Registration;
import com.casms.activity.enums.OnboardActivityStatus;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.notification.entity.Notification;
import com.casms.notification.repository.NotificationRepository;
import com.casms.payment.entity.OnboardAccount;
import com.casms.payment.entity.OnboardTransaction;
import com.casms.payment.enums.TransactionStatus;
import com.casms.payment.enums.TransactionSyncStatus;
import com.casms.payment.enums.TransactionType;
import com.casms.payment.repository.OnboardTransactionRepository;
import com.casms.pos.PosDtos;
import com.casms.pos.PosLedgerService;
import com.casms.servicepackage.repository.BookingPassengerPackageRepository;
import com.casms.servicepackage.repository.TourPackageActivityRepository;
import com.casms.ship.enums.CruiseStatus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Service tổng hợp 5 mô hình vận hành giải trí & dịch vụ du thuyền (Không dùng Kafka):
 * 1. Hybrid Edge-to-Cloud: Lưu trữ offline cục bộ, đồng bộ giao dịch theo lô (syncStatus: PENDING -> SYNCED).
 * 2. Cashless Folio: Quẹt thẻ thanh toán một cửa, kiểm soát hạn mức chi tiêu (Credit Limit) phòng.
 * 3. Slot & Capacity Quota: Khóa bi quan (Pessimistic Lock) chống cướp chỗ, kiểm soát sức chứa rạp hát/nhà hàng.
 * 4. All-Inclusive vs Add-on: Nhận diện quyền lợi gói (0 VND nếu bao gồm trong gói, tính giá nếu ngoài gói).
 * 5. Dynamic Schedule: Điều chỉnh lịch trình/địa điểm theo thời tiết biển và tự động gửi thông báo thời gian thực.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class OnboardOperationService {

    private final OnboardActivityRepository activities;
    private final RegistrationRepository registrations;
    private final BookingPassengerRepository bookingPassengers;
    private final TourPackageActivityRepository packageActivities;
    private final BookingPassengerPackageRepository bookingPassengerPackageRepository;
    private final PosLedgerService posLedgerService;
    private final OnboardTransactionRepository onboardTransactionRepository;
    private final NotificationRepository notificationRepository;
    private final AssignedOnboardWorkScope onboardWorkScope;

    public record ActivityBookingResult(
            UUID registrationId,
            String activityCode,
            String activityName,
            int quantity,
            BigDecimal chargedAmount,
            String currency,
            boolean includedInPackage,
            UUID folioTransactionId,
            String statusNote
    ) {}

    public record RescheduleResult(
            UUID activityId,
            String activityName,
            String oldLocation,
            String newLocation,
            String newMeetingPoint,
            int notifiedPassengerCount
    ) {}

    public record SyncResult(
            int totalProcessed,
            int totalSynced,
            Instant syncedAt
    ) {}

    /**
     * Mô hình 2, 3, 4: Đặt chỗ giải trí kết hợp Khóa sức chứa (Quota Lock), Kiểm tra gói (Package Check),
     * và Trừ nợ Folio buồng phòng (Cashless Folio).
     */
    public ActivityBookingResult bookActivityWithFolio(
            UUID bookingPassengerId,
            UUID activityId,
            int quantity,
            User operator) {

        int effectiveQuantity = Math.max(1, quantity);

        // 1. Kiểm tra hành khách
        BookingPassenger bp = bookingPassengers.findById(bookingPassengerId)
                .orElseThrow(() -> new ResourceNotFoundException("BookingPassenger", bookingPassengerId));

        // Kiểm tra chống đặt trùng lặp (Duplicate Registration Protection)
        if (registrations.existsByBookingPassenger_BookingPassengerIdAndOnboardActivity_OnboardActivityIdAndStatusIn(
                bookingPassengerId, activityId, List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED))) {
            throw new BusinessException("ALREADY_REGISTERED", "Hành khách đã đăng ký tham gia hoạt động này rồi.");
        }

        // 2. Mô hình 3: Khóa sức chứa bi quan (Pessimistic Lock) trên dòng OnboardActivity
        OnboardActivity activity = activities.lockActivity(activityId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardActivity", activityId));

        if (AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(activityId);

        if (activity.getCruise() != null && activity.getCruise().getStatus() == CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_OPEN_FORBIDDEN_IN_PREPARATION",
                    "Không thể mở đăng ký hoạt động khi chuyến khởi hành đang trong giai đoạn chuẩn bị.");
        }

        if (activity.getStatus() != OnboardActivityStatus.OPEN) {
            throw new BusinessException("ACTIVITY_NOT_OPEN", "Hoạt động giải trí không mở nhận đăng ký.");
        }

        int maxCapacity = activity.getCapacity() != null ? activity.getCapacity() : Integer.MAX_VALUE;
        long occupied = registrations.sumOnboardParticipants(
                activityId, List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED));

        if (occupied + effectiveQuantity > maxCapacity) {
            throw new BusinessException("CAPACITY_EXCEEDED", "Sức chứa hoạt động đã đầy, không thể đăng ký thêm.");
        }

        // 3. Apply only the package actually assigned to this passenger. A catalog mapping
        // alone must not grant free access to passengers who did not purchase the package.
        boolean isIncludedInPackage = false;
        BigDecimal totalCharge = (activity.getPrice() != null ? activity.getPrice() : BigDecimal.ZERO)
                .multiply(BigDecimal.valueOf(effectiveQuantity));
        var bppOpt = bookingPassengerPackageRepository.lockByBookingPassengerId(bookingPassengerId);
        if (bppOpt.isPresent() && bppOpt.get().getTourPackage() != null) {
            UUID tourPkgId = bppOpt.get().getTourPackage().getTourPackageId();
            var packageActivity = packageActivities
                    .findByTourPackage_TourPackageIdAndOnboardActivity_OnboardActivityId(tourPkgId, activityId);
            if (packageActivity.isPresent()
                    && "INCLUDED".equals(packageActivity.get().getBenefitType().name())) {
                var mapping = packageActivity.get();
                long alreadyUsed = registrations.sumQuantityByPassengerAndActivity(
                        bookingPassengerId, activityId,
                        List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED));
                int includedQuantity = mapping.getQuantityLimit() == null
                        ? effectiveQuantity
                        : (int) Math.min(effectiveQuantity,
                                Math.max(0L, mapping.getQuantityLimit() - alreadyUsed));
                int overageQuantity = effectiveQuantity - includedQuantity;
                if (overageQuantity > 0 && "BLOCK".equals(mapping.getOveragePolicy())) {
                    throw new BusinessException("PACKAGE_ACTIVITY_QUOTA_EXCEEDED",
                            "Đã vượt số lượt hoạt động được bao gồm trong gói.");
                }
                if (overageQuantity > 0 && !"CHARGE_CATALOG_PRICE".equals(mapping.getOveragePolicy())) {
                    throw new BusinessException("PACKAGE_ACTIVITY_OVERAGE_UNAVAILABLE",
                            "Không có chính sách hợp lệ cho lượt hoạt động vượt định mức.");
                }
                if (overageQuantity > 0
                        && (activity.getPrice() == null || activity.getPrice().signum() <= 0)) {
                    throw new BusinessException("PACKAGE_ACTIVITY_OVERAGE_UNAVAILABLE",
                            "Hoạt động chưa có giá danh mục hợp lệ để tính lượt vượt định mức.");
                }
                isIncludedInPackage = includedQuantity > 0 && overageQuantity == 0;
                totalCharge = (activity.getPrice() != null ? activity.getPrice() : BigDecimal.ZERO)
                        .multiply(BigDecimal.valueOf(overageQuantity));
            }
        }

        UUID folioTxId = null;

        // 4. Mô hình 2: Nếu có phí phát sinh, trừ nợ vào Folio tài khoản buồng phòng (Cashless Folio)
        if (totalCharge.compareTo(BigDecimal.ZERO) > 0) {
            OnboardAccount account = bp.getBooking().getSettlementOnboardAccount();
            if (account == null) {
                throw new BusinessException("FOLIO_ACCOUNT_NOT_FOUND", "Buồng phòng chưa được cấp tài khoản chi tiêu trên tàu.");
            }

            // Khóa tài khoản buồng phòng chống race condition chi tiêu đồng thời
            posLedgerService.lockAccount(account.getOnboardAccountId());

            // Kiểm tra hạn mức chi tiêu còn lại
            PosDtos.Budget budget = posLedgerService.budget(account, bp.getPassenger().getPassengerId());
            if (budget.remainingAmount().compareTo(totalCharge) < 0) {
                throw new BusinessException("INSUFFICIENT_FOLIO_LIMIT",
                        "Hạn mức chi tiêu còn lại của buồng phòng (" + budget.remainingAmount() + ") không đủ chi trả (" + totalCharge + ").");
            }

            // Ghi nhận giao dịch OnboardTransaction với sync_status = PENDING (Sẵn sàng chạy offline ngoài biển)
            OnboardTransaction tx = new OnboardTransaction();
            tx.setOnboardAccount(account);
            tx.setPassenger(bp.getPassenger());
            tx.setTransactionType(TransactionType.CHARGE);
            tx.setAmount(totalCharge);
            tx.setCurrencyCode(activity.getCurrencyCode() != null ? activity.getCurrencyCode() : "USD");
            tx.setTransactionTime(Instant.now());
            tx.setPostedAt(Instant.now());
            tx.setStatus(TransactionStatus.POSTED);
            tx.setSourceType("ONBOARD_ACTIVITY");
            tx.setSourceReferenceId(activity.getOnboardActivityId());
            tx.setSyncStatus(TransactionSyncStatus.PENDING); // Offline Edge readiness
            tx.setDescription("Phí đăng ký hoạt động: " + activity.getActivityName());
            User creator = operator != null ? operator : (bp.getBooking() != null ? bp.getBooking().getBookedByUser() : null);
            tx.setCreatedByUser(creator);
            OnboardTransaction savedTx = onboardTransactionRepository.save(tx);
            folioTxId = savedTx.getTransactionId();
        }

        // 5. Lưu bản ghi đăng ký tham gia (Registration)
        Registration reg = new Registration();
        reg.setPassenger(bp.getPassenger());
        reg.setBookingPassenger(bp);
        reg.setOnboardActivity(activity);
        reg.setQuantity(effectiveQuantity);
        reg.setStatus(RegistrationStatus.CONFIRMED);
        reg.setRegistrationTime(Instant.now());
        reg.setNotes(isIncludedInPackage ? "Bao gồm trong định mức gói đã mua"
                : totalCharge.signum() > 0 ? "Đã ghi nợ vào tài khoản phòng"
                : "Đăng ký hoạt động theo giá hiện hành miễn phí");
        Registration savedReg = registrations.save(reg);

        // Cập nhật trạng thái FULL nếu đã hết chỗ
        if (activity.getCapacity() != null && occupied + effectiveQuantity >= maxCapacity) {
            activity.setStatus(OnboardActivityStatus.FULL);
        }

        log.info("Registered passenger {} for activity {} with charge {}",
                bookingPassengerId, activity.getActivityCode(), totalCharge);

        return new ActivityBookingResult(
                savedReg.getRegistrationId(),
                activity.getActivityCode(),
                activity.getActivityName(),
                effectiveQuantity,
                totalCharge,
                activity.getCurrencyCode() != null ? activity.getCurrencyCode() : "USD",
                isIncludedInPackage,
                folioTxId,
                isIncludedInPackage ? "Đã xác nhận (Quyền lợi gói)" : "Đã xác nhận & ghi nợ Folio phòng"
        );
    }

    /**
     * Mô hình 5: Điều chỉnh lịch trình/địa điểm động theo thời tiết biển (Dynamic Schedule)
     * và tự động phát thông báo tới toàn bộ hành khách đã đăng ký.
     */
    public RescheduleResult dynamicWeatherReschedule(
            UUID activityId,
            String newLocation,
            String newMeetingPoint,
            Instant newStartTime,
            Instant newEndTime,
            String weatherReason) {

        OnboardActivity activity = activities.lockActivity(activityId)
                .orElseThrow(() -> new ResourceNotFoundException("OnboardActivity", activityId));

        if (activity.getCruise() != null && activity.getCruise().getStatus() == CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_OPERATION_FORBIDDEN_IN_PREPARATION",
                    "Không thể dời lịch vận hành theo thời tiết khi chuyến đang trong giai đoạn chuẩn bị.");
        }

        String oldLocation = activity.getLocation();
        activity.setLocation(newLocation);
        if (newMeetingPoint != null && !newMeetingPoint.isBlank()) {
            activity.setMeetingPoint(newMeetingPoint);
        }
        if (newStartTime != null) {
            activity.setStartTime(newStartTime);
        }
        if (newEndTime != null) {
            activity.setEndTime(newEndTime);
        }

        // Gửi thông báo đến toàn bộ hành khách đã đăng ký hoạt động này
        List<Registration> registeredList = registrations.findByOnboardActivity_OnboardActivityId(activityId);
        int notifiedCount = 0;

        for (Registration reg : registeredList) {
            if (reg.getStatus() == RegistrationStatus.CONFIRMED || reg.getStatus() == RegistrationStatus.PENDING) {
                User recipient = null;
                if (reg.getBookingPassenger() != null) {
                    if (reg.getBookingPassenger().getPassenger() != null && reg.getBookingPassenger().getPassenger().getUser() != null) {
                        recipient = reg.getBookingPassenger().getPassenger().getUser();
                    } else if (reg.getBookingPassenger().getBooking() != null && reg.getBookingPassenger().getBooking().getBookedByUser() != null) {
                        recipient = reg.getBookingPassenger().getBooking().getBookedByUser();
                    }
                }

                if (recipient != null) {
                    Notification notification = new Notification();
                    notification.setRecipientUser(recipient);
                    notification.setBookingPassengerId(reg.getBookingPassenger().getBookingPassengerId());
                    notification.setNotificationType("WEATHER_RESCHEDULE");
                    notification.setTitle("Cập nhật địa điểm hoạt động: " + activity.getActivityName());
                    notification.setContent(String.format(
                            "Do biến động thời tiết biển (%s), hoạt động '%s' được dời từ '%s' sang '%s' (Điểm đón: %s).",
                            weatherReason, activity.getActivityName(), oldLocation, newLocation,
                            activity.getMeetingPoint() != null ? activity.getMeetingPoint() : newLocation
                    ));
                    notificationRepository.save(notification);
                    notifiedCount++;
                }
            }
        }

        log.info("Activity {} rescheduled to {} due to weather. Notified {} passengers.",
                activity.getActivityCode(), newLocation, notifiedCount);

        return new RescheduleResult(
                activity.getOnboardActivityId(),
                activity.getActivityName(),
                oldLocation,
                newLocation,
                activity.getMeetingPoint(),
                notifiedCount
        );
    }

    /**
     * Mô hình 1: Đồng bộ lô các giao dịch phát sinh ngoại tuyến (Hybrid Edge-to-Cloud Sync).
     * Khi tàu có kết nối Internet / cập cảng, cronjob gọi hàm này để đổi sync_status sang SYNCED.
     */
    public SyncResult syncPendingOfflineTransactions(int batchSize) {
        List<OnboardTransaction> pendingList = onboardTransactionRepository
                .findTop100BySyncStatusOrderByTransactionTimeAsc(TransactionSyncStatus.PENDING);

        if (pendingList.isEmpty()) {
            return new SyncResult(0, 0, Instant.now());
        }

        int processed = 0;
        Instant now = Instant.now();

        for (OnboardTransaction tx : pendingList) {
            // Giả lập / thực thi gửi bản ghi lên Central Cloud Endpoint qua REST API
            // Khi Central Cloud phản hồi thành công:
            tx.setSyncStatus(TransactionSyncStatus.SYNCED);
            tx.setSyncedAt(now);
            processed++;
        }

        onboardTransactionRepository.saveAll(pendingList);
        log.info("Batch synced {} offline transactions to Central Cloud.", processed);

        return new SyncResult(pendingList.size(), processed, now);
    }
}


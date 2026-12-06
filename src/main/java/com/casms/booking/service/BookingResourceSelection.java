package com.casms.booking.service;

import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.UUID;

record BookingResourceSelection(
        UUID cabinId,
        UUID tourPackageId,
        CabinSelectionMode mode,
        String groupKey,
        UUID offerId,
        UUID priceRevisionId,
        UUID servicePackageId,
        Long servicePackageRevision,
        String packageVoucherCode,
        UUID optionalInsuranceSelectionId) {

    BookingResourceSelection(UUID cabinId, UUID tourPackageId, CabinSelectionMode mode,
                             String groupKey, UUID offerId, UUID priceRevisionId) {
        this(cabinId, tourPackageId, mode, groupKey, offerId, priceRevisionId, null, null, null, null);
    }

    static String normalizeVoucher(String code) {
        if (code == null) return null;
        String trimmed = code.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    static BookingResourceSelection from(PassengerQuoteItem item) {
        return new BookingResourceSelection(
                item.getCabinId(), item.getTourPackageId(),
                item.getCabinSelectionMode(), item.getCabinGroupKey(),
                item.getFarePackageOfferId(), item.getFarePackagePriceRevisionId(),
                item.getServicePackageId(), item.getServicePackageRevision(),
                normalizeVoucher(item.getPackageVoucherCode()),
                item.getOptionalInsuranceSelectionId());
    }

    static BookingResourceSelection from(PassengerBookingItemRequest item) {
        return new BookingResourceSelection(
                item.getCabinId(), item.getTourPackageId(),
                item.getCabinSelectionMode(), item.getCabinGroupKey(),
                item.getFarePackageOfferId(), item.getFarePackagePriceRevisionId(),
                item.getServicePackageId(), item.getServicePackageRevision(),
                normalizeVoucher(item.getPackageVoucherCode()),
                item.getOptionalInsuranceSelectionId());
    }

    static BookingResourceSelection from(QuoteLineItem line) {
        var fare = line.getFareSelection();
        return new BookingResourceSelection(
                line.getCabinId(), line.getTourPackageId(),
                line.getCabinSelectionMode(), line.getCabinGroupKey(),
                fare == null ? null : fare.offerId(), fare == null ? null : fare.priceRevisionId(),
                line.getServicePackageId(), line.getServicePackageRevision(),
                normalizeVoucher(line.getServicePackageVoucherCode()),
                line.getOptionalInsuranceSelectionId());
    }

    /** Key ignoring nullable request-side servicePackageRevision for flexible revision check. */
    BookingResourceSelection matchKey() {
        return new BookingResourceSelection(
                cabinId, tourPackageId, mode, groupKey, offerId, priceRevisionId,
                servicePackageId, null, normalizeVoucher(packageVoucherCode), optionalInsuranceSelectionId);
    }

    BookingResourceSelection validate(boolean unified) {
        if (servicePackageId != null || servicePackageRevision != null || packageVoucherCode != null
                || optionalInsuranceSelectionId != null) {
            throw invalid("FARE_SELECTION_NOT_SUPPORTED",
                    "Gói dịch vụ V3 và bảo hiểm bổ sung chỉ áp dụng trên luồng đặt phòng độc lập V3.");
        }
        if (!unified) {
            if (offerId != null || priceRevisionId != null || mode != null || groupKey != null)
                throw invalid("FARE_SELECTION_NOT_SUPPORTED", "Chuyến khởi hành không bán gói du thuyền theo báo giá này.");
            if (cabinId == null)
                throw invalid("CABIN_ID_REQUIRED", "Thông tin phòng của hành khách không được để trống.");
            return this;
        }
        if (offerId == null || priceRevisionId == null || mode == null || tourPackageId != null)
            throw invalid("FARE_SELECTION_REQUIRED", "Chọn gói du thuyền, phiên bản giá và cách nhận cabin.");
        if ((mode == CabinSelectionMode.PHYSICAL_CABIN) != (cabinId != null))
            throw invalid("FARE_CABIN_MODE_MISMATCH", "Cabin đã chọn không khớp cách nhận cabin.");
        String group = groupKey == null ? "" : groupKey.trim();
        if (group.length() > 100)
            throw invalid("FARE_CABIN_GROUP_INVALID", "Nhóm cabin không hợp lệ.");
        if (group.isEmpty())
            group = mode == CabinSelectionMode.CATEGORY_HOLD ? "BOOKING_GROUP" : "CABIN:" + cabinId;
        return new BookingResourceSelection(cabinId, null, mode, group, offerId, priceRevisionId);
    }

    BookingResourceSelection validateCabinOnly(boolean unified) {
        if (!unified || cabinId == null || tourPackageId != null || offerId != null || priceRevisionId != null
                || (mode != null && mode != CabinSelectionMode.PHYSICAL_CABIN)
                || (groupKey != null && !groupKey.isBlank() && !("CABIN:" + cabinId).equals(groupKey))) {
            throw invalid("CABIN_ONLY_SELECTION_INVALID",
                    "Chỉ chọn cabin vật lý, không kèm gói fare cũ hoặc nhóm khác với cabin.");
        }
        String normVoucher = normalizeVoucher(packageVoucherCode);
        if (servicePackageId == null && (servicePackageRevision != null || normVoucher != null)) {
            throw invalid("CABIN_ONLY_SELECTION_INVALID",
                    "Không thể truyền phiên bản gói hoặc mã ưu đãi khi chưa chọn gói dịch vụ.");
        }
        return new BookingResourceSelection(
                cabinId, null, CabinSelectionMode.PHYSICAL_CABIN, "CABIN:" + cabinId, null, null,
                servicePackageId, servicePackageRevision, normVoucher, optionalInsuranceSelectionId);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(HttpStatus.BAD_REQUEST, code, message);
    }
}

package com.casms.ship.dto.response;

import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Data
@Schema(description = "Thông tin chi tiết chuyến khởi hành du thuyền (Cruise)")
public class CruiseResponse {
    private String saleCurrency;
    private Integer expectedPassengerCount;

    @JsonProperty(value = "expectedPassengers", access = JsonProperty.Access.READ_ONLY)
    public Integer getExpectedPassengers() { return expectedPassengerCount; }

    @Schema(
            description = "ID chuyến khởi hành (UUID)",
            example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID cruiseId;

    @Schema(description = "Mã chuyến khởi hành do hệ thống cấp", example = "CR-0001")
    private String cruiseCode;

    @Schema(description = "Tên chuyến khởi hành", example = "Hải trình khám phá Vịnh Hạ Long 3N2Đ")
    private String cruiseName;

    @Schema(description = "ID của tàu được gán", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID shipId;

    @Schema(description = "Tên của tàu được gán", example = "Ocean Voyager")
    private String shipName;

    @Schema(description = "Mã của tàu được gán", example = "SH-0001")
    private String shipCode;

    @Schema(description = "Loại chuyến khởi hành", example = "MULTI_DAYS")
    private CruiseCruiseType cruiseType;

    @Schema(description = "Thời điểm khởi hành (ISO-8601)")
    private Instant departureDatetime;

    @Schema(description = "Thời điểm trở về (ISO-8601)")
    private Instant returnDatetime;

    @Schema(description = "ID cảng xuất phát", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID departurePortId;

    @Schema(description = "Tên cảng xuất phát", example = "Cảng Quốc tế Tuần Châu")
    private String departurePortName;

    @Schema(description = "ID cảng trở về", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID returnPortId;

    @Schema(description = "Tên cảng trở về", example = "Cảng Quốc tế Tuần Châu")
    private String returnPortName;

    @Schema(
            description =
                    "Trạng thái chuyến khởi hành (DRAFT, PUBLISHED, IN_PROGRESS, COMPLETED,"
                        + " CANCELLED)",
            example = "DRAFT")
    private CruiseStatus status;

    @Schema(description = "ID Chuyến đi nguồn (D01)")
    private UUID sourceTripId;

    @Schema(description = "Mã Chuyến đi nguồn", example = "TP-0001")
    private String sourceTripCode;

    @Schema(description = "ID Phiên bản lịch trình nguồn (D01)")
    private UUID sourceVersionId;

    @Schema(description = "Số phiên bản nguồn", example = "2")
    private Integer sourceVersionNumber;

    @Schema(
            description = "Số revision của Cruise phục vụ optimistic concurrency control",
            example = "1")
    private Long revision;

    @Schema(description = "Revision của phiên bản nguồn tại thời điểm materialize", example = "1")
    private Long sourceVersionRevision;

    @Schema(description = "Thời điểm dừng mở bán (nếu có)")
    private Instant stoppedAt;

    @Schema(description = "Tài khoản thực hiện dừng mở bán")
    private String stoppedByUsername;

    @Schema(description = "Lý do dừng mở bán")
    private String stopReason;

    @Schema(description = "Bằng chứng/căn cứ dừng mở bán")
    private String stopEvidence;

    @Schema(description = "Phạm vi dừng bán (CRUISE hoặc PACKAGE)")
    private String stopScope;

    @Schema(description = "Định danh sự kiện dừng mở bán (Event Identity)")
    private String stopEventIdentity;

    @Schema(description = "Trạng thái đang bị dừng bán hay không")
    private boolean saleStopped;

    @Schema(description = "Phạm vi mở bán: WHOLE_CRUISE, CABIN_ONLY, SELECTED_PACKAGES")
    private String saleScope;

    @Schema(description = "Thời điểm mở bán")
    private Instant openedForSaleAt;

    @Schema(description = "Tài khoản thực hiện mở bán")
    private String openedForSaleByUsername;

    @Schema(description = "Định danh sự kiện mở bán (Idempotent Event Identity)")
    private String saleEventIdentity;

    @Schema(description = "Thời điểm khởi hành thực tế")
    private Instant actualDepartureDatetime;

    @Schema(description = "Thời điểm hoàn tất thực tế")
    private Instant actualReturnDatetime;

    @Schema(description = "Người dùng thực hiện xác nhận khởi hành")
    private String departureActorUsername;

    @Schema(description = "Người dùng thực hiện xác nhận hoàn tất đóng chuyến")
    private String completionActorUsername;

    @Schema(description = "Ghi chú đóng chuyến và quyết toán")
    private String closureNotes;

    @Schema(description = "Thời điểm mở nhận đặt chỗ (ISO-8601)")
    private Instant bookingOpensAt;

    @Schema(description = "Thời điểm đóng nhận đặt chỗ (ISO-8601)")
    private Instant bookingClosesAt;

    @Schema(description = "Thời điểm tạo")
    private Instant createdAt;

    @Schema(description = "Thời điểm cập nhật gần nhất")
    private Instant updatedAt;

    private String itineraryMode;
    private String plannedScope;
    private ShipAssignmentSafetyResponse shipAssignmentSafety;

    // R09.1: Canonical dossier review summary for authorized internal CRM/OPS readers (sanitized for public/booking)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Trạng thái hồ sơ kế hoạch chuyến đã lưu trong CruisePlanReview (DRAFT, SUBMITTED, APPROVED, REJECTED, REVISION_REQUESTED, WITHDRAWN). Null nếu chưa có hồ sơ trên chuyến không phải DRAFT hoặc người gọi không thuộc phạm vi xem hồ sơ.")
    private String planStatus;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Revision hiện tại của bản ghi CruisePlanReview.")
    private Long planRevision;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Revision đã nộp gần nhất của hồ sơ kế hoạch (CruisePlanReview.submitted_revision).")
    private Long planSubmittedRevision;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Thời điểm xét duyệt hồ sơ gần nhất (CruisePlanReview.reviewed_at).")
    private Instant planReviewedAt;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Trạng thái sẵn sàng mở bán nếu có giá trị thẩm quyền giá rẻ; bỏ trống (null) ở endpoint tóm tắt khi cần đọc chi tiết /cruise-plans/{id}.")
    private String readyStatus;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "Tóm tắt tác động khi điều chỉnh quy mô khách dự kiến (UI-03B): định biên nhân lực, đội đã chọn, kinh tế và bằng chứng chuẩn bị cần rà soát.")
    private PassengerScaleImpact passengerScaleImpact;

    @Schema(description = "Thông tin tác động sau khi điều chỉnh quy mô khách dự kiến trên chuyến DRAFT.")
    public record PassengerScaleImpact(
            @Schema(description = "Quy mô khách dự kiến trước khi cập nhật.") Integer previousExpectedPassengerCount,
            @Schema(description = "Quy mô khách dự kiến sau khi cập nhật.") Integer currentExpectedPassengerCount,
            @Schema(description = "True nếu giá trị thực sự thay đổi; false nếu giữ nguyên (no-op).") boolean changed,
            @Schema(description = "Trạng thái định biên nhân lực sau cập nhật (MATCHED / MISSING).") String workforceRequirementStatus,
            @Schema(description = "Mã định biên nhân lực phù hợp nhất sau cập nhật (null nếu chưa có định biên khớp).") String workforceRequirementCode,
            @Schema(description = "Mức khách tối đa của định biên phù hợp nhất (null nếu chưa có).") Integer workforceRequirementMaxPassengers,
            @Schema(description = "Số đội nhân lực hiện đã chọn trên chuyến (được bảo toàn, không tự hủy).") int selectedWorkforceTeamCount,
            @Schema(description = "Các đội nhân lực đã chọn hiện có còn đáp ứng quy mô khách mới hay không.") boolean selectedTeamsStillEligible,
            @Schema(description = "Danh sách mã blocker nhân lực hiện tại sau khi đánh giá lại.") List<String> workforceBlockers,
            @Schema(description = "Các mục hồ sơ chuẩn bị đã bị đánh dấu STALE có chọn lọc (ví dụ SAFETY_CREW, HOTEL_CABIN).") List<String> invalidatedPreparationSections,
            @Schema(description = "Các khu vực dữ liệu cần rà soát lại (WORKFORCE_REQUIREMENTS, WORKFORCE_TEAMS, ECONOMICS_FORECAST, PREPARATION_SECTIONS).") List<String> reviewRequiredAreas,
            @Schema(description = "Tổng hợp mã blocker còn tồn tại sau cập nhật.") List<String> blockers) {}
}

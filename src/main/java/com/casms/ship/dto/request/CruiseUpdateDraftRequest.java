package com.casms.ship.dto.request;

import com.casms.ship.enums.CruiseCruiseType;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
@Schema(
        description =
                "Yêu cầu cập nhật bản nháp chuyến khởi hành (chỉ áp dụng khi chuyến ở trạng thái"
                    + " DRAFT)")
public class CruiseUpdateDraftRequest {

    @Schema(
            description =
                    "Revision kỳ vọng của chuyến khởi hành để bảo vệ chống ghi đè đồng thời"
                        + " (Optimistic lock)",
            example = "1")
    private Long expectedRevision;

    @Schema(description = "Phạm vi của lịch trình nhập trực tiếp; nguồn liên kết không cho ghi đè")
    private String plannedScope;

    @Schema(description = "Chế độ lịch trình nhập trực tiếp: FIXED hoặc CUSTOM")
    private String itineraryMode;

    @Schema(
            description = "Tên chuyến khởi hành mới",
            example = "Hải trình khám phá Vịnh Hạ Long - Cát Bà 3N2Đ")
    private String cruiseName;

    @Schema(
            description = "Loại chuyến khởi hành mới (ONE_DAY hoặc MULTI_DAYS)",
            example = "MULTI_DAYS")
    private CruiseCruiseType cruiseType;

    @Schema(description = "Thời điểm khởi hành mới (ISO-8601)", example = "2026-11-01T09:00:00Z")
    private Instant departureDatetime;

    @Schema(description = "Thời điểm kết thúc mới (ISO-8601)", example = "2026-11-03T17:00:00Z")
    private Instant returnDatetime;

    @Schema(description = "ID cảng xuất phát mới", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID departurePortId;

    @Schema(description = "ID cảng kết thúc mới", example = "3fa85f64-5717-4562-b3fc-2c963f66afa6")
    private UUID returnPortId;

    @Schema(description = "ID tàu phân công cho chuyến khởi hành", example = "b3400000-0000-4000-8000-000000000201")
    private UUID shipId;

    @JsonIgnore
    private boolean expectedPassengerCountProvided;

    @Schema(
            description =
                    "Quy mô khách dự kiến mới (số nguyên dương, không vượt sức chứa tàu; bỏ qua"
                        + " trường này nếu không thay đổi; truyền null sẽ bị từ chối với 422)",
            example = "300")
    @JsonAlias("expectedPassengers")
    @JsonDeserialize(using = PassengerCountDeserializer.class)
    private Integer expectedPassengerCount;

    public void setExpectedPassengerCount(Integer expectedPassengerCount) {
        this.expectedPassengerCount = expectedPassengerCount;
        this.expectedPassengerCountProvided = true;
    }
}

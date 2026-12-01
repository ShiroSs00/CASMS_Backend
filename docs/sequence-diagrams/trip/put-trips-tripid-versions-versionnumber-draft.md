# PUT /trips/{tripId}/versions/{versionNumber}/draft

Yêu cầu quyền `TRIP_PLAN_WRITE`.

Endpoint tương thích dùng cùng luồng lưu nội dung với endpoint theo versionId. Kiểm tra địa lý của nháp và các cảng mới, trả 422 và rollback nếu có lựa chọn không khả dụng.

Trình tự xác thực, service, PostgreSQL và phản hồi nằm trong [luồng danh mục địa lý](../TRIP-GEOGRAPHY-FLOWS.md).

## Shore excursion destination

Shore excursion entries report their persisted destination. A legacy row without one returns an unset destination. Referenced tours must be planned definitions for the same active destination, which must be planned at and served by the selected port call. The save path rejects invalid references before persisting schedule changes. Validation reports issues, and finalize blocks invalid entries. See [the reviewed flow](../ITINERARY-PROGRAM-FLOWS.md#shore-excursion-template-selection).

## Shore excursion catalog and scheduling

The legacy save path invokes the same transactional draft service and rejects invalid shore sources, port coverage or supplier eligibility before writing the draft. [Reviewed flow](../SHORE-EXCURSION-FLOWS.md).

The legacy route accepts the same start-time request and returns the derived end day/time and source defaults, subject to the same draft, revision and stop window validation. [Trip version content](put-trip-schedule-versions-versionid-content.md).

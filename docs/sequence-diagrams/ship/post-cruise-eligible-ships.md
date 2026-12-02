# POST /cruise/eligible-ships

Tính ngày về từ lịch nguồn và giờ khởi hành đã chọn theo múi giờ `Asia/Ho_Chi_Minh`. Kết quả chỉ giữ tàu có `classificationExpiryDate` bằng hoặc sau ngày đó. Tàu thiếu hạn đăng kiểm được loại khỏi danh sách.

## Ship schedule and fleet

See the [reviewed flow](../TRIP-DEPARTURE-WINDOW.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

Voyage departure window validation compares the ship-local departure minute against the template bounds. See the [departure window flow](../TRIP-DEPARTURE-WINDOW.md).

## Tour bờ trong lịch đã tính

Backend kiểm tra tour bờ theo giờ đã dịch. Tour phải nằm trong lần ghé cảng và kết thúc chậm nhất tại hạn trở lại tàu. Tại cảng trung gian, khoảng đệm 60 phút tính từ giờ tàu rời cảng, đồng thời vẫn áp dụng hạn trở lại tàu. Vi phạm trả HTTP 422 với `SOURCE_EXCURSION_OUTSIDE_PORT_CALL` hoặc `ACTIVITY_TIME_WINDOW_TOO_SHORT` tùy điều kiện. Lịch sau khi dịch làm số ngày đêm không khớp mẫu tiếp tục bị chặn bằng `SOURCE_DURATION_INVALID`.

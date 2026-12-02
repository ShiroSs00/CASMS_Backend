# Kiểm tra giờ khởi hành và lịch chương trình khi tạo chuyến

Backend đã kiểm tra trong `computeProjectedSchedule`, dùng chung cho `POST /api/cruise/preview-schedule` và bước tạo lịch khi gọi `POST /api/cruise`. FE gửi `sourceVersionId` và `departureDatetime` khi xem trước, rồi dùng kết quả backend để hiển thị lỗi.

| Điều kiện backend đang áp dụng | Mã lỗi HTTP 422 |
| --- | --- |
| Giờ khởi hành theo `Asia/Ho_Chi_Minh`, làm tròn xuống phút và nằm trong khung của mẫu, tính cả hai đầu. Với mẫu 07:00–11:00, 11:00 hợp lệ. | `DEPARTURE_OUTSIDE_TRIP_WINDOW` |
| Hoạt động trên tàu và tour bờ có đủ ngày giờ, giờ kết thúc sau giờ bắt đầu, toàn bộ chương trình nằm trong thời gian chuyến. | `SOURCE_PROGRAM_SCHEDULE_REQUIRED`, `SOURCE_PROGRAM_OUTSIDE_CRUISE` |
| Tour bờ gắn với lần ghé cảng tương ứng, bắt đầu từ giờ cập cảng trở đi và kết thúc chậm nhất ở mốc sớm hơn giữa giờ trở lại tàu và giờ rời cảng. Nếu thiếu giờ trở lại tàu, dùng giờ rời cảng. | `SOURCE_EXCURSION_OUTSIDE_PORT_CALL` |
| Thời lượng chương trình phải lớn hơn 60 phút. Đúng 60 phút bị từ chối. | `ACTIVITY_DURATION_TOO_SHORT` |
| Giờ bắt đầu không trước thời điểm backend kiểm tra. Còn ít nhất 2 giờ từ thời điểm kiểm tra đến hạn. Giờ kết thúc không muộn hơn hạn trừ 60 phút, gồm 30 phút trả phòng và 30 phút thu dọn hành lý. Kết thúc đúng mốc hạn trừ 60 phút được chấp nhận nếu thỏa các điều kiện còn lại. | `ACTIVITY_TIME_WINDOW_TOO_SHORT` |

Hai điều kiện cuối áp dụng cho hoạt động trên tàu và tour bờ khi mẫu có `earliestDeparture`. Hạn dùng để trừ 60 phút mặc định là giờ rời cảng của điểm dừng cuối đã tính cho chuyến. Với tour bờ tại điểm dừng trung gian, khoảng đệm 60 phút tính từ giờ rời cảng. Hạn trở lại tàu vẫn được kiểm tra riêng.

## Hiển thị và xử lý trên FE

- Kiểm tra lại qua API xem trước khi người dùng thay đổi mẫu hoặc ngày giờ khởi hành. Backend tính giờ thực tế từ lịch mẫu, múi giờ và độ lệch giờ khởi hành. Thông báo theo mã lỗi trả về.
- Hiển thị `DEPARTURE_OUTSIDE_TRIP_WINDOW` ở trường giờ khởi hành. Hiển thị `ACTIVITY_DURATION_TOO_SHORT` và `ACTIVITY_TIME_WINDOW_TOO_SHORT` trong phần lịch chương trình.
- `ACTIVITY_TIME_WINDOW_TOO_SHORT` hiện dùng chung cho ba điều kiện và không trả tên mục, giờ kết thúc tối đa hoặc điều kiện cụ thể bị vi phạm. Khi chỉ có mã lỗi, dùng thông báo chung cho phần lịch. Chỉ hiển thị tên mục và mốc giờ cụ thể nếu có dữ liệu lịch tương ứng để xác định.

## Ca đối chiếu TR-1005

Tour **Trải nghiệm biển đảo** diễn ra **15:45–16:50**. Hạn trở lại tàu **17:00** và giờ rời cảng **18:00** cho cùng mốc kết thúc tối đa **17:00**. Tour đáp ứng điều kiện thời lượng 65 phút và kết thúc trước mốc này 10 phút.

## Số ngày đêm và khung giờ cảng sau khi dời

- Lịch mẫu dùng giờ khởi hành ngày 1 làm mốc. Nếu chưa có giờ mốc riêng, dùng giờ khởi hành sớm nhất. Backend dời các mốc cảng và chương trình theo độ lệch giờ khởi hành.
- Đối chiếu số ngày đêm của lịch đã dời với mẫu. Nếu giờ kết thúc sang ngày mới làm tăng số đêm so với mẫu, từ chối tạo lịch với `SOURCE_DURATION_INVALID`. Ví dụ, mẫu 2 ngày 1 đêm kết thúc 23:00 ngày 2; dời 2 giờ làm kết thúc 01:00 ngày 3, qua thêm một đêm, nên bị chặn. Theo quy ước đếm ngày lịch của BE, khoảng này gồm 3 ngày lịch và 2 đêm.
- Đánh giá lại khung vận hành từng lần ghé cảng theo ngày giờ mới. FE hiển thị kết quả `portCallWindowStatus` và các kiểm tra chi tiết để người dùng điều chỉnh giờ khi có xung đột.

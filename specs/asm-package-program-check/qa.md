# QA · Gói du thuyền và chương trình ASM

Maven 3.9.16 trên Java 21. Checkout không có Maven Wrapper. Lệnh chọn các ca không dùng cơ sở dữ liệu.

```powershell
$casmsMavenRepo = Join-Path $env:USERPROFILE '.m2/repository'
mvn -o "-Dmaven.repo.local=$casmsMavenRepo" '-Dmaven.compiler.fork=true' '-Dmaven.compiler.useIncrementalCompilation=false' -Pjunit '-Dtest=CruisePackageProgramTest,CruisePackageProgramMvcTest,CruiseWorkHandoffServiceTest' package
```

| Kiểm thử | Số ca đạt | Phạm vi |
|---|---:|---|
| CruisePackageProgramTest | 9 | Gói không có tour, đủ tour, thiếu tour, nhóm theo nguồn, danh sách rỗng, lưu hỗn hợp, dịch vụ có hoặc không có lịch, thiếu trường và gửi lại revision cũ |
| CruisePackageProgramMvcTest | 3 | JSON kết quả modal, validation trường lồng nhau, mã lỗi và chi tiết từng dòng qua MockMvc |
| CruiseWorkHandoffServiceTest | 5 | Chặn hoàn tất ASM khi thiếu thành phần bắt buộc và hồi quy các nhánh bàn giao |
| Tổng | 17 | 0 failure, 0 error, 0 skipped |

MockMvc kiểm tra hợp đồng HTTP với dịch vụ giả lập. Unit test kiểm tra điều phối lưu và lỗi trước khi ghi. Chưa có minh chứng rollback, truy vấn đối chiếu và đọc lại dữ liệu trên PostgreSQL thực. Yêu cầu tạo container PostgreSQL cô lập bị kiểm duyệt tự động từ chối vì chưa có phê duyệt DBA theo AGENTS.md. Không chạy vào cơ sở dữ liệu ứng dụng.

`git diff --check` đạt. `python scripts/sequence_docs.py --check` trả mã 1 vì repo còn 109 route và 150 sơ đồ ngoài phạm vi. Các route đã sửa không xuất hiện trong danh sách lỗi. 10 bước bàn giao và 4 ví dụ JSON đã được kiểm tra.

Maven `package` trả mã 0 và Spring Boot đã đóng gói `target/casms-0.0.1-SNAPSHOT.jar`. Không có triển khai hoặc migration.

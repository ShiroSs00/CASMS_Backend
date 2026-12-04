# POST /employees/imports

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant API as EmployeeImportController
    participant Service as EmployeeImportService
    participant JDBC as JdbcTemplate / AuditRepository
    participant DB as PostgreSQL
    Client->>Security: POST /employees/imports multipart/form-data
    alt Rejected by security (including a disabled or locked bearer account)
        Security-->>Client: 403 Forbidden
    else Admin/HR + USER_CREATE
        Security->>API: Invoke upload
        alt File missing, empty, over 2 MiB, or unreadable
            API-->>Client: 400 EMPLOYEE_XLSX_INVALID
        else File bytes available
            API->>Service: upload(bytes, actor)
            Note over Service,DB: Transactional preview
            Service->>Service: Check assignable roles and parse XLSX
            alt Invalid workbook
                Service-->>API: Business validation error
                API-->>Client: 400
            else Parsed workbook
                Service->>JDBC: Insert batch, validated rows and audit, then read preview
                JDBC->>DB: Bound queries and writes
                DB-->>JDBC: Stored preview
                Service-->>API: Batch after commit
                API-->>Client: 201 preview
            end
        end
    end
```

See the [shared bearer authentication flow](../BEARER-AUTHENTICATION.md) and the [reviewed HR flow](../ITINERARY-PROGRAM-FLOWS.md#tài-khoản-nhân-viên-và-nhập-excel).


Parser giữ mã có số 0 đầu từ ô Text, đọc ô numeric nguyên tối đa 15 chữ số, giữ zero-mask 0 của mẫu cũ và trả INVALID_EMPLOYEE_CODE_NUMERIC cho số không phù hợp. Upload kiểm danh mục role/phòng ban/chức vụ và mã chuẩn hóa trùng trong file hoặc database. Cặp không hợp lệ trả EMPLOYEE_PROFILE_OPTION_INVALID theo số dòng Excel. Preview chỉ ghi batch. [Danh mục hồ sơ](get-employees-profile-options.md).

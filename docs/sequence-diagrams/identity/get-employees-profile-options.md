# GET /employees/profile-options

```mermaid
sequenceDiagram
    actor Client as HR hoặc Admin
    participant Security as Spring Security
    participant Controller as EmployeeAccountController
    participant Service as EmployeeAccountService
    participant JDBC as JdbcTemplate
    participant DB as PostgreSQL
    Client->>Security: GET /api/employees/profile-options
    alt Thiếu vai trò hay quyền hoặc tài khoản bị khóa
        Security-->>Client: 401 hoặc 403
    else ADMIN hoặc HR_MANAGER và USER_READ hoặc USER_CREATE
        Security->>Controller: principal
        Controller->>Service: profileOptions(actor)
        Service->>JDBC: đọc danh mục trong transaction read-only
        JDBC->>DB: SELECT role,department,position FROM EmployeeProfileOption
        DB-->>JDBC: các cặp hợp lệ đã cấu hình
        JDBC-->>Service: danh sách ProfileOption
        Service-->>Controller: danh sách
        Controller-->>Client: 200 ApiResponse
    end
```

Danh sách phục vụ chọn cặp trường hồ sơ. Quyền cấp tài khoản phải lấy từ [assignable roles](get-employees-assignable-roles.md). Khi tạo, lọc cặp theo vai trò chọn. Khi sửa, lọc theo các vai trò trên hồ sơ. Ví dụ cặp ONBOARD_STAFF, Nhà hàng, Nhân viên phục vụ.

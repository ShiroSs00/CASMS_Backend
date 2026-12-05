# POST /booking/cabin-price-preview

Khách vãng lai hoặc người dùng gửi `cruiseId` và `rooms[{cabinId,passengerCount}]`. Mỗi phòng có tối đa hai khách và chỉ tính giá một lần. Bản tính trả `currency: VND`, `approvedRevision`, `rooms` và `roomSubtotalVnd`. Giá không gồm giá gói, thuế, phí hay khoản thanh toán. Bản tính chỉ phản ánh phòng đang không có cabin assignment, không giữ tồn kho và không bảo đảm tính khả dụng khi các lượt giữ hạng phòng hoặc lượt đặt khác thay đổi.

```mermaid
sequenceDiagram
    actor Client
    participant Security as SecurityConfig
    participant C as BookingController
    participant S as BookingService
    participant R as Cabin / CabinAssignment Repository
    participant M as CruiseMainflowService
    participant DB as PostgreSQL
    Client->>Security: POST cabin-price-preview
    Security->>C: Allow guests or authenticated callers
    C->>C: Validate selected cabin IDs and 1–2 passengers per room
    C->>S: previewCabinPrices in read-only transaction
    S->>S: Check booking-agent cruise assignment and sale eligibility
    S->>R: Load selected physical cabins and active assignment counts
    R->>DB: SELECT
    S->>M: Read approvedRoomRates for cruise
    M->>DB: Read approved V3 dossier snapshot
    alt Invalid duplicate, sale, room or approved rate
        S-->>C: Business error 400 / 403 / 409
    else Preview available
        S-->>C: Sum each selected room once in VND
    end
    C-->>Client: API response
```

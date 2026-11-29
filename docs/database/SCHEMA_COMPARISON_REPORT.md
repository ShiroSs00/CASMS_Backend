# Đối chiếu schema PostgreSQL

Đối chiếu PostgreSQL 16.15 trong hai database cô lập. A chạy 144 migration chung và production V38 đến V153. B chạy schema V1 từ cùng phiên bản server. So sánh pg_dump --schema-only --no-owner --no-privileges, bỏ bảng Flyway schema history và dấu restrict ngẫu nhiên của pg_dump.

Có 69 chỗ PostgreSQL in kiểu ép mảng varchar sang text khác nhau khi đọc lại dump. Chuẩn hóa biểu thức sang cùng cách in để so sánh. Các phần còn lại khớp nguyên văn, bao gồm kiểu dữ liệu, precision và scale, nullable, default, timezone, thứ tự enum, constraint, index, trigger, function, sequence và view.

SHA-256 của hai schema đã chuẩn hóa là d853dee5a90ee8b49253c02cc80bfc9e7bdf3fa790dcb159cb59732595f81301.

| Đối tượng | A | B |
| --- | ---: | ---: |
| Bảng ứng dụng | 176 | 176 |
| View | 17 | 17 |
| Cột gồm view | 2075 | 2075 |
| Khoá chính | 176 | 176 |
| Khoá ngoại | 447 | 447 |
| Unique constraint | 87 | 87 |
| Check constraint | 281 | 281 |
| Index gồm PK/unique | 431 | 431 |
| Enum | 71 | 71 |
| Function | 30 | 30 |
| Trigger do ứng dụng tạo | 68 | 68 |
| Sequence | 14 | 14 |

## Danh sách bảng của cả A và B

- ActivityOperationPolicy
- AreaActivityAssignment
- AreaServiceAssignment
- AreaStaffAssignment
- Booking
- BookingAccountSetup
- BookingContract
- BookingEmailOutbox
- BookingFareBenefitSnapshot
- BookingFareSnapshot
- BookingPassenger
- BookingPassengerPackage
- BookingQuote
- Cabin
- CabinAssignment
- CatalogTranslation
- Charge
- ChargeDispute
- CheckinStep
- CommercialPolicyCatalog
- Cruise
- CruiseAuditEvent
- CruiseCheckin
- CruiseCheckout
- CruiseDestinationVisit
- CruiseImpactTask
- CruiseOperatingBudgetReview
- CruisePackageAddonOffer
- CruisePackageLogicalCategory
- CruisePackageVersionCategory
- CruisePlanEvent
- CruisePlanPackageSelection
- CruisePlanPackageSelectionItem
- CruisePlanReview
- CruisePreparationEvent
- CruisePreparationSection
- CruisePricingEvent
- CruisePricingMaker
- CruisePricingPolicy
- CruiseRegulation
- CruiseSaleTermsRequest
- CruiseServiceLocationRequest
- CruiseStaff
- CruiseStaffDuty
- CruiseStop
- CruiseTourPackage
- CruiseWorkHandoff
- CurrencyExchangeRate
- Deck
- DeckServiceAssignment
- DepartureFarePackage
- DepartureFarePackageBenefit
- DepartureFarePackagePrice
- DepartureSaleTerms
- Destination
- DestinationVisit
- Employee
- EmployeeActivationOutbox
- EmployeeImportBatch
- EmployeeImportRow
- FarePackageBenefit
- FarePackageTemplate
- FarePackageTemplateVersion
- Feedback
- FinalSettlement
- GangwayEvent
- GuidanceSession
- GuidanceSessionParticipant
- IdempotencyRecord
- ImpactNotificationOutbox
- Installment
- Invoice
- InvoiceLine
- Itinerary
- ItineraryChangeHistory
- ItineraryDay
- LocationDevice
- LocationRecord
- ModelImportIssue
- ModelImportJob
- Notification
- OfflineSyncLog
- OnboardAccount
- OnboardAccountMember
- OnboardActivity
- OnboardAllowanceChange
- OnboardTransaction
- OperationalIssue
- OperationalRegulation
- OperationalSeedEmployee
- OperationalSeedTour
- PackageEntitlement
- Participation
- Passenger
- PassengerBleIdentity
- PassengerCardClaim
- PassengerIdentifier
- PassengerNfcCard
- Payment
- PaymentAttempt
- PaymentWebhookEvent
- Port
- PortCallWindow
- PortCallWindowException
- PortDestinationAccess
- PosAreaActivityPermission
- PosAreaServicePermission
- PosSale
- PosSession
- PosTerminal
- PosTerminalArea
- Product
- Refund
- RefundLine
- RegisteredPaymentMethod
- Registration
- RolePermission
- RolePermissionMapping
- SepayReconciliationAudit
- SepayTransaction
- Service
- ServiceAdditionalCharge
- ServiceCategory
- ServiceOperationPolicy
- ServiceRequest
- ServiceSchedule
- ServiceUsage
- SettlementItem
- Ship
- ShipCruisePackageCabinMapping
- ShipCruisePackageCabinMappingItem
- ShipCruiseUsage
- ShipModel
- ShipModelAssetBlob
- ShipModelObject
- ShipRegulation
- ShipType
- ShoreExcursion
- SpendingLimit
- StaffActivityAssignment
- StaffActivityQualification
- StaffAssignmentEmailOutbox
- StaffAssignmentEmailTemplate
- StaffServiceAssignment
- StaffingActiveArea
- StaffingDecision
- StaffingNeed
- StaffingNeedAssignment
- StaffingRequest
- StaffingRequirement
- StaffingServiceAssignment
- StaffingServicePlacement
- Supplier
- TourGroup
- TourGroupPassenger
- TourPackage
- TourPackageActivity
- TourPackageExcursion
- TourPackageService
- Trip
- TripPlanDay
- TripPlanEntry
- TripPlanStop
- TripScheduleVersion
- UsdDisplayRate
- User
- UserRole
- audit_log
- booking_cancellation_case
- business_code_rule
- code_sequence_tracker
- port_call_window_weekday
- ship_classification_expiry_notice
- ship_maintenance_record
- ship_operational_profile_history
- trip_geography_catalog

# CASMS BE-FINAL-02 — Client Compatibility Report

| Client | Compatibility Status | Key Contracts Verified | Pending Integration Notes |
|---|---|---|---|
| **Admin FE** (`https://adminocevie.vercel.app`) | `COMPATIBLE` | 9-role RBAC, CORS preflight (`200`), `If-Match`/`ETag` revision guards, sync closure & offline review workspace, finance dashboards | Frontend integration consumes frozen 292-op contract |
| **Public WebBooking FE** (`https://ocevie.vercel.app`) | `COMPATIBLE` | CORS preflight (`200`), `/api/public/cruises*`, real quote, phone registration, booking, SePay webhook | `P04_2_PROVIDER_CONFIGURATION_REQUIRED` for live email/SMS |
| **Passenger Mobile App** | `COMPATIBLE` | Native non-`Origin` HTTP requests unaffected by CORS, phone login, `/api/passenger/me/*`, ship map + 3D asset, synced usage/attendance history | Online read-only scope locked; `CLEAN07_CLIENT_INTEGRATION_PENDING` |
| **POS Client** | `COMPATIBLE_ADDITIVE` | `X-Pos-Device-Token` & `X-Offline-Session-Token` headers, Ed25519 `public-key` (`trustedKeys` additive), strict snapshot menu enforcement, exact manifest ack | `CLEAN07_CLIENT_INTEGRATION_PENDING` (physical device testing pending) |

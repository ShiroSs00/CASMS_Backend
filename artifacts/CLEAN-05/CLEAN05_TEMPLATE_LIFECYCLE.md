# CASMS CLEAN-05 — Template Lifecycle Contract (CLEAN05-02)
- Preserves ITX-OQ04: every new cruise requires an explicit `ACTIVE` `templateId` + `ACTIVE` `templateVersionId`.
- `GET /api/cruise-templates?status=&q=`: supports `ACTIVE`/`RETIRED` status filter and code/name search.
- `PATCH /api/cruise-templates/{id}`: edits template metadata (`name`, `durationDays`, `standardRegulationIds`) with optimistic `revision`.
- `POST /api/cruise-templates/{id}/retire` & `POST /api/cruise-templates/{id}/versions/{versionId}/retire`: retires template or version without mutating historical cruises; blocks new cruise creation (`409`).
- `V30` DB trigger `cruise_template_immutability_guard` prevents substituting `cruise.template_id` or `cruise.template_version_id` after initial binding.

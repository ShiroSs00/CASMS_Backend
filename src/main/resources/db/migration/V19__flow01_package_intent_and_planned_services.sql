-- FLOW-01 (PO-AUTH-2026-12-02-FLOW01 / AUTH-01):
-- Forward-only persistence for Preliminary Package Intent (OQ-03) and Planned Cruise Services (OQ-02).
-- Does NOT modify V1..V18 and does NOT introduce Operational Window persistence (OQ-09 / FLOW-04).

CREATE TABLE IF NOT EXISTS public."CruisePackageIntentRevision" (
    cruise_id uuid PRIMARY KEY
        REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE,
    revision bigint NOT NULL DEFAULT 0,
    changed_by uuid
        REFERENCES public."User"(user_id),
    changed_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT chk_cruise_package_intent_revision_non_negative CHECK (revision >= 0)
);

CREATE TABLE IF NOT EXISTS public."CruisePackageIntent" (
    cruise_id uuid NOT NULL
        REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE,
    template_version_id uuid NOT NULL
        REFERENCES public."FarePackageTemplateVersion"(template_version_id),
    created_by uuid
        REFERENCES public."User"(user_id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    PRIMARY KEY (cruise_id, template_version_id)
);

CREATE INDEX IF NOT EXISTS idx_cruise_package_intent_template_version
    ON public."CruisePackageIntent" (template_version_id);

CREATE TABLE IF NOT EXISTS public."CruisePlannedServiceRevision" (
    cruise_id uuid PRIMARY KEY
        REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE,
    revision bigint NOT NULL DEFAULT 0,
    changed_by uuid
        REFERENCES public."User"(user_id),
    changed_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT chk_cruise_planned_service_revision_non_negative CHECK (revision >= 0)
);

CREATE TABLE IF NOT EXISTS public."CruisePlannedService" (
    cruise_planned_service_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL
        REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE,
    service_id uuid NOT NULL
        REFERENCES public."Service"(service_id),
    created_by uuid
        REFERENCES public."User"(user_id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT uq_cruise_planned_service UNIQUE (cruise_id, service_id)
);

CREATE INDEX IF NOT EXISTS idx_cruise_planned_service_cruise
    ON public."CruisePlannedService" (cruise_id);

CREATE INDEX IF NOT EXISTS idx_cruise_planned_service_service
    ON public."CruisePlannedService" (service_id);

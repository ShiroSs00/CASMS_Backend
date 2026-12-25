-- IAM-04: Add optional contact_email on app_user for Admin staff/partner activation & reset emails
ALTER TABLE casms_core.app_user
    ADD COLUMN IF NOT EXISTS contact_email VARCHAR(255);

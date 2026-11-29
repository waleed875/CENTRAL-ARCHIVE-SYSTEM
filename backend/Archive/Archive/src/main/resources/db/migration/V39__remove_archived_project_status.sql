-- The archive step duplicated the terminal APPROVED state and could prevent
-- approved projects from receiving permitted follow-up files. Convert existing
-- archived records to APPROVED, preserving their identity and approval metadata.
UPDATE project.projects
   SET status = 'APPROVED',
       updated_at = NOW()
 WHERE status = 'ARCHIVED';

-- Tighten the persisted project status vocabulary so ARCHIVED cannot be written
-- back through direct SQL or an older application instance.
ALTER TABLE project.projects DROP CONSTRAINT IF EXISTS chk_projects_status;
ALTER TABLE project.projects
    ADD CONSTRAINT chk_projects_status
    CHECK (status IN ('DRAFT','IMPORTED','UNDER_REVIEW','NEEDS_CORRECTION','REJECTED','APPROVED'));

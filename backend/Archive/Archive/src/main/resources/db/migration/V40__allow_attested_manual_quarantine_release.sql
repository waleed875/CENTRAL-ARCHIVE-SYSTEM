-- A system administrator may release an unclassified legacy object after
-- external/manual verification. The object must still pass size and SHA-256
-- integrity checks and is served as application/octet-stream.
ALTER TABLE project.quarantine_reviews
    DROP CONSTRAINT IF EXISTS quarantine_reviews_decision_check;

ALTER TABLE project.quarantine_reviews
    ADD CONSTRAINT quarantine_reviews_decision_check
    CHECK (decision IN ('KEEP', 'RELEASE', 'RELEASE_MANUAL'));

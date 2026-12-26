-- A legacy club viewer has no platform access. An explicit grant is required.
-- Store a read-only administrator as a viewer so older services also deny writes.
ALTER TABLE staff_account ADD COLUMN official_viewer BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE staff_account ADD CONSTRAINT ck_staff_official_viewer
    CHECK (official_viewer = FALSE OR (club_id = 'official' AND role = 'viewer'));

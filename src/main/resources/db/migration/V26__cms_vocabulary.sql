-- Existing mobile words remain published. CMS IDs and display ordering never change mobile keys.
ALTER TABLE hsk_vocabulary
    ADD COLUMN cms_id uuid NOT NULL DEFAULT gen_random_uuid() UNIQUE,
    ADD COLUMN publish_status varchar(8) NOT NULL DEFAULT 'live'
        CHECK (publish_status IN ('draft', 'live')),
    ADD COLUMN display_order integer CHECK (display_order > 0),
    ADD COLUMN characters jsonb NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN revision bigint NOT NULL DEFAULT 0;
UPDATE hsk_vocabulary SET display_order = entry_number;
CREATE INDEX ix_hsk_cms_list ON hsk_vocabulary (syllabus, publish_status, level, display_order);

-- No implicit administrators: grant privileges explicitly to an existing account.
CREATE TABLE cms_user_roles (
    user_id bigint NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    role varchar(16) NOT NULL CHECK (role IN ('ADMIN', 'EDITOR')),
    PRIMARY KEY (user_id, role)
);

-- db/changelog/changes/021-create-kernel-spaces.sql
-- Espace Kernel de chaque utilisateur : l'organisation et l'agence par défaut que le Kernel donne à son compte,
-- sinon une organisation freelance et son agence créées avec son token (plus de compte de service).
CREATE TABLE IF NOT EXISTS kernel_spaces (
    user_id UUID PRIMARY KEY,
    business_actor_id UUID,
    organization_id UUID,
    agency_id UUID,
    status VARCHAR(30) NOT NULL DEFAULT 'NOT_STARTED',
    status_message TEXT,
    updated_at TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_kernel_spaces_users FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_kernel_spaces_status ON kernel_spaces(status);

-- db/changelog/changes/022-kernel-space-organization-request.sql
-- Organisation demandée par le chauffeur depuis RidnGo (formulaire + pièces déposées au Kernel), envoyée au
-- Kernel dès que son business actor est approuvé. Les passagers n'ont plus d'espace Kernel.
ALTER TABLE kernel_spaces ADD COLUMN IF NOT EXISTS organization_request TEXT;

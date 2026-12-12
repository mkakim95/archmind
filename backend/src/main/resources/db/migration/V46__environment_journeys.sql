ALTER TABLE environment_revision ADD COLUMN journeys jsonb NOT NULL DEFAULT '[]';
ALTER TABLE environment_turn ADD COLUMN question text NOT NULL DEFAULT 'DESTINATIONS';

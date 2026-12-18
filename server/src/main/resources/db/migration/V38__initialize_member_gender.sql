-- One-time initialization for existing members only. Regular accounts also
-- have service_profile rows and keep their existing default.
UPDATE service_profile
SET gender = 'male'
WHERE EXISTS (SELECT 1 FROM service_qualification q WHERE q.player_id = service_profile.id)
  AND EXISTS (SELECT 1 FROM club_user u WHERE u.id = service_profile.user_id AND u.closed_at IS NULL);

-- Cleanup script for Codex smoke-test data.
-- This script only removes users and related system records whose username
-- starts with codex.smoke.; it does not touch admin, analyst, metric tables, or
-- clean job data.

USE job_insight;

START TRANSACTION;

CREATE TEMPORARY TABLE tmp_smoke_users AS
SELECT user_id
FROM sys_user
WHERE username LIKE 'codex.smoke.%';

DELETE m
FROM agent_chat_message m
JOIN agent_chat_session s ON s.session_id = m.session_id
JOIN tmp_smoke_users u ON u.user_id = s.user_id;

DELETE m
FROM agent_chat_message m
JOIN tmp_smoke_users u ON u.user_id = m.user_id;

DELETE s
FROM agent_chat_session s
JOIN tmp_smoke_users u ON u.user_id = s.user_id;

DELETE v
FROM user_saved_view v
JOIN tmp_smoke_users u ON u.user_id = v.user_id;

DELETE ur
FROM sys_user_role ur
JOIN tmp_smoke_users u ON u.user_id = ur.user_id;

DELETE FROM sys_login_log
WHERE username LIKE 'codex.smoke.%'
   OR user_id IN (SELECT user_id FROM tmp_smoke_users);

DELETE FROM sys_operation_log
WHERE username LIKE 'codex.smoke.%'
   OR user_id IN (SELECT user_id FROM tmp_smoke_users);

DELETE u
FROM sys_user u
JOIN tmp_smoke_users s ON s.user_id = u.user_id;

DROP TEMPORARY TABLE tmp_smoke_users;

COMMIT;

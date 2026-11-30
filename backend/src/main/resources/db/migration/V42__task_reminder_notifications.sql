-- K-42 5장 담당 업무의 마감·우선순위 알림. V30-V39는 이미 적용된 DB가 있어 고치지 않고 제약만 바꾼다.
-- 마감 세 종류는 사람의 행동이 아닌 자동 안내라 발신자(actor_id)가 없다. 그 세 종류에만 비울 수 있게 하고,
-- 사람 행동 알림은 지금처럼 발신자가 있어야 한다. 본인 제외 CHECK(recipient_id <> actor_id)는 발신자가 비면 통과하므로 그대로 둔다

-- 1. 앱 알림: 종류 다섯 개를 더한다. 다섯 종류 모두 TASK_로 시작해 대상 모양(notification_target_shape)이
--    업무 대상(task_id 필수, 제출물·회차 없음)을 이미 요구하므로 그 제약은 바꾸지 않는다
ALTER TABLE user_notifications DROP CONSTRAINT user_notifications_type_check;
ALTER TABLE user_notifications ADD CONSTRAINT user_notifications_type_check CHECK (type IN (
 'TASK_FILE_UPLOADED','TASK_COMPLETION_REQUESTED','TASK_REVISION_REQUESTED',
 'TASK_OPINION_REQUESTED','TASK_OPINION_REPLIED','TASK_ASSIGNED','TASK_COMMENT_POSTED',
 'REVIEW_FEEDBACK_RECEIVED','REVIEW_FEEDBACK_RESOLVED','REVIEW_FEEDBACK_REOPENED','REVIEW_VERSION_POSTED',
 'REVIEW_REQUESTED',
 'TASK_DUE_TOMORROW','TASK_DUE_TODAY','TASK_OVERDUE','TASK_PRIORITY_HIGH','TASK_PRIORITY_URGENT'));
ALTER TABLE user_notifications ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE user_notifications ADD CONSTRAINT notification_actor_required CHECK (
 actor_id IS NOT NULL OR type IN ('TASK_DUE_TOMORROW','TASK_DUE_TODAY','TASK_OVERDUE'));

-- 2. 메일 발송 대기: 마감 세 종류만 메일을 보낸다(우선순위 알림은 앱 전용). 발신자 규칙과 업무 대상 모양을 같은 방식으로 넓힌다
ALTER TABLE notification_email_outbox DROP CONSTRAINT notification_email_outbox_event_type_check;
ALTER TABLE notification_email_outbox ADD CONSTRAINT notification_email_outbox_event_type_check CHECK (event_type IN (
 'TASK_COMPLETION_REQUESTED','REVIEW_REQUESTED','TASK_DUE_TOMORROW','TASK_DUE_TODAY','TASK_OVERDUE'));
ALTER TABLE notification_email_outbox ALTER COLUMN actor_id DROP NOT NULL;
ALTER TABLE notification_email_outbox ADD CONSTRAINT email_outbox_actor_required CHECK (
 actor_id IS NOT NULL OR event_type IN ('TASK_DUE_TOMORROW','TASK_DUE_TODAY','TASK_OVERDUE'));
ALTER TABLE notification_email_outbox DROP CONSTRAINT email_outbox_target_shape;
ALTER TABLE notification_email_outbox ADD CONSTRAINT email_outbox_target_shape CHECK (
 (event_type IN ('TASK_COMPLETION_REQUESTED','TASK_DUE_TOMORROW','TASK_DUE_TODAY','TASK_OVERDUE')
  AND task_id IS NOT NULL AND deliverable_id IS NULL AND review_id IS NULL)
 OR (event_type = 'REVIEW_REQUESTED' AND task_id IS NULL AND deliverable_id IS NOT NULL AND review_id IS NOT NULL));

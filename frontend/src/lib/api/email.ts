import api from "@/lib/api";

/** K-41 0.5 8장. 본인의 업무 이메일 알림 설정(GET·PUT 같은 모양) */
export interface EmailSettings {
  /** 수신 의향. 켜도 주소 인증 전에는 업무 메일을 보내지 않는다 */
  enabled: boolean;
  /** 현재 계정 주소의 인증 여부(A가 보장) */
  emailVerified: boolean;
  /** enabled && !emailVerified */
  verificationRequired: boolean;
  /** 지금 확인 메일을 요청할 수 있는가(메일 기능 꺼짐 등이면 false) */
  verificationAvailable: boolean;
  /** 요청할 수 없을 때 사용자에게 보일 서버 문장. 가능하면 null */
  verificationUnavailableReason: string | null;
  updatedAt: string | null;
  /** K-42 4.1. 이 서버가 담당 업무 마감 안내 메일을 보내는가. 없으면(옛 서버) false로 본다 */
  taskRemindersEnabled?: boolean;
  /** K-42 4.1. 메일은 켰지만 늘어난 범위(마감 안내)에는 아직 동의하지 않음. 없으면 false로 본다 */
  taskReminderConsentRequired?: boolean;
}

export const getEmailSettings = () => api.get<EmailSettings>("/notifications/email-settings");

/**
 * acceptTaskReminders는 사용자가 마감 안내를 포함한 범위를 보고 직접 켜거나 "추가된 마감 안내 받기"를 눌렀을 때만 true로 보낸다.
 * 그 밖에는 칸을 빼서 보낸다(K-42 4.1: 생략은 추가 동의 없음, 이미 한 동의를 취소하지 않음)
 */
export const putEmailSettings = (enabled: boolean, acceptTaskReminders = false) =>
  api.put<EmailSettings>("/notifications/email-settings", acceptTaskReminders ? { enabled, acceptTaskReminders: true } : { enabled });

/** K-42 4.1의 400 code. 받으면 서버 detail을 보이고 설정을 다시 읽는다 */
export const TASK_REMINDER_ERROR_CODES = ["TASK_REMINDERS_UNAVAILABLE", "TASK_REMINDERS_CONSENT_REQUIRES_ENABLED"];

const BASE_SCOPE = "업무 결과 확인·최종 제출물 검토 요청";
const REMINDER_SCOPE = "담당 업무 마감 안내";

/**
 * 프로필에 보일 메일 범위(K-42 4.1).
 * - 서버가 마감 안내를 보내지 않거나 칸이 없으면 기존 두 종류만
 * - 켜져 있고 아직 메일을 켜지 않았으면 세 종류를 보여 주고, 켤 때 함께 동의한다(acceptOnEnable)
 * - 메일은 켰지만 늘어난 범위에 동의하지 않았으면 지금 받는 두 종류 + 추가 동의 버튼(askConsent)
 */
export function emailScope(s: Pick<EmailSettings, "enabled" | "taskRemindersEnabled" | "taskReminderConsentRequired">) {
  const reminders = s.taskRemindersEnabled === true;
  const askConsent = reminders && s.enabled && s.taskReminderConsentRequired === true;
  const withReminders = reminders && !askConsent;
  return {
    /** 조사까지 붙인 문장 조각("…요청을" / "…안내를") */
    scope: withReminders ? `${BASE_SCOPE}·${REMINDER_SCOPE}를` : `${BASE_SCOPE}을`,
    acceptOnEnable: reminders && !s.enabled,
    askConsent,
  };
}

/** K-41 0.5 9장. 202 발송 요청(`{ message }` 서버 문장), 204 이미 인증, 429(+Retry-After)·503은 서버 detail */
export const requestEmailVerification = () => api.post<{ message?: string } | "">("/auth/email-verification/request");

/** 204 인증 완료, 400(잘못된·다른 계정 토큰)·410(만료)·409(주소 변경)은 서버 detail */
export const confirmEmailVerification = (token: string) =>
  api.post("/auth/email-verification/confirm", { token });

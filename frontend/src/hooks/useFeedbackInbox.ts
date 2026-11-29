"use client";
import { useCallback, useEffect, useRef, useState } from "react";
import api from "@/lib/api";
import { apiError } from "@/lib/apiError";
import type { FeedbackInbox, FeedbackItem } from "@/types/taskMessage";

/**
 * 사이드바 배지용 '내가 지금 처리할 피드백' 수.
 * received에는 답변이 끝난 기록도 함께 오고(K-EXPO-06), 미해결 최종 제출물 피드백은 received와 revisions에 모두 들어 있으므로
 * 답할 의견 요청·확인할 완료 요청·고칠 내용만 세고 같은 항목은 한 번만 센다.
 */
export function countActionableFeedback(inbox: FeedbackInbox | null): number {
  if (!inbox) return 0;
  const key = (i: FeedbackItem) => `${i.kind}-${i.messageId ?? i.taskId}`;
  const toAnswer = inbox.received.filter(i => (i.kind === "OPINION" && i.status !== "ANSWERED") || i.kind === "COMPLETION");
  return new Set([...toAnswer, ...inbox.revisions].map(key)).size;
}

export function useFeedbackInbox(projectId: string | null) {
  // 받은 목록·오류는 어느 프로젝트의 것인지와 함께 두어, 프로젝트를 옮긴 첫 그림부터 앞 프로젝트 값을 쓰지 않는다.
  // 응답은 가장 최근에 보낸 요청의 것만 넣는다(요청 순번). 프로젝트를 옮긴 뒤 늦게 온 앞 프로젝트 응답이나
  // 같은 프로젝트에서 순서가 뒤바뀐 옛 응답이 지금 목록·오류·로딩을 건드리지 않게 한다
  const [result, setResult] = useState<{ projectId: string; data: FeedbackInbox } | null>(null);
  const [failure, setFailure] = useState<{ projectId: string; text: string } | null>(null);
  const data = projectId && result?.projectId === projectId ? result.data : null;
  const error = projectId && failure?.projectId === projectId ? failure.text : "";
  const [loading, setLoading] = useState(false);
  const sequence = useRef(0);
  const refresh = useCallback(async () => {
    if (!projectId) return;
    const ticket = ++sequence.current;
    const latest = () => ticket === sequence.current;
    setLoading(true);
    try {
      const res = await api.get<FeedbackInbox>(`/projects/${projectId}/feedback`);
      if (latest()) { setResult({ projectId, data: res.data }); setFailure(null); }
    }
    catch(e) { if (latest()) setFailure({ projectId, text: apiError(e,"피드백 요청을 불러오지 못했습니다.") }); }
    finally { if (latest()) setLoading(false); }
  }, [projectId]);
  useEffect(() => {
    const seq = sequence;
    refresh();
    const update = () => { if (!document.hidden) refresh(); };
    const timer = window.setInterval(update,30000);
    window.addEventListener("focus", update); window.addEventListener("task-feedback-changed",update);
    // 프로젝트가 바뀌거나 화면이 사라지면 보낸 요청의 응답은 버린다
    return () => { seq.current++; window.clearInterval(timer); window.removeEventListener("focus",update); window.removeEventListener("task-feedback-changed",update); };
  }, [refresh]);
  return {data,error,loading,refresh};
}

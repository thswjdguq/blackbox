"use client";

import AgentButton from "@/components/agent/AgentButton";
import { useAgentStore } from "@/lib/store/agentStore";

/**
 * 제출물 상세의 문서 초안 입구(K-59 7장). 목차 → 초안 → 검토 요청 순서를 안내하고 "문서 목차 만들기"를 둔다.
 * AI를 쓸 수 없거나 이 사람에게 허용되지 않으면 그리지 않는다(버튼 이름은 서버 label).
 * 확정·제출된 제출물이나 보관된 프로젝트에서도 버튼은 두고, 서버의 409 문장을 도우미 창에 보인다.
 */
export default function DocumentDraftEntry({ projectId, deliverableId, deliverableTitle }: { projectId: string; deliverableId: string; deliverableTitle: string }) {
  const status = useAgentStore((s) => s.status[projectId]);
  if (!status?.available || !status.skills.some((s) => s.skill === "DRAFT_OUTLINE" && s.allowed)) return null;
  return (
    <section data-testid="document-draft-entry" className="bg-bb-surface border border-bb-border rounded-xl p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-sm font-semibold text-bb-text">문서 초안</h2>
          <p className="mt-1 text-xs text-bb-text2">요구사항과 업무·회의 기록으로 목차를 만들고, 채택한 목차로 장마다 초안을 씁니다. 초안을 채택하면 .docx로 저장되고 검토가 시작됩니다.</p>
        </div>
        <AgentButton projectId={projectId} skill="DRAFT_OUTLINE" input={{ deliverableId }} titleExtra={deliverableTitle} />
      </div>
    </section>
  );
}

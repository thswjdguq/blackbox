"use client";

import { useEffect, useState } from "react";
import { Archive } from "lucide-react";
import { apiError } from "@/lib/apiError";
import { useMyRole } from "@/hooks/useMyRole";
import { archivePost, useArchiveStore } from "@/lib/store/archiveStore";

/**
 * 보관된 프로젝트의 상단 안내(K-60 7장). 모든 프로젝트 화면의 현재 위치 줄 아래에 둔다.
 * 문장은 프로젝트 응답의 archivedNotice를 그대로 보이고, 팀장에게만 "보관 해제"를 보인다.
 * 쓰기 버튼은 끄지 않는다. 쓰기를 시도하면 각 화면이 서버의 409 문장을 보인다.
 */
export default function ArchivedNotice({ projectId }: { projectId: string }) {
  const state = useArchiveStore((s) => s.byProject[projectId]);
  const load = useArchiveStore((s) => s.load);
  const apply = useArchiveStore((s) => s.apply);
  const role = useMyRole(projectId);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  // 화면마다 다시 읽는다. 앞의 값이 있으면 그것을 먼저 보인다
  useEffect(() => { void load(projectId); }, [projectId, load]);

  if (!state?.archivedAt) return null;

  const unarchive = async () => {
    if (busy) return;
    setBusy(true); setError("");
    try { const { data } = await archivePost(projectId, "unarchive"); apply(data); }
    catch (e) { setError(apiError(e, "보관을 해제하지 못했습니다.")); }
    finally { setBusy(false); }
  };

  return (
    <div role="status" data-testid="archived-notice" className="mb-5 flex flex-wrap items-center gap-3 rounded-xl border border-amber-500/40 bg-amber-500/10 px-4 py-3 text-sm text-bb-text">
      <Archive size={16} aria-hidden="true" className="shrink-0 text-amber-600 dark:text-amber-400" />
      <p className="min-w-0 flex-1">{state.archivedNotice}</p>
      {role === "LEADER" && (
        <button type="button" onClick={unarchive} disabled={busy}
          className="shrink-0 rounded-lg border border-bb-border bg-bb-surface px-3 py-1.5 text-sm font-medium hover:bg-bb-surface2 disabled:opacity-50">
          {busy ? "해제하는 중…" : "보관 해제"}
        </button>
      )}
      {error && <p role="alert" className="basis-full text-sm text-red-600">{error}</p>}
    </div>
  );
}

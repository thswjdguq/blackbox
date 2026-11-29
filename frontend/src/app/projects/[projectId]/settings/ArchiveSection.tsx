"use client";

import { useEffect, useState } from "react";
import { Archive } from "lucide-react";
import { apiError } from "@/lib/apiError";
import { useMyRole } from "@/hooks/useMyRole";
import { archivePost, useArchiveStore } from "@/lib/store/archiveStore";

/**
 * 팀 설정의 프로젝트 보관(K-60 7장). 팀장에게만 보인다.
 * 보관하면 보기만 되고, 팀장이 해제하면 다시 쓸 수 있다. 응답의 프로젝트로 상단 안내를 바로 바꾼다.
 */
export default function ArchiveSection({ projectId }: { projectId: string }) {
  const role = useMyRole(projectId);
  const state = useArchiveStore((s) => s.byProject[projectId]);
  const load = useArchiveStore((s) => s.load);
  const apply = useArchiveStore((s) => s.apply);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  useEffect(() => { void load(projectId); }, [projectId, load]);

  if (role !== "LEADER" || !state) return null;
  const archived = !!state.archivedAt;

  const run = async (action: "archive" | "unarchive") => {
    if (busy) return;
    setBusy(true); setError("");
    try { const { data } = await archivePost(projectId, action); apply(data); setConfirming(false); }
    catch (e) { setError(apiError(e, action === "archive" ? "프로젝트를 보관하지 못했습니다." : "보관을 해제하지 못했습니다.")); }
    finally { setBusy(false); }
  };

  return (
    <section aria-labelledby="archive-heading" className="bg-bb-surface border border-bb-border rounded-xl p-4 mb-5">
      <h2 id="archive-heading" className="text-base font-semibold text-bb-text mb-2 flex items-center gap-2"><Archive size={16} aria-hidden="true" />프로젝트 보관</h2>
      {archived ? (
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="text-sm text-bb-text2">{state.archivedNotice}</p>
          <button type="button" onClick={() => run("unarchive")} disabled={busy}
            className="rounded-lg border border-bb-border bg-bb-surface px-4 py-2 text-sm font-medium hover:bg-bb-surface2 disabled:opacity-50">
            {busy ? "해제하는 중…" : "보관 해제"}
          </button>
        </div>
      ) : confirming ? (
        <div role="alertdialog" aria-labelledby="archive-confirm" className="rounded-lg border border-amber-500/40 bg-amber-500/10 p-3">
          <p id="archive-confirm" className="text-sm text-bb-text">이 프로젝트를 보관할까요? 보관하면 팀원 모두 기록을 보고 내려받을 수만 있고, 업무·제출물·회의·파일·AI 실행은 바꿀 수 없습니다. 팀장이 해제하면 다시 쓸 수 있습니다.</p>
          <div className="mt-3 flex gap-2">
            <button type="button" onClick={() => run("archive")} disabled={busy}
              className="rounded-lg bg-amber-600 px-4 py-2 text-sm font-medium text-white hover:bg-amber-700 disabled:opacity-50">
              {busy ? "보관하는 중…" : "보관하기"}
            </button>
            <button type="button" onClick={() => setConfirming(false)} disabled={busy}
              className="rounded-lg border border-bb-border bg-bb-surface px-4 py-2 text-sm hover:bg-bb-surface2">취소</button>
          </div>
        </div>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="text-sm text-bb-text2">끝난 프로젝트를 보관하면 기록은 그대로 남고 보기만 됩니다. 다시 쓰려면 보관을 해제하세요.</p>
          <button type="button" onClick={() => setConfirming(true)}
            className="rounded-lg border border-bb-border bg-bb-surface px-4 py-2 text-sm font-medium hover:bg-bb-surface2">프로젝트 보관</button>
        </div>
      )}
      {error && <p role="alert" className="mt-3 text-sm text-red-600">{error}</p>}
    </section>
  );
}

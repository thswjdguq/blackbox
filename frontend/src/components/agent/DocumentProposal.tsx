"use client";

import { useEffect, useRef, useState } from "react";
import Link from "next/link";
import { ArrowDown, ArrowUp, Plus, Trash2 } from "lucide-react";
import api from "@/lib/api";
import { saveProposal } from "@/lib/api/agent";
import { apiError } from "@/lib/apiError";
import { onSessionReset, sessionGeneration } from "@/lib/sessionCache";
import { useAgentStore } from "@/lib/store/agentStore";
import type { DocumentDraftContent, DocumentOutlineContent, Proposal } from "@/types/agent";

/** K-59 3장 */
export type DocumentProposal = Extract<Proposal, { kind: "DOCUMENT_OUTLINE" | "DOCUMENT_DRAFT" }>;
export const isDocumentProposal = (p: Proposal): p is DocumentProposal => p.kind === "DOCUMENT_OUTLINE" || p.kind === "DOCUMENT_DRAFT";

const SECTIONS_MAX = 6, TITLE_MAX = 255, SECTION_TITLE_MAX = 100, NOTE_MAX = 500, BODY_MAX = 1200;
/** 서버 DocxWriter.MISSING과 같은 모양(콜론 앞 공백·전각 콜론, 줄을 넘지 않음). 화면은 눈에 띄게 표시만 하고 개수는 서버 값을 쓴다 */
const NEEDS = /\[작성 필요\s*[:：][^\]\n]*\]/g;

// 근거의 업무·회의 제목. 같은 프로젝트를 여러 카드가 보면 한 번만 부른다
type Titles = { tasks: Record<string, string>; meetings: Record<string, string> };
const titleCache = new Map<string, { at: number; forced: boolean; titles: Promise<Titles> }>();
onSessionReset(() => titleCache.clear());
/**
 * force: 받아 둔 목록에 없는 id가 있을 때(카드를 본 뒤 만든 업무·회의). 처음 목록을 받은 직후라도 다시 부른다.
 * 여러 카드가 정말 없는 id로 동시에 부르면 3초 안의 다시 부르기 한 번을 함께 쓴다
 */
function loadTitles(projectId: string, force = false): Promise<Titles> {
  const hit = titleCache.get(projectId);
  if (hit && (!force || (hit.forced && Date.now() - hit.at < 3000))) return hit.titles;
  const titles = Promise.all([
    api.get<{ id: string; title: string }[] | { content: { id: string; title: string }[] }>(`/projects/${projectId}/tasks`).then(({ data }) => (Array.isArray(data) ? data : data.content)),
    api.get<{ id: string; title: string }[]>(`/projects/${projectId}/meetings`).then(({ data }) => data),
  ]).then(([tasks, meetings]) => ({
    tasks: Object.fromEntries(tasks.map((t) => [t.id, t.title])),
    meetings: Object.fromEntries(meetings.map((m) => [m.id, m.title])),
  }));
  const entry = { at: Date.now(), forced: force, titles };
  titles.catch(() => { if (titleCache.get(projectId) === entry) titleCache.delete(projectId); });
  titleCache.set(projectId, entry);
  return titles;
}
/** 근거 id들의 제목. 받아 둔 목록에 없는 id가 있으면 한 번 다시 부른다. 부르기 전에는 null */
function useTitles(projectId: string, taskIds: string[], meetingIds: string[]) {
  const key = `${projectId}#${taskIds.join(",")}|${meetingIds.join(",")}`;
  const [loaded, setLoaded] = useState<{ key: string; titles: Titles } | null>(null);
  useEffect(() => {
    const [t, m] = key.split("#")[1].split("|").map((s) => (s ? s.split(",") : []));
    if (!t.length && !m.length) return;
    let alive = true;
    const gen = sessionGeneration();
    (async () => {
      let titles = await loadTitles(projectId);
      if (t.some((id) => !titles.tasks[id]) || m.some((id) => !titles.meetings[id])) titles = await loadTitles(projectId, true);
      if (alive && gen === sessionGeneration()) setLoaded({ key, titles });
    })().catch(() => {});
    return () => { alive = false; };
  }, [projectId, key]);
  return loaded?.key === key ? loaded.titles : null;
}

/** 요구사항 이름. 받아 둔 제출물 목록에 없는 id가 있으면(목록을 받은 뒤 더해진 요구사항) 한 번 다시 부른다 */
function useRequirementNames(projectId: string, deliverableId: string, ids: string[]) {
  const loadDeliverables = useAgentStore((s) => s.loadDeliverables);
  const deliverables = useAgentStore((s) => s.deliverables[projectId]);
  useEffect(() => { loadDeliverables(projectId); }, [projectId, loadDeliverables]);
  const reqs = deliverables?.find((d) => d.id === deliverableId)?.requirements ?? [];
  const key = `${projectId}#${ids.join(",")}`;
  const missing = !!deliverables && ids.some((id) => !reqs.some((r) => r.id === id));
  const refreshed = useRef(new Set<string>());
  useEffect(() => {
    if (!missing || refreshed.current.has(key)) return;
    refreshed.current.add(key);
    void loadDeliverables(projectId, true);
  }, [missing, key, projectId, loadDeliverables]);
  // 목록이 오기 전에는 "…". 다시 불러도 없으면 지워졌다고 단정하지 않고 찾을 수 없다고만 한다
  if (!deliverables) return () => "…";
  return (id: string) => reqs.find((r) => r.id === id)?.content ?? "찾을 수 없는 요구사항";
}

/** 본문의 "[작성 필요: …]"를 표시해 보인다 */
function Marked({ text }: { text: string }) {
  const parts: React.ReactNode[] = [];
  let last = 0;
  for (const m of text.matchAll(NEEDS)) {
    if (m.index! > last) parts.push(text.slice(last, m.index));
    parts.push(<mark key={m.index} data-testid="needs-mark" className="rounded bg-amber-500/20 px-1 font-medium text-amber-700 dark:text-amber-300">{m[0]}</mark>);
    last = m.index! + m[0].length;
  }
  parts.push(text.slice(last));
  return <>{parts}</>;
}

/**
 * 본문을 문단과 목록 항목으로 나눈다. 서버 DocxWriter.blocks와 같은 규칙이라 화면과 .docx가 같다(K-59 4장):
 * 빈 줄이 문단의 경계, "- "로 시작하는 줄은 그 줄 하나가 목록 항목(앞 문단을 끊는다), 내용 없는 "- " 줄은 버린다
 */
/** Java의 \R과 같은 줄바꿈: \r\n, \n, \r, \v, \f, U+0085, U+2028, U+2029 */
const LINE_BREAK = new RegExp("\\r\\n|[\\n\\r\\v\\f" + String.fromCharCode(0x85, 0x2028, 0x2029) + "]");
export function bodyBlocks(body: string): { item: boolean; text: string }[] {
  const out: { item: boolean; text: string }[] = [];
  let current: string[] = [];
  for (const line of body.split(LINE_BREAK)) {
    const item = line.startsWith("- ");
    if (!line.trim() || item) {
      if (current.length) { out.push({ item: false, text: current.join("\n") }); current = []; }
      const content = item ? line.slice(2).trim() : "";
      if (content) out.push({ item: true, text: content });
      continue;
    }
    current.push(line.trim());
  }
  if (current.length) out.push({ item: false, text: current.join("\n") });
  return out;
}

function Body({ text }: { text: string }) {
  // 이어진 목록 항목은 한 목록으로 묶는다
  const groups: ({ item: boolean; text: string } | { item: boolean; text: string }[])[] = [];
  for (const b of bodyBlocks(text)) {
    const last = groups.at(-1);
    if (b.item && Array.isArray(last)) last.push(b);
    else groups.push(b.item ? [b] : b);
  }
  return (
    <div className="space-y-2">
      {groups.map((g, i) => Array.isArray(g)
        ? <ul key={i} className="list-disc space-y-0.5 pl-5">{g.map((b, j) => <li key={j}><Marked text={b.text} /></li>)}</ul>
        : <p key={i} className="whitespace-pre-wrap"><Marked text={g.text} /></p>)}
    </div>
  );
}

/** 접힌 줄에 보일 요약 */
export function documentCounts(p: DocumentProposal, stageTitle: (id: string | null) => string) {
  const n = p.content.sections.length;
  return p.kind === "DOCUMENT_OUTLINE"
    ? `장 ${n} · ${stageTitle(p.content.deliverableId)}`
    : `장 ${n} · 작성 필요 ${p.content.missingCount ?? 0}곳 · ${stageTitle(p.content.deliverableId)}`;
}

export function DocumentProposalBody({ proposal: p, projectId, onNavigate }: { proposal: DocumentProposal; projectId: string; onNavigate: () => void }) {
  const draftSources = p.kind === "DOCUMENT_DRAFT" ? p.content.sections.map((s) => s.sources) : [];
  const requirementIds = p.kind === "DOCUMENT_OUTLINE"
    ? [...p.content.sections.flatMap((s) => s.requirementIds), ...(p.content.uncoveredRequirementIds ?? [])]
    : draftSources.flatMap((s) => s.requirementIds);
  const requirement = useRequirementNames(projectId, p.content.deliverableId, requirementIds);
  const titles = useTitles(projectId, draftSources.flatMap((s) => s.taskIds), draftSources.flatMap((s) => s.meetingIds));
  const base = `/projects/${projectId}`;

  if (p.kind === "DOCUMENT_OUTLINE") {
    const uncovered = p.content.uncoveredRequirementIds ?? [];
    return (
      <div className="space-y-2 text-xs" data-testid="document-outline">
        <p className="font-medium text-bb-text">{p.content.title}</p>
        <ol className="list-decimal space-y-2 pl-5 text-bb-text">
          {p.content.sections.map((s, i) => (
            <li key={i}>
              <p className="font-medium">{s.title}</p>
              {s.requirementIds.length > 0 && <p className="text-bb-text2">요구사항: {s.requirementIds.map(requirement).join(" · ")}</p>}
              {s.note && <p className="whitespace-pre-wrap text-bb-text2">{s.note}</p>}
            </li>
          ))}
        </ol>
        {uncovered.length > 0 && (
          <div data-testid="uncovered" className="rounded-lg border border-amber-500/40 bg-amber-500/10 p-2 text-amber-700 dark:text-amber-300">
            <p className="font-medium">어느 장에도 걸리지 않은 필수 요구사항 {uncovered.length}</p>
            <ul className="mt-1 list-disc pl-4">{uncovered.map((id) => <li key={id}>{requirement(id)}</li>)}</ul>
          </div>
        )}
      </div>
    );
  }

  const missing = p.content.missingCount ?? 0;
  return (
    <div className="space-y-3 text-xs" data-testid="document-draft">
      <p className="font-medium text-bb-text">{p.content.title}</p>
      <p data-testid="missing-count" className={missing > 0 ? "font-medium text-amber-700 dark:text-amber-300" : "text-bb-text2"}>
        {missing > 0 ? `작성 필요 ${missing}곳 · 채택하기 전에 채우거나, 파일로 받은 뒤 채우세요` : "작성 필요로 남긴 곳이 없습니다"}
      </p>
      {p.content.sections.map((s, i) => {
        const src = s.sources;
        const count = src.taskIds.length + src.meetingIds.length + src.requirementIds.length;
        return (
          <section key={i} aria-label={`${i + 1}장 ${s.title}`} className="rounded-lg border border-bb-border bg-bb-surface p-2 text-bb-text">
            <p className="font-medium">{i + 1}. {s.title}</p>
            <div className="mt-1"><Body text={s.body} /></div>
            <p className="mt-2 text-bb-text2">
              근거{count === 0 && " 없음"}
              {src.taskIds.map((id) => <Link key={id} href={`${base}/board?task=${id}`} onClick={onNavigate} className="ml-2 text-bb-primary underline">업무 「{titles ? titles.tasks[id] ?? "찾을 수 없는 업무" : "…"}」</Link>)}
              {src.meetingIds.map((id) => <Link key={id} href={`${base}/meetings/${id}`} onClick={onNavigate} className="ml-2 text-bb-primary underline">회의 「{titles ? titles.meetings[id] ?? "찾을 수 없는 회의" : "…"}」</Link>)}
              {src.requirementIds.map((id) => <span key={id} className="ml-2">요구사항 「{requirement(id)}」</span>)}
            </p>
          </section>
        );
      })}
    </div>
  );
}

/** 서버가 채우는 칸은 보내지 않는다(고칠 때마다 서버가 다시 계산한다) */
function editable(p: DocumentProposal): Proposal["content"] {
  if (p.kind === "DOCUMENT_OUTLINE") {
    const { uncoveredRequirementIds: _u, ...rest } = p.content;
    void _u;
    return rest;
  }
  const { missingCount: _m, ...rest } = p.content;
  void _m;
  return rest;
}

/**
 * 카드 고치기(K-59 7장). 목차: 장 빼기·더하기·순서 바꾸기·제목·메모. 초안: 장 빼기·순서 바꾸기·제목·본문.
 * 장의 요구사항과 근거 id는 그대로 둔다(근거는 서버가 다시 거른다).
 */
export function DocumentProposalEditor({ proposal: p, projectId, onDone }: { proposal: DocumentProposal; projectId: string; onDone: () => void }) {
  const putProposal = useAgentStore((s) => s.putProposal);
  const [content, setContent] = useState(() => editable(p) as DocumentOutlineContent | DocumentDraftContent);
  const [busy, setBusy] = useState(false), [error, setError] = useState("");
  const outline = p.kind === "DOCUMENT_OUTLINE";
  const sections = content.sections as (DocumentOutlineContent["sections"][number] | DocumentDraftContent["sections"][number])[];
  const setSections = (next: typeof sections) => setContent({ ...content, sections: next } as typeof content);
  const update = (i: number, patch: object) => setSections(sections.map((s, j) => (j === i ? { ...s, ...patch } : s)));
  const move = (i: number, d: -1 | 1) => { const next = [...sections]; [next[i], next[i + d]] = [next[i + d], next[i]]; setSections(next); };
  const empty = !content.title.trim() || sections.length === 0 || sections.some((s) => !s.title.trim() || (!outline && !("body" in s && s.body.trim())));

  const save = async () => {
    if (empty) return;
    setBusy(true); setError("");
    const generation = sessionGeneration();
    try {
      const { data } = await saveProposal(projectId, p.id, content as Proposal["content"]);
      if (generation !== sessionGeneration()) return;
      putProposal(data); onDone();
    } catch (e) { if (generation === sessionGeneration()) setError(apiError(e, "제안을 고치지 못했습니다.")); }
    finally { setBusy(false); }
  };
  const input = "mt-1 block w-full rounded-lg border border-bb-border bg-bb-surface p-2 text-xs";
  const iconBtn = "rounded p-1 text-bb-text2 hover:bg-bb-surface2 hover:text-bb-text disabled:opacity-30";
  return (
    <form aria-label="제안 고치기" className="space-y-3" onSubmit={(e) => { e.preventDefault(); void save(); }}>
      <label className="block text-xs text-bb-text2">문서 제목
        <input aria-label="문서 제목" value={content.title} maxLength={TITLE_MAX} className={input} onChange={(e) => setContent({ ...content, title: e.target.value })} />
      </label>
      <ol className="space-y-2">
        {sections.map((s, i) => (
          <li key={i} data-testid="edit-section" className="rounded-lg border border-bb-border p-2">
            <div className="flex items-center gap-1">
              <span className="text-xs text-bb-text2">{i + 1}장</span>
              <span className="ml-auto" />
              <button type="button" aria-label={`${i + 1}장 위로`} disabled={i === 0} onClick={() => move(i, -1)} className={iconBtn}><ArrowUp size={14} /></button>
              <button type="button" aria-label={`${i + 1}장 아래로`} disabled={i === sections.length - 1} onClick={() => move(i, 1)} className={iconBtn}><ArrowDown size={14} /></button>
              <button type="button" aria-label={`${i + 1}장 빼기`} disabled={sections.length === 1} onClick={() => setSections(sections.filter((_, j) => j !== i))} className={iconBtn}><Trash2 size={14} /></button>
            </div>
            <label className="block text-xs text-bb-text2">장 제목
              <input aria-label={`${i + 1}장 제목`} value={s.title} maxLength={SECTION_TITLE_MAX} className={input} onChange={(e) => update(i, { title: e.target.value })} />
            </label>
            {"body" in s ? (
              <label className="mt-1 block text-xs text-bb-text2">본문 ({s.body.length}/{BODY_MAX}자, 빈 줄로 문단, 줄 맨 앞 “- ”로 목록)
                <textarea aria-label={`${i + 1}장 본문`} value={s.body} rows={6} maxLength={BODY_MAX} className={input} onChange={(e) => update(i, { body: e.target.value })} />
              </label>
            ) : (
              <label className="mt-1 block text-xs text-bb-text2">메모
                <textarea aria-label={`${i + 1}장 메모`} value={s.note ?? ""} rows={2} maxLength={NOTE_MAX} className={input} onChange={(e) => update(i, { note: e.target.value })} />
              </label>
            )}
          </li>
        ))}
      </ol>
      {outline && (
        <button type="button" disabled={sections.length >= SECTIONS_MAX} onClick={() => setSections([...sections, { title: "", requirementIds: [], note: "" }])}
          className="inline-flex items-center gap-1 rounded-lg border border-bb-border px-2.5 py-1 text-xs text-bb-text2 hover:bg-bb-surface2 disabled:opacity-50">
          <Plus size={12} />장 더하기{sections.length >= SECTIONS_MAX && ` (최대 ${SECTIONS_MAX}개)`}
        </button>
      )}
      <p className="text-xs text-bb-text2">{outline ? "장에 걸린 요구사항은 그대로 둡니다." : "장의 근거는 그대로 두고, 서버가 다시 확인합니다."} 저장하면 {outline ? "다루지 않은 필수 요구사항" : "작성 필요 개수"}를 서버가 다시 셉니다.</p>
      {empty && <p className="text-xs text-amber-600 dark:text-amber-400">문서 제목과 장 제목{outline ? "" : "·본문"}을 모두 채워야 저장할 수 있습니다.</p>}
      {error && <p role="alert" className="text-xs text-red-400">{error}</p>}
      <div className="flex gap-2">
        <button type="submit" disabled={busy || empty} className="rounded-lg bg-bb-primary px-3 py-1.5 text-xs text-white disabled:opacity-50">{busy ? "저장 중…" : "저장"}</button>
        <button type="button" disabled={busy} onClick={onDone} className="rounded-lg border border-bb-border px-3 py-1.5 text-xs">취소</button>
      </div>
    </form>
  );
}

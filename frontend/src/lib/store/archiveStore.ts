import { create } from "zustand";
import api from "@/lib/api";
import { onSessionReset, sessionGeneration } from "@/lib/sessionCache";

/** K-60 4장. 프로젝트 응답의 보관 칸. archivedNotice는 화면이 그대로 보이는 서버 문장이다 */
export interface ArchiveState { archivedAt: string | null; archivedNotice: string | null }
type ProjectArchiveFields = { id: string } & ArchiveState;

interface ArchiveStore {
  /** 프로젝트별 보관 상태. 아직 모르면 undefined */
  byProject: Record<string, ArchiveState | undefined>;
  /** 프로젝트를 다시 읽는다. 같은 프로젝트를 동시에 부르면 한 번만 보낸다 */
  load: (projectId: string) => Promise<void>;
  /** 보관·해제 응답이나 다른 곳에서 받은 프로젝트로 바로 바꾼다 */
  apply: (project: ProjectArchiveFields) => void;
}

const pending = new Map<string, Promise<void>>();
// 요청을 보낸 뒤 apply로 더 새로운 값이 들어오면 늦게 온 조회를 버린다
const revision = new Map<string, number>();

export const useArchiveStore = create<ArchiveStore>((set) => ({
  byProject: {},
  load: (projectId) => {
    const running = pending.get(projectId);
    if (running) return running;
    const ticket = revision.get(projectId) ?? 0, gen = sessionGeneration();
    const p = api.get<ProjectArchiveFields>(`/projects/${projectId}`)
      .then(({ data }) => {
        if (gen !== sessionGeneration() || ticket !== (revision.get(projectId) ?? 0)) return;
        set((s) => ({ byProject: { ...s.byProject, [projectId]: { archivedAt: data.archivedAt ?? null, archivedNotice: data.archivedNotice ?? null } } }));
      })
      .catch(() => { /* 안내만 못 띄운다. 쓰기는 서버가 409로 막는다 */ })
      .finally(() => { pending.delete(projectId); });
    pending.set(projectId, p);
    return p;
  },
  apply: (project) => {
    revision.set(project.id, (revision.get(project.id) ?? 0) + 1);
    pending.delete(project.id);
    set((s) => ({ byProject: { ...s.byProject, [project.id]: { archivedAt: project.archivedAt ?? null, archivedNotice: project.archivedNotice ?? null } } }));
  },
}));

onSessionReset(() => { pending.clear(); revision.clear(); useArchiveStore.setState({ byProject: {} }); });

/** 화면을 연 뒤 다른 사람이 보관해 쓰기가 409 PROJECT_ARCHIVED로 막히면, 그 프로젝트를 다시 읽어 상단 안내를 띄운다 */
export const PROJECT_ARCHIVED_EVENT = "project-archived";
if (typeof window !== "undefined") {
  window.addEventListener(PROJECT_ARCHIVED_EVENT, (e) => {
    const projectId = (e as CustomEvent<string>).detail;
    if (projectId) void useArchiveStore.getState().load(projectId);
  });
}

export function archivePost(projectId: string, action: "archive" | "unarchive") {
  return api.post<ProjectArchiveFields>(`/projects/${projectId}/${action}`);
}

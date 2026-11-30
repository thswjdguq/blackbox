"use client";

import { useCallback, useEffect, useState } from "react";
import { useParams, useRouter } from "next/navigation";
import Link from "next/link";
import ProjectNav from "@/components/project/ProjectNav";
import Sidebar from "@/components/Sidebar";
import api from "@/lib/api";
import { blobApiError } from "@/lib/apiError";
import { getDeliverables } from "@/lib/api/deliverable";
import type { Deliverable } from "@/types/deliverable";
import ProjectWorkflow from "@/components/project/ProjectWorkflow";
import { ALERT_TONE } from "@/lib/alertTone";
import NextStepCard from "@/components/project/NextStepCard";
import { useAgentStore } from "@/lib/store/agentStore";
import { roleLabel } from "@/lib/roleLabel";
import { Task } from "@/types/task";
import { Meeting } from "@/types/meeting";
import { FileRecord, ScoreEntry, Alert } from "@/types/vault";
import { reviewItem, sortScores } from "@/lib/scoreItems";
import {
  Kanban, FileText, Files, BarChart2,
  Copy, Check, AlertTriangle,
  Calendar, ChevronRight,
  AlertCircle, Hash, Archive, Download,
} from "lucide-react";
import { loginHref } from "@/lib/loginRedirect";
import { avatarName } from "@/lib/avatarName";

// ── 타입 ─────────────────────────────────────────────────────────────────
interface ProjectDetail {
  id: string;
  name: string;
  description: string | null;
  courseName: string | null;
  semester: string | null;
  startDate: string | null;
  endDate: string | null;
  inviteCode: string;
  memberCount: number;
  myRole: string | null;
}

interface Member {
  userId: string;
  memberId: string;
  name: string;
  email: string;
  role: string;
}

// ── 날짜 포맷 ────────────────────────────────────────────────────────────
function fmtDate(iso: string | null, opts?: Intl.DateTimeFormatOptions) {
  if (!iso) return "-";
  return new Date(iso).toLocaleDateString("ko-KR", opts ?? { month: "short", day: "numeric" });
}
function fmtDateTime(iso: string | null) {
  if (!iso) return "날짜 미정";
  return new Date(iso).toLocaleDateString("ko-KR", {
    month: "short", day: "numeric", hour: "2-digit", minute: "2-digit",
  });
}

// ── 멤버 아바타 ──────────────────────────────────────────────────────────
function Avatar({ name, size = 8 }: { name: string; size?: number }) {
  const hue = name.split("").reduce((a, c) => a + c.charCodeAt(0), 0) % 360;
  const cls = `avatar-soft w-${size} h-${size} rounded-full flex items-center justify-center text-xs font-bold shrink-0 ring-2 ring-bb-bg`;
  return (
    <div className={cls} style={{ "--avatar-hue": hue } as React.CSSProperties}>
      {avatarName(name)}
    </div>
  );
}

// ── KPI 카드 ─────────────────────────────────────────────────────────────
function KpiCard({
  icon: Icon, label, value, sub, color,
}: {
  icon: React.ElementType; label: string; value: string | number; sub?: string; color: string;
}) {
  return (
    <div className="bg-bb-surface border border-bb-border rounded-xl p-4">
      <div className="flex items-start justify-between mb-3">
        <span className="text-xs font-medium text-bb-text2">{label}</span>
        <div className={`w-8 h-8 rounded-lg flex items-center justify-center ${color}`}>
          <Icon size={15} />
        </div>
      </div>
      <p className="text-2xl font-bold text-bb-text">{value}</p>
      {sub && <p className="text-xs text-bb-text2 mt-1">{sub}</p>}
    </div>
  );
}

// ── 업무 상태 배지 ─────────────────────────────────────────────────────
function StatusBadge({ status }: { status: Task["status"] }) {
  const cfg = {
    TODO:        { label: "할 일",  cls: "bg-slate-200 text-slate-800 dark:bg-slate-700 dark:text-slate-100" },
    IN_PROGRESS: { label: "진행 중", cls: "bg-indigo-500/20 text-indigo-400" },
    DONE:        { label: "완료",   cls: "bg-teal-500/15 text-teal-400" },
  }[status];
  return (
    <span className={`text-xs font-medium px-2 py-0.5 rounded-full ${cfg.cls}`}>
      {cfg.label}
    </span>
  );
}

// ── 섹션 헤더 ────────────────────────────────────────────────────────────
function SectionHeader({
  title, icon: Icon, href,
}: {
  title: string; icon: React.ElementType; href: string;
}) {
  return (
    <div className="flex items-center justify-between mb-4">
      <h2 className="text-base font-semibold text-bb-text flex items-center gap-2">
        <Icon size={16} className="text-bb-primary" />
        {title}
      </h2>
      <Link
        href={href}
        className="flex items-center gap-1 text-xs text-bb-text2 hover:text-bb-primary transition-colors"
      >
        전체 보기 <ChevronRight size={13} />
      </Link>
    </div>
  );
}

// ── 메인 ─────────────────────────────────────────────────────────────────
export default function ProjectHomePage() {
  const params    = useParams();
  const router    = useRouter();
  const projectId = params?.projectId as string;

  const [project,  setProject]  = useState<ProjectDetail | null>(null);
  const [tasks,    setTasks]    = useState<Task[]>([]);
  const [meetings, setMeetings] = useState<Meeting[]>([]);
  const [files,    setFiles]    = useState<FileRecord[]>([]);
  const [scores,   setScores]   = useState<ScoreEntry[]>([]);
  const [alerts,   setAlerts]   = useState<Alert[]>([]);
  const [members,  setMembers]  = useState<Member[]>([]);
  // null: 최종 제출물 목록을 못 불러옴 → 다음 할 일 카드를 숨긴다 (잘못된 안내보다 낫다)
  const [deliverables, setDeliverables] = useState<Deliverable[] | null>(null);
  const [myUserId, setMyUserId] = useState<string | null>(null);
  const [loading,  setLoading]  = useState(true);
  const [error,    setError]    = useState("");

  // 초대코드 복사 토스트
  const [copied, setCopied] = useState(false);

  // 활동 보고서 다운로드
  const [downloading, setDownloading] = useState(false);

  const fetchAll = useCallback(async () => {
    setLoading(true);
    setError("");
    try {
      const [projRes, taskRes, meetRes, fileRes, scoreRes, alertRes, memberRes, delRes, profileRes] = await Promise.all([
        api.get<ProjectDetail>(`/projects/${projectId}`),
        api.get<Task[]>(`/projects/${projectId}/tasks`),
        api.get<Meeting[]>(`/projects/${projectId}/meetings`),
        api.get<FileRecord[]>(`/projects/${projectId}/files`).catch(() => ({ data: [] as FileRecord[] })),
        api.get<ScoreEntry[]>(`/projects/${projectId}/scores`).catch(() => ({ data: [] as ScoreEntry[] })),
        api.get<Alert[]>(`/projects/${projectId}/alerts`).catch(() => ({ data: [] as Alert[] })),
        api.get<Member[]>(`/projects/${projectId}/members`).catch(() => ({ data: [] as Member[] })),
        // 다음 할 일 안내용. 실패하면 안내 카드만 빠진다
        getDeliverables(projectId).then((r) => r.data).catch(() => null),
        api.get<{ id: string }>("/auth/profile").then((r) => r.data.id).catch(() => null),
      ]);
      setDeliverables(delRes);
      setMyUserId(profileRes);
      setProject(projRes.data);
      setTasks(taskRes.data);
      setMeetings(meetRes.data);
      setFiles(fileRes.data);
      setScores(scoreRes.data);
      setAlerts(alertRes.data);
      setMembers(memberRes.data);
    } catch (err: unknown) {
      const status = (err as { response?: { status?: number } })?.response?.status;
      if (status === 401) { router.replace(loginHref()); return; }
      if (status === 403 || status === 404) { router.replace("/dashboard"); return; }
      setError("프로젝트 정보를 불러오지 못했습니다.");
    } finally {
      setLoading(false);
    }
  }, [projectId, router]);

  const recordsVersion = useAgentStore(s => s.recordsVersion);
  useEffect(() => { fetchAll(); }, [fetchAll, recordsVersion]);

  const downloadEvidencePackage = async () => {
    if (downloading) return;
    setDownloading(true);
    try {
      const res = await api.get(`/projects/${projectId}/evidence-package`, {
        responseType: "blob",
      });
      const blob = res.data as Blob;
      const url  = URL.createObjectURL(blob);
      const a    = document.createElement("a");
      a.href     = url;
      a.download = `blackbox-evidence-${new Date().toISOString().slice(0, 10)}.zip`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      alert(await blobApiError(err, "활동 보고서 생성에 실패했습니다. 잠시 후 다시 시도해주세요."));
    } finally {
      setDownloading(false);
    }
  };

  const copyInviteCode = async () => {
    if (!project) return;
    try {
      await navigator.clipboard.writeText(project.inviteCode);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setCopied(false);
    }
  };

  // ── 로딩 스켈레톤 ──────────────────────────────────────────────────────
  if (loading) {
    return (
      <div className="min-h-screen bg-bb-bg">
        <Sidebar />
        <main className="md:ml-64 mt-14 md:mt-0 min-h-screen px-4 py-5 md:px-8 md:py-6 lg:px-12 xl:px-16">
<ProjectNav projectId={projectId} />
          <div className="animate-pulse space-y-4 max-w-5xl">
            <div className="h-8 bg-bb-surface rounded w-64 mb-2" />
            <div className="h-4 bg-bb-surface rounded w-40 mb-5" />
            <div className="grid grid-cols-4 gap-4">
              {[...Array(4)].map((_, i) => <div key={i} className="h-28 bg-bb-surface rounded-xl" />)}
            </div>
            <div className="grid grid-cols-2 gap-5 mt-6">
              <div className="h-64 bg-bb-surface rounded-xl" />
              <div className="h-64 bg-bb-surface rounded-xl" />
            </div>
          </div>
        </main>
      </div>
    );
  }

  if (error || !project) {
    return (
      <div className="min-h-screen bg-bb-bg">
        <Sidebar />
        <main className="md:ml-64 mt-14 md:mt-0 min-h-screen px-4 py-5 md:px-8 md:py-6 lg:px-12 xl:px-16 flex items-center justify-center">
<ProjectNav projectId={projectId} />
          <div className="text-center">
            <AlertCircle size={32} className="text-red-400 mx-auto mb-3" />
            <p className="text-sm text-red-400">{error || "프로젝트를 찾을 수 없습니다"}</p>
            <button
              onClick={() => router.push("/dashboard")}
              className="mt-4 text-xs text-bb-text2 hover:text-bb-text underline"
            >
              내 프로젝트로 돌아가기
            </button>
          </div>
        </main>
      </div>
    );
  }

  // ── 집계 ─────────────────────────────────────────────────────────────
  const todoCount  = tasks.filter((t) => t.status === "TODO").length;
  const progCount  = tasks.filter((t) => t.status === "IN_PROGRESS").length;
  const doneCount  = tasks.filter((t) => t.status === "DONE").length;
  const totalTasks = tasks.length;
  const doneRate   = totalTasks > 0 ? Math.round((doneCount / totalTasks) * 100) : 0;

  const fullCount  = scores.filter((s) => s.participationLevel === "FULL").length;

  const recentTasks    = [...tasks].sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)).slice(0, 3);
  const recentMeetings = meetings.slice(0, 3);
  const recentFiles    = files.slice(0, 3);
  // 서버가 해제되지 않은 경보만 준다(findActiveByProject). 읽음은 팀이 함께 쓰는 알림 표시라 여기서 거르지 않는다.
  // 거르면 누가 알림에서 연 경보만 팀원 배지에서 사라져 기여도 화면·PDF와 달라진다(main #136)
  const activeAlerts   = alerts;

  const ALERT_LABEL: Record<string, string> = {
    FREE_RIDE: "참여 기록 확인",
    OVERLOAD:  "과부하 위험",
    DROPOUT:   "이탈 감지",
    TAMPER:    "파일 변조",
  };

  return (
    <div className="min-h-screen bg-bb-bg">
      <Sidebar />

      <main className="md:ml-64 mt-14 md:mt-0 min-h-screen px-4 py-5 md:px-8 md:py-6 lg:px-12 xl:px-16">
<ProjectNav projectId={projectId} />
        <div className="max-w-5xl">

          {/* ── 프로젝트 헤더 ───────────────────────────────────────────── */}
          <div className="border-b border-bb-border pb-7 mb-7">
            <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
              {/* 제목 + 메타. 휴대폰에서는 오른쪽 칸에 밀려 잘리지 않게 위아래로 쌓는다 */}
              <div className="flex-1 min-w-0">
                <div className="flex items-center gap-3 flex-wrap mb-1">
                  <h1 className="text-2xl font-bold text-bb-text break-words min-w-0">{project.name}</h1>
                  {/* 건강도 배지 */}
                  <span className="text-xs px-2.5 py-1 rounded-md bg-bb-surface border border-bb-border text-bb-text2">프로젝트 공간</span>
                </div>
                <div className="flex flex-wrap items-center gap-3 text-xs text-bb-text2 mt-1">
                  {project.courseName && <span>{project.courseName}</span>}
                  {project.semester   && <span>· {project.semester}</span>}
                  {project.endDate    && (
                    <span className="flex items-center gap-1">
                      · <Calendar size={11} /> 마감 {fmtDate(project.endDate, { year: "numeric", month: "long", day: "numeric" })}
                    </span>
                  )}
                  {project.myRole && (
                    <span className="px-2 py-0.5 rounded-full bg-indigo-500/10 text-indigo-400 font-medium">
                      {roleLabel(project.myRole)}
                    </span>
                  )}
                </div>
                {project.description && (
                  <p className="text-sm text-bb-text2 mt-2 leading-relaxed">{project.description}</p>
                )}
              </div>

              {/* 우측: 초대코드 + 멤버 아바타 */}
              <div className="flex flex-col items-start gap-3 shrink-0 sm:items-end">
                {/* 초대코드 복사 버튼 */}
                <button
                  onClick={copyInviteCode}
                  aria-label="팀원 초대 코드 복사"
                  className="flex items-center gap-2 px-3 py-2 bg-bb-bg border border-bb-border
                             hover:border-indigo-500/40 hover:bg-indigo-500/5
                             rounded-xl text-xs text-bb-text2 hover:text-bb-text transition-all group"
                >
                  <span>팀원 초대</span>
                  <Hash size={12} className="text-bb-text2 group-hover:text-indigo-400 transition-colors" />
                  <span className="font-mono font-semibold tracking-widest text-bb-text">
                    {project.inviteCode}
                  </span>
                  {copied
                    ? <Check size={13} className="text-green-400" />
                    : <Copy size={13} className="text-bb-text2 group-hover:text-indigo-400 transition-colors" />
                  }
                </button>

                {/* 멤버 아바타 스택 */}
                {members.length > 0 && (
                  <div className="flex items-center">
                    <div className="flex gap-1">{/* 두 글자 이니셜이 겹쳐 읽히지 않아 띄운다 */}
                      {members.slice(0, 5).map((m) => (
                        <Avatar key={m.userId} name={m.name} size={8} />
                      ))}
                    </div>
                    {members.length > 5 && (
                      <span className="ml-2 text-xs text-bb-text2">+{members.length - 5}</span>
                    )}
                    <span className="ml-2 text-xs text-bb-text2">{members.length}명</span>
                  </div>
                )}
              </div>
            </div>

            {/* 복사 성공 토스트 인라인 */}
            {copied && (
              <div className="mt-3 flex items-center gap-2 text-xs text-green-400">
                <Check size={12} />
                초대 코드가 클립보드에 복사됐습니다
              </div>
            )}
          </div>

          {deliverables && (
            <NextStepCard
              projectId={projectId}
              deliverables={deliverables}
              tasks={tasks}
              canWrite={["LEADER", "MEMBER"].includes(members.find((m) => m.userId === myUserId)?.role ?? "")}
            />
          )}
          {/* ── 연동 온보딩 배너 ─────────────────────────────────────────── */}
          <ProjectWorkflow />

          {/* ── 두 열 그리드: 업무 + 회의 ─────────────────────────────── */}
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-5 mb-5">

            {/* 업무 현황 */}
            <div className="bg-bb-surface border border-bb-border rounded-xl p-4">
              <SectionHeader
                title="업무 현황"
                icon={Kanban}
                href={`/projects/${projectId}/board`}
              />

              {/* 상태별 카운트 */}
              <div className="grid grid-cols-3 gap-2 mb-5">
                {[
                  { label: "할 일",   count: todoCount,  dot: "bg-slate-700 dark:bg-slate-300", text: "text-bb-text" },
                  { label: "진행 중", count: progCount,  dot: "bg-indigo-500", text: "text-indigo-600 dark:text-indigo-400" },
                  { label: "완료",   count: doneCount,  dot: "bg-teal-400",   text: "text-teal-600 dark:text-teal-400" },
                ].map(({ label, count, dot, text }) => (
                  <div key={label} className="bg-bb-bg rounded-xl p-3 text-center">
                    <div className="flex items-center justify-center gap-1.5 mb-1">
                      <div className={`w-2 h-2 rounded-full ${dot}`} />
                      <span className="text-xs text-bb-text2">{label}</span>
                    </div>
                    <p className={`text-xl font-bold ${text}`}>{count}</p>
                  </div>
                ))}
              </div>

              {/* 최근 업무 */}
              {recentTasks.length === 0 ? (
                <p className="text-xs text-bb-text2 text-center py-4">등록된 업무가 없습니다</p>
              ) : (
                <div className="space-y-2">
                  {recentTasks.map((t) => (
                    <div
                      key={t.id}
                      className="flex items-center gap-3 p-2.5 rounded-lg bg-bb-bg/50 hover:bg-bb-bg transition-colors"
                    >
                      <div className="flex-1 min-w-0">
                        <p className="text-sm text-bb-text truncate">{t.title}</p>
                        {t.assignees.length > 0 && (
                          <p className="text-xs text-bb-text2 mt-0.5 truncate">
                            👤 {t.assignees.map((a) => a.name).join(", ")}
                          </p>
                        )}
                      </div>
                      <StatusBadge status={t.status} />
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* 최근 회의 */}
            <div className="bg-bb-surface border border-bb-border rounded-xl p-4">
              <SectionHeader
                title="최근 회의"
                icon={FileText}
                href={`/projects/${projectId}/meetings`}
              />

              {recentMeetings.length === 0 ? (
                <div className="flex flex-col items-center justify-center py-8 text-center">
                  <FileText size={28} className="text-slate-600 mb-2" />
                  <p className="text-xs text-bb-text2">아직 회의가 없습니다</p>
                </div>
              ) : (
                <div className="space-y-2">
                  {recentMeetings.map((m) => (
                    <Link
                      key={m.id}
                      href={`/projects/${projectId}/meetings/${m.id}`}
                      className="flex items-center gap-3 p-2.5 rounded-lg bg-bb-bg/50
                                 hover:bg-bb-bg transition-colors group"
                    >
                      <div className="w-8 h-8 rounded-lg bg-indigo-500/10 flex items-center justify-center shrink-0
                                      group-hover:bg-indigo-500/20 transition-colors">
                        <FileText size={14} className="text-indigo-400" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <p className="text-sm font-medium text-bb-text truncate">{m.title}</p>
                        <p className="text-xs text-bb-text2 mt-0.5">
                          {fmtDateTime(m.meetingDate)}
                        </p>
                      </div>
                      {/* Notion 동기화 배지 */}
                      {m.notionPageId && (
                        <span className="flex items-center gap-1 text-xs font-medium px-1.5 py-0.5
                                         rounded-full bg-slate-800 border border-slate-600 text-slate-400 shrink-0">
                          <span className="font-bold bg-white text-[#191919] px-0.5 rounded text-[7px]">N</span>
                          동기화
                        </span>
                      )}
                    </Link>
                  ))}
                </div>
              )}
            </div>
          </div>

          <details className="mb-5 rounded-xl border border-bb-border bg-bb-surface p-4"><summary className="cursor-pointer text-sm font-semibold">팀 활동·자료 더 보기</summary><div className="mt-5">
          {/* ── KPI 4개 ──────────────────────────────────────────────────── */}
          <div className="grid grid-cols-2 sm:grid-cols-4 gap-4 mb-5">
            <KpiCard
              icon={Kanban}
              label="업무 완료율"
              value={`${doneRate}%`}
              sub={`${doneCount} / ${totalTasks}개 완료`}
              color="bg-indigo-500/10 text-indigo-400"
            />
            <KpiCard
              icon={FileText}
              label="전체 회의"
              value={meetings.length}
              sub={meetings.length > 0 ? `최근: ${fmtDate(meetings[0]?.meetingDate)}` : "아직 없음"}
              color="bg-teal-500/10 text-teal-400"
            />
            <KpiCard
              icon={Files}
              label="업로드 파일"
              value={files.length}
              sub={files.length > 0 ? `최근: ${files[0]?.fileName}` : "아직 없음"}
              color="bg-purple-500/10 text-purple-400"
            />
            <KpiCard
              icon={BarChart2}
              label="전체 참여"
              value={scores.length > 0 ? `${fullCount}명` : "-"}
              sub={scores.length > 0 ? `${scores.length}명 중 전체참여` : "재계산 필요"}
              color="bg-amber-500/10 text-amber-400"
            />
          </div>

          {/* ── 기여도 현황 ──────────────────────────────────────────────── */}
          <div className="bg-bb-surface border border-bb-border rounded-xl p-4 mb-5">
            <SectionHeader
              title="기여도 현황"
              icon={BarChart2}
              href={`/projects/${projectId}/analytics`}
            />

            {scores.length === 0 ? (
              <p className="text-xs text-bb-text2 text-center py-4">
                아직 참여 데이터가 없습니다. 업무와 회의 참석 기록이 쌓이면 확인할 수 있습니다.
              </p>
            ) : (
              <div className="space-y-2">
                {sortScores(scores).map((s) => {
                  const memberAlert = activeAlerts.find((a) => a.userId === s.userId);
                  const review = reviewItem(s);
                  const alertTone = ALERT_TONE[memberAlert?.severity ?? "LOW"] ?? ALERT_TONE.LOW;
                  const levelCfg = {
                    FULL:    { label: "전체 참여", cls: "text-teal-400 bg-teal-500/10 border-teal-500/25" },
                    PARTIAL: { label: "부분 참여", cls: "text-yellow-400 bg-yellow-500/10 border-yellow-500/25" },
                    NONE:    { label: "집계 기록 적음",    cls: "text-bb-text2 bg-bb-surface2 border-bb-border" },
                  }[s.participationLevel];
                  return (
                    <div key={s.userId} className="flex items-center gap-3 p-2 rounded-lg bg-bb-bg/40">
                      <Avatar name={s.name} size={7} />
                      <span className="text-xs font-medium text-bb-text flex-1 truncate">{s.name}</span>
                      <div className="flex items-center gap-2 shrink-0">
                        {memberAlert && (
                          <span className={`flex items-center gap-1 text-xs border px-2 py-0.5 rounded-full ${alertTone.color} ${alertTone.bg}`}>
                            <AlertTriangle size={9} />
                            {alertTone.label} · {ALERT_LABEL[memberAlert.alertType] ?? memberAlert.alertType}
                          </span>
                        )}
                        {/* K-40 6장: 판정 배지는 그대로, 검토 참여 횟수를 함께(판정에는 넣지 않음) */}
                        {review && (
                          <span title={review.description} className="text-xs text-bb-text2 border border-bb-border px-2 py-0.5 rounded-full">
                            검토 {review.count}건
                          </span>
                        )}
                        <span className={`text-xs font-semibold px-2.5 py-0.5 rounded-full border ${levelCfg.cls}`}>
                          {levelCfg.label}
                        </span>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}

            {/* 프로젝트 전체 경보 (userId=null) */}
            {activeAlerts.filter((a) => !a.userId).map((a) => (
              <div key={a.id} className="mt-3 flex items-center gap-2 p-3 bg-red-500/5 border border-red-500/20
                                         rounded-lg text-xs text-red-400">
                <AlertTriangle size={13} />
                {a.message}
              </div>
            ))}
          </div>

          {/* ── Hash Vault ───────────────────────────────────────────────── */}
          <div className="bg-bb-surface border border-bb-border rounded-xl p-4 mb-5">
            <SectionHeader
              title="프로젝트 자료"
              icon={Files}
              href={`/projects/${projectId}/vault`}
            />

            {recentFiles.length === 0 ? (
              <div className="flex flex-col items-center justify-center py-8 text-center">
                <Files size={28} className="text-slate-600 mb-2" />
                <p className="text-xs text-bb-text2">업로드된 파일이 없습니다</p>
              </div>
            ) : (
              <div className="space-y-2">
                {recentFiles.map((f) => (
                  <div
                    key={f.id}
                    className="flex items-center gap-3 p-2.5 rounded-lg bg-bb-bg/50"
                  >
                    <div className="w-8 h-8 rounded-lg bg-purple-500/10 flex items-center justify-center shrink-0">
                      <Files size={14} className="text-purple-400" />
                    </div>
                    <div className="flex-1 min-w-0">
                      <p className="text-sm text-bb-text truncate">{f.fileName}</p>
                      <p className="text-xs text-bb-text2 mt-0.5">
                        {f.uploaderName} · {fmtDateTime(f.uploadedAt)}
                      </p>
                    </div>
                    <span className="text-xs text-bb-text2 bg-bb-bg px-2 py-0.5 rounded-full shrink-0">
                      v{f.version}
                    </span>
                  </div>
                ))}
              </div>
            )}
          </div>

          </div></details>
          {/* ── 팀플 종료 — 활동 보고서 ─────────────────────────────────── */}
          <div className="bg-bb-surface border border-bb-border rounded-2xl p-4">
            <div className="flex flex-col gap-4 sm:flex-row sm:items-start">
              <div className="flex flex-1 min-w-0 items-start gap-4">
              <div className="w-10 h-10 rounded-xl bg-bb-surface2 flex items-center justify-center shrink-0">
                <Archive size={18} className="text-bb-text2" />
              </div>
              <div className="flex-1 min-w-0">
                <h2 className="text-sm font-semibold text-bb-text mb-1">팀 활동 내보내기</h2>
                <p className="text-xs text-bb-text2 leading-relaxed">
                  팀원별 수행 근거와 집계 기준을 정리한 기여 활동 보고서, 회의록, 파일 이력을 ZIP으로 내려받습니다.
                  교수님께 공유할 참고 자료이며 학교 과제 제출은 최종본 확정 후 직접 진행하세요.
                </p>
                <ul className="mt-2 flex flex-wrap gap-2">
                  {[
                    `회의록 ${meetings.length}건`,
                    `파일 이력 ${files.length}건`,
                    "기여 활동 보고서 PDF",
                    "파일 버전·내용 식별값",
                  ].map((tag) => (
                    <li
                      key={tag}
                      className="text-xs px-2 py-0.5 rounded-full bg-bb-bg text-bb-text2 border border-bb-border"
                    >
                      {tag}
                    </li>
                  ))}
                </ul>
              </div>
              </div>
              <button
                onClick={downloadEvidencePackage}
                disabled={downloading}
                className="flex items-center justify-center gap-2 px-4 py-2.5 rounded-xl
                           bg-blue-700 hover:bg-blue-800 disabled:opacity-60
                           text-white text-sm font-semibold transition-colors shrink-0 self-stretch sm:self-start"
              >
                {downloading ? (
                  <>
                    <span className="w-4 h-4 border-2 border-white/40 border-t-white rounded-full animate-spin" />
                    생성 중...
                  </>
                ) : (
                  <>
                    <Download size={15} />
                    ZIP 다운로드
                  </>
                )}
              </button>
            </div>
          </div>

        </div>
      </main>
    </div>
  );
}

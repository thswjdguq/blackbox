// ── API Response Types (백엔드 DTO 1:1 매핑) ─────────────────────────────

export interface AssigneeSummary {
  userId: string;
  name: string;
  email: string;
}

export type TaskStatus = "TODO" | "IN_PROGRESS" | "DONE";
export type TaskPriority = "LOW" | "MEDIUM" | "HIGH" | "URGENT";

export interface Task {
  id: string;
  projectId: string;
  title: string;
  description: string | null;
  status: TaskStatus;
  priority: TaskPriority;
  tag: string | null;
  dueDate: string | null;       // LocalDate → "YYYY-MM-DD"
  completedAt: string | null;   // OffsetDateTime → ISO string
  createdBy: string;
  createdAt: string;
  updatedAt: string;
  assignees: AssigneeSummary[];
  deliverableId: string | null;
  deliverableTitle: string | null;
  requirementId: string | null;
  requirementContent: string | null;
  completionCriteria: string | null;
  predecessorId: string | null;
  predecessorTitle: string | null;
  attachmentRequired: boolean;
  completionRequestedAt: string | null;
  completionRequestedByName: string | null;
  /** 확인 요청 중인 요청자 ID. 요청 전·취소·보완·승인 뒤에는 null(K-58, #152) */
  completionRequestedBy: string | null;
  completionApprovedAt: string | null;
  completionApprovedByName: string | null;
  completionRejectionReason: string | null;
}


// ── Request Types ─────────────────────────────────────────────────────────

export interface CreateTaskPayload {
  title: string;
  description?: string;
  priority?: TaskPriority;
  tag?: string;
  dueDate?: string; // "YYYY-MM-DD"
  assigneeIds?: string[];
  status?: TaskStatus;
  deliverableId?: string;
  requirementId?: string;
  clearDeliverable?: boolean;
  clearRequirement?: boolean;
  completionCriteria?: string;
  predecessorId?: string;
  clearPredecessor?: boolean;
  attachmentRequired?: boolean;
}

export interface UpdateTaskStatusPayload {
  status: TaskStatus;
}

// ── Column meta ──────────────────────────────────────────────────────────

export interface KanbanColumn {
  id: TaskStatus;
  label: string;
  accent: string;      // Tailwind bg color class for header dot
  countColor: string;  // Tailwind text color for count badge
}

/** 화면 표시 이름. 업무 카드·업무 창·보드 필터·목록이 같은 말을 쓴다 */
export const TASK_STATUS_TEXT: Record<TaskStatus, string> = {
  TODO: "할 일",
  IN_PROGRESS: "진행 중",
  DONE: "완료",
};

/** 칸반 열. 이름은 TASK_STATUS_TEXT를 그대로 써서 통계·카드·목록과 같은 말로 보인다 */
export const KANBAN_COLUMNS: KanbanColumn[] = [
  { id: "TODO",        label: TASK_STATUS_TEXT.TODO,        accent: "bg-slate-700 dark:bg-slate-300", countColor: "text-slate-800 dark:text-slate-200" },
  { id: "IN_PROGRESS", label: TASK_STATUS_TEXT.IN_PROGRESS, accent: "bg-indigo-500", countColor: "text-indigo-600 dark:text-indigo-400" },
  { id: "DONE",        label: TASK_STATUS_TEXT.DONE,        accent: "bg-teal-400",   countColor: "text-teal-700 dark:text-teal-400" },
];

export const PRIORITY_TEXT: Record<TaskPriority, string> = {
  LOW: "낮음",
  MEDIUM: "보통",
  HIGH: "높음",
  URGENT: "긴급",
};

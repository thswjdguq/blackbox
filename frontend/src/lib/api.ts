import axios, { InternalAxiosRequestConfig } from "axios";
import { useAuthStore } from "@/lib/store/authStore";
import { loginHref } from "@/lib/loginRedirect";

const api = axios.create({
  baseURL: "/api",
  withCredentials: true,
  headers: { "Content-Type": "application/json" },
});

type RetryConfig = InternalAxiosRequestConfig & { _retry?: boolean };

// 응답 인터셉터: 401 시 refresh 시도
const PUBLIC_PATHS = ["/login", "/signup"];

api.interceptors.response.use(
  (res) => res,
  async (error) => {
    const original = error.config as RetryConfig;
    if (error.response?.status === 401 && !original?._retry && original?.url !== "/auth/refresh") {
      original._retry = true;
      try {
        await api.post("/auth/refresh");
        useAuthStore.getState().setTokens();
        return api(original);
      } catch {
        useAuthStore.getState().clearTokens();
        if (!PUBLIC_PATHS.includes(window.location.pathname)) {
          window.location.href = loginHref();
        }
      }
    } else if (error.response?.status === 401 && original?.url === "/auth/refresh") {
      useAuthStore.getState().clearTokens();
      if (!PUBLIC_PATHS.includes(window.location.pathname)) {
        window.location.href = loginHref();
      }
    } else if (error.response?.status === 409 && error.response?.data?.code === "PROJECT_ARCHIVED") {
      // K-60: 보관된 프로젝트에 쓰기를 시도했다. 문장은 각 화면이 서버 detail을 그대로 보이고,
      // 여기서는 그 프로젝트의 상단 안내를 띄우도록 알리기만 한다(archiveStore가 듣는다)
      // 프로젝트 id(UUID)일 때만. 초대 코드 참여(/projects/join)도 409 PROJECT_ARCHIVED지만 다시 읽을 프로젝트가 없다
      const projectId = /^\/?projects\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(?:[/?#]|$)/i.exec(original?.url ?? "")?.[1];
      if (projectId) window.dispatchEvent(new CustomEvent("project-archived", { detail: projectId }));
    }
    return Promise.reject(error);
  }
);

export default api;

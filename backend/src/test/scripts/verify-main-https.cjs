// Fixed loopback endpoint and opt-in prevent pointing this fixture-creating test at production.
const https = require('node:https');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { createHash, randomUUID } = require('node:crypto');
const origin = 'https://localhost:21443';
if (process.env.BB_HTTPS_REGRESSION !== 'synthetic-only' || !process.env.BB_REGRESSION_RESULT) {
  throw new Error('Use only the isolated 21443 stack; set BB_HTTPS_REGRESSION=synthetic-only and BB_REGRESSION_RESULT.');
}
const resultPath = process.env.BB_REGRESSION_RESULT;
const checks = [];
let fixture;
let coreResult;
let httpRequests = 0;
const password = 'Local-Regression-Only1!';
function check(name, condition) { assert.ok(condition, name); checks.push(name); }
function request(client, path, method = 'GET', body, extraHeaders = {}) {
  assert.ok(path.startsWith('/') && !path.startsWith('//'), 'local path only');
  const payload = body === undefined ? undefined : Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body));
  return new Promise((resolve, reject) => {
    httpRequests++;
    const req = https.request(origin + path, {
      method, rejectUnauthorized: false, // Self-signed certificate; only the fixed loopback URL above.
      headers: { Origin: origin, ...(client?.cookies ? { Cookie: client.cookies } : {}),
        ...(payload ? { 'Content-Type': 'application/json', 'Content-Length': payload.length } : {}), ...extraHeaders },
    }, res => {
      const parts = [];
      res.on('data', part => parts.push(part));
      res.on('end', () => {
        const bytes = Buffer.concat(parts);
        let data;
        if ((res.headers['content-type'] || '').includes('json')) {
          try { data = JSON.parse(bytes.toString('utf8')); } catch (error) { reject(error); return; }
        }
        if (client && res.headers['set-cookie']) {
          const jar = new Map((client.cookies || '').split('; ').filter(Boolean).map(v => [v.split('=')[0], v]));
          for (const value of res.headers['set-cookie']) jar.set(value.split('=')[0], value.split(';')[0]);
          client.cookies = [...jar.values()].join('; ');
        }
        resolve({ status: res.statusCode, headers: res.headers, bytes, data });
      });
    });
    req.setTimeout(30000, () => req.destroy(new Error('Local request timed out')));
    req.on('error', reject);
    req.end(payload);
  });
}
async function expect(name, client, path, method = 'GET', body, status = 200, headers) {
  const r = await request(client, path, method, body, headers);
  assert.equal(r.status, status, `${name}: expected ${status}, got ${r.status}; ${r.data?.detail || ''}`);
  checks.push(name);
  return r;
}
async function account(label, suffix) {
  const client = { email: `b-https-${label}-${suffix}@example.invalid` };
  const r = await expect(`가입 ${label}`, client, '/api/auth/signup', 'POST', {
    name: `합성 ${label}`, email: client.email, password,
    affiliation: { source: 'SELF_REPORTED', schoolName: '검증용 학교', departmentName: '검증용 학과' },
  }, 201);
  check(`HTTPS 인증 쿠키 ${label}`, r.headers['set-cookie'].length === 2 && r.headers['set-cookie'].every(c => /; Secure/i.test(c) && /; HttpOnly/i.test(c)));
  const profile = await expect(`프로필 ${label}`, client, '/api/auth/profile');
  client.userId = profile.data.id;
  assert.ok(client.userId, 'profile id');
  return client;
}
async function upload(client, path, text) {
  const boundary = `regression-${randomUUID()}`;
  const payload = Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="검증_결과.txt"\r\nContent-Type: text/plain\r\n\r\n${text}\r\n--${boundary}--\r\n`);
  return (await expect('업무 결과 파일 등록', client, path, 'POST', payload, 200,
    { 'Content-Type': `multipart/form-data; boundary=${boundary}` })).data.file;
}
async function notifications(client, base) {
  return (await expect('개인 알림 조회', client, `${base}/notifications?limit=50`)).data.items;
}
async function persisted() {
  coreResult = JSON.parse(fs.readFileSync(resultPath, 'utf8'));
  fixture = coreResult.fixture;
  const leader = { email: fixture.leaderEmail };
  await expect('재시작 후 로그인', leader, '/api/auth/login', 'POST', { email: leader.email, password });
  const p = `/api/projects/${fixture.projectId}`;
  const project = (await expect('재시작 후 보관 상태', leader, p)).data;
  check('보관 시각 보존', project.archivedAt === fixture.archivedAt);
  const file = await expect('재시작 후 결과 파일', leader, `/api/files/${fixture.fileId}/download`);
  check('파일 SHA-256 보존', createHash('sha256').update(file.bytes).digest('hex') === fixture.fileHash);
  const state = (await expect('재시작 후 제출 기록', leader, `${p}/deliverables/${fixture.deliverableId}/confirmation`)).data;
  check('제출 기록 보존', JSON.stringify(state.submission) === JSON.stringify(fixture.submission));
  const scores = (await expect('재시작 후 기여도', leader, `${p}/scores`)).data;
  check('보관 중 계산 결과 보존', JSON.stringify(scores.slice().sort(byUser)) === JSON.stringify(fixture.scores));
  check('재시작 후 앱 알림 보존', (await notifications(leader, p)).some(n => n.id === fixture.notificationId));
  const report = await expect('보관 후 PDF 다운로드', leader, `${p}/report`);
  check('PDF 형식', report.bytes.subarray(0, 5).toString() === '%PDF-');
}
const byUser = (a, b) => a.userId.localeCompare(b.userId);
async function main() {
  await expect('HTTPS 상태 확인', null, '/api/health');
  const login = await expect('로그인 화면 응답', null, '/login');
  check('프론트 HTML 반환', /text\/html/.test(login.headers['content-type'] || ''));
  await expect('미로그인 프로젝트 차단', null, '/api/projects', 'GET', undefined, 401);
  const suffix = Date.now();
  const leader = await account('팀장', suffix);
  const worker = await account('담당자', suffix);
  const reviewer = await account('검토자', suffix);
  const fourth = await account('팀원', suffix);
  const observer = await account('관찰자', suffix);
  const outsider = await account('외부인', suffix);
  await expect('다른 출처 요청 차단', null, '/api/auth/login', 'POST', { email: leader.email, password }, 403,
    { Origin: 'https://untrusted.example.invalid' });
  const project = (await expect('합성 프로젝트 생성', leader, '/api/projects', 'POST', { name: `B HTTPS 회귀 · 합성 ${suffix}` }, 201)).data;
  const p = `/api/projects/${project.id}`;
  for (const client of [worker, reviewer, fourth, observer]) {
    const member = (await expect('초대 코드 참여', client, '/api/projects/join', 'POST', { inviteCode: project.inviteCode }, 201)).data;
    if (client === observer) await expect('관찰자 역할 설정', leader, `${p}/members/${member.memberId}/role`, 'PATCH', { role: 'OBSERVER' });
  }
  await expect('비회원 프로젝트 차단', outsider, p, 'GET', undefined, 403);
  const other = (await expect('경계 검사용 프로젝트 생성', outsider, '/api/projects', 'POST', { name: 'B HTTPS 경계 · 합성' }, 201)).data;
  await expect('관찰자 읽기', observer, p);
  await expect('관찰자 업무 생성 금지', observer, `${p}/tasks`, 'POST', { title: '만들어지면 안 되는 업무' }, 403);
  const d = (await expect('최종 제출물 생성', leader, `${p}/deliverables`, 'POST', {
    title: '합성 결과 보고서', dueDate: '2026-12-07', ownerId: worker.userId,
  }, 201)).data;
  const dp = `${p}/deliverables/${d.id}`;
  const task = (await expect('담당자 업무 배정', leader, `${p}/tasks`, 'POST', {
    title: '검증 결과 정리', assigneeIds: [worker.userId], deliverableId: d.id,
  }, 201)).data;
  const t = `${p}/tasks/${task.id}`;
  check('배정 알림', (await notifications(worker, p)).some(n => n.type === 'TASK_ASSIGNED' && n.taskId === task.id));
  await expect('다른 프로젝트 업무 ID 차단', outsider, `/api/projects/${other.id}/tasks/${task.id}`, 'GET', undefined, 404);
  await expect('비회원 업무 조회 차단', outsider, t, 'GET', undefined, 403);
  const comment = (await expect('업무 피드백 작성', reviewer, `${t}/messages`, 'POST', { body: '근거를 한 줄 보충해 주세요.' })).data;
  check('받은 업무 피드백 목록', (await expect('받은 피드백 조회', worker, `${p}/feedback`)).data.received.some(x => x.messageId === comment.id));
  check('업무 피드백 알림', (await notifications(worker, p)).some(n => n.messageId === comment.id));
  const opinion = (await expect('의견 요청', worker, `${t}/messages`, 'POST', { body: '근거 설명을 확인해 주세요.', recipientId: reviewer.userId })).data;
  await expect('지정 수신자 답글', reviewer, `${t}/messages`, 'POST', { body: '이 방향으로 수정하면 됩니다.', parentId: opinion.id });
  const sent = (await expect('보낸 피드백 조회', worker, `${p}/feedback`)).data.sent;
  check('의견 요청 답변 상태', sent.some(x => x.messageId === opinion.id && x.status === 'ANSWERED'));
  check('답글 알림', (await notifications(worker, p)).some(n => n.type === 'TASK_OPINION_REPLIED'));
  const v1 = await upload(worker, `${t}/files`, '합성 결과 1');
  await expect('완료 기준 없는 TODO 결과 확인 요청', worker, `${t}/completion-request`, 'POST');
  await expect('중복 완료 확인 요청 멱등', worker, `${t}/completion-request`, 'POST');
  check('중복 요청 알림 한 건', (await notifications(reviewer, p)).filter(n => n.type === 'TASK_COMPLETION_REQUESTED' && n.taskId === task.id).length === 1);
  await expect('본인 결과 승인 차단', worker, `${t}/completion-decision`, 'PUT', { approved: true, criteriaConfirmed: true }, 403);
  await expect('완료 요청 취소', worker, `${t}/completion-cancel`, 'POST', { reason: '결과 설명을 더 보충합니다.' });
  await expect('완료 확인 재요청', worker, `${t}/completion-request`, 'POST');
  await expect('다른 팀원의 보완 요청', reviewer, `${t}/completion-decision`, 'PUT', { approved: false, reason: '근거를 더해 주세요.' });
  check('보완 목록 반영', (await expect('보완 목록 조회', worker, `${p}/feedback`)).data.revisions.some(x => x.taskId === task.id));
  const v2 = await upload(worker, `${t}/files`, '합성 결과 2: 근거 보충');
  check('파일 다음 버전', v2.version === 2 && v1.fileHash !== v2.fileHash);
  await expect('수정본 결과 확인 요청', worker, `${t}/completion-request`, 'POST');
  const done = (await expect('다른 팀원의 결과 확인', reviewer, `${t}/completion-decision`, 'PUT', { approved: true, criteriaConfirmed: true })).data;
  check('업무 완료 상태', done.status === 'DONE');
  const round = (await expect('업무 파일로 최종 제출물 검토 요청', worker, `${t}/files/${v2.id}/review`, 'POST')).data;
  const rp = `${dp}/reviews/${round.id}`;
  const feedback = (await expect('제출물 피드백 작성', reviewer, `${rp}/comments`, 'POST', { content: '보충한 근거의 출처를 적어 주세요.' }, 201)).data;
  check('제출물 피드백 목록 연결', (await expect('통합 피드백 조회', worker, `${p}/feedback`)).data.received.some(x => x.kind === 'REVIEW' && x.messageId === feedback.id));
  check('제출물 피드백 알림', (await notifications(worker, p)).some(n => n.type === 'REVIEW_FEEDBACK_RECEIVED' && n.commentId === feedback.id));
  await expect('미해결 피드백의 승인 차단', reviewer, `${rp}/decision`, 'PUT', { decision: 'APPROVED' }, 409);
  await expect('업로더 본인 검토 승인 차단', worker, `${rp}/decision`, 'PUT', { decision: 'APPROVED' }, 403);
  await expect('관찰자 피드백 작성 차단', observer, `${rp}/comments`, 'POST', { content: '쓰면 안 되는 내용' }, 403);
  await expect('피드백 반영 기록', worker, `${rp}/comments/${feedback.id}/resolution`, 'PUT', { reason: '합성 자료의 출처를 보충했습니다.' });
  check('피드백 요청자 반영 알림', (await notifications(reviewer, p)).some(n => n.type === 'REVIEW_FEEDBACK_RESOLVED' && n.commentId === feedback.id));
  await expect('다른 팀원의 검토 승인', reviewer, `${rp}/decision`, 'PUT', { decision: 'APPROVED' });
  await expect('중복 검토 승인 멱등', reviewer, `${rp}/decision`, 'PUT', { decision: 'APPROVED' });
  await expect('팀원 최종 확정 차단', worker, `${dp}/confirmation`, 'PUT', { reviewId: round.id }, 403);
  await expect('팀장 최종 확정', leader, `${dp}/confirmation`, 'PUT', { reviewId: round.id });
  await expect('확정 업무 수정 차단', leader, t, 'PATCH', { title: '확정 후 변경' }, 409);
  await expect('확정 업무 삭제 차단', leader, t, 'DELETE', undefined, 409);
  await expect('확정 후 피드백 재개 차단', reviewer, `${rp}/comments/${feedback.id}/resolution`, 'DELETE', undefined, 409);
  const submitted = (await expect('합성 제출 기록', worker, `${dp}/submission`, 'PUT', {
    channel: '합성 검증: 실제 학교 제출 아님', submittedAt: new Date().toISOString(), note: '자동 회귀 합성 자료',
  })).data;
  check('제출 상태', submitted.status === 'SUBMITTED' && !!submitted.submission);
  const downloaded = await expect('한글 파일 다운로드', leader, `/api/files/${v2.id}/download`);
  check('한글 다운로드 파일명', (downloaded.headers['content-disposition'] || '').includes(encodeURIComponent('검증_결과.txt')));
  check('파일 내용과 해시 일치', createHash('sha256').update(downloaded.bytes).digest('hex') === v2.fileHash);
  await expect('미로그인 파일 접근 차단', null, `/api/files/${v2.id}/download`, 'GET', undefined, 401);
  await expect('비회원 파일 접근 차단', outsider, `/api/files/${v2.id}/download`, 'GET', undefined, 403);
  const scores = (await expect('현재 기여도 재계산', leader, `${p}/scores/recalculate`, 'POST')).data;
  check('기여도 관찰자 제외', scores.length === 4 && scores.every(x => x.userId !== observer.userId));
  await expect('팀원 보관 차단', worker, `${p}/archive`, 'POST', undefined, 403);
  let archived = (await expect('팀장 프로젝트 보관', leader, `${p}/archive`, 'POST')).data;
  check('보관 안내', !!archived.archivedAt && !!archived.archivedNotice);
  await expect('보관 상태 관찰자 조회', observer, p);
  const denied = await expect('보관 상태 새 업무 차단', leader, `${p}/tasks`, 'POST', { title: '보관 중 업무' }, 409);
  check('보관 오류 코드와 서버 문장', denied.data.code === 'PROJECT_ARCHIVED' && denied.data.detail === archived.archivedNotice);
  await expect('보관 상태 대화 차단', worker, `${t}/messages`, 'POST', { body: '보관 중 대화' }, 409);
  await expect('보관 상태 수동 재계산 차단', leader, `${p}/scores/recalculate`, 'POST', undefined, 409);
  await expect('보관 상태 참여 차단', outsider, '/api/projects/join', 'POST', { inviteCode: project.inviteCode }, 409);
  const observerNotifications = await notifications(observer, p);
  check('관찰자 개인 알림 제외', observerNotifications.length === 0);
  const leaderNotifications = await notifications(leader, p);
  assert.ok(leaderNotifications.length, 'leader has notifications');
  await expect('보관 중 개인 알림 읽음 허용', leader, `${p}/notifications/${leaderNotifications[0].id}/read`, 'PUT');
  await expect('팀장 보관 해제', leader, `${p}/unarchive`, 'POST');
  const fresh = (await expect('해제 후 새 업무 생성', leader, `${p}/tasks`, 'POST', { title: '해제 후 업무' }, 201)).data;
  await expect('새 업무 수정', leader, `${p}/tasks/${fresh.id}`, 'PATCH', { title: '해제 후 수정한 업무' });
  await expect('새 업무 삭제', leader, `${p}/tasks/${fresh.id}`, 'DELETE', undefined, 204);
  archived = (await expect('재시작 보존 검사용 재보관', leader, `${p}/archive`, 'POST')).data;
  const snapshot = (await expect('보관 후 점수 스냅숏', leader, `${p}/scores`)).data.slice().sort(byUser);
  fixture = { projectId: project.id, deliverableId: d.id, fileId: v2.id, fileHash: v2.fileHash,
    leaderEmail: leader.email, archivedAt: archived.archivedAt, submission: submitted.submission,
    scores: snapshot, notificationId: leaderNotifications[0].id };
}
(async () => {
  try {
    if (process.argv.includes('--persistence')) await persisted(); else await main();
    const result = { status: 'passed', phase: process.argv.includes('--persistence') ? 'persistence' : 'core',
      baseCommit: '7abb6ba40083caf3bea6be50fa0cf64e445a9906', httpRequests, checks, fixture,
      notVerified: ['browser interaction', 'real Gmail delivery', 'paid AI', 'concurrent request races'] };
    fs.writeFileSync(resultPath, JSON.stringify(coreResult ? { ...coreResult, persistence: result } : result, null, 2));
    console.log(JSON.stringify({ status: result.status, phase: result.phase, httpRequests, checksPassed: checks.length }));
  } catch (error) {
    fs.writeFileSync(resultPath + '.failed.json', JSON.stringify({ status: 'failed', httpRequests, checks, error: error.message }, null, 2));
    console.error(error.message);
    process.exitCode = 1;
  }
})();

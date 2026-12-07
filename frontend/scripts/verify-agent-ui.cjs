const fs=require('fs'),path=require('path'),assert=require('assert/strict'),ts=require('typescript');
const React=require('react'),{renderToStaticMarkup}=require('react-dom/server');
const project='11111111-1111-4111-8111-111111111111',task='22222222-2222-4222-8222-222222222222';
function loader(mocks={}) {
  const cache=new Map();
  function load(name) {
    if(Object.hasOwn(mocks,name))return mocks[name];
    if(!name.startsWith('@/'))return require(name);
    const stem=path.resolve('src',name.slice(2));const file=[stem+'.ts',stem+'.tsx'].find(fs.existsSync);
    if(!file)throw Error('Missing module '+name);
    if(cache.has(file))return cache.get(file).exports;
    const module={exports:{}};cache.set(file,module);
    const code=ts.transpileModule(fs.readFileSync(file,'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,jsx:ts.JsxEmit.ReactJSX,esModuleInterop:true,target:ts.ScriptTarget.ES2022}}).outputText;
    const resolve=child=>child.startsWith('.')?load('@/'+path.relative(path.resolve('src'),path.resolve(path.dirname(file),child)).replaceAll('\\','/')):load(child);
    new Function('require','module','exports',code)(resolve,module,module.exports);return module.exports;
  }
  return load;
}
const run=loader({'@/lib/api':{default:{}}})('@/lib/agent/run');
const events=[];const feed=run.createEventParser(e=>events.push(e));
const wire=':start\r\n\r\nevent:step\r\ndata: {"label":"업무 조회","tool":"tasks"}\r\n\r\nevent: text\ndata: {"text":"메시 업무 확인"}\n\nevent:done\ndata: {"runId":"test","proposalIds":[]}\n\n';
for(const c of wire)feed(c);
assert.deepEqual(events.map(e=>e.event),['step','text','done']);assert.equal(events[1].data.text,'메시 업무 확인');
const {parseAnswer}=loader()('@/lib/agent/answer');
const link=href=>parseAnswer(`[업무](${href})`,project)[0].parts[0];
assert.equal(link(`/projects/${project}/board?task=${task}`).href,`/projects/${project}/board?task=${task}`);
for(const href of ['https://example.com','javascript:alert(1)',`/projects/${project}/../../profile`,`/projects/${task}/board`])assert.equal(typeof link(href),'string');

const status={available:true,unavailableReason:null,skills:[{skill:'ASK',label:'물어보기',allowed:true},{skill:'STATUS_BRIEF',label:'지금 상태 살펴보기',allowed:true}],canDecide:false,stages:[],pendingProposalCount:0};
const skillsModule=loader()('@/lib/agent/skills');
assert.equal(skillsModule.canBreakDown('CONFIRMED'),false);assert.equal(skillsModule.canBreakDown('SUBMITTED'),false);
assert.equal(skillsModule.canBreakDown('NO_REQUIREMENT'),false);assert.equal(skillsModule.canBreakDown('NO_TASK'),true);
const mixed={...status,stages:[{deliverableId:'closed',title:'완료',stage:'SUBMITTED',dueDate:'2026-10-01'},{deliverableId:'open',title:'진행',stage:'TASKS_IN_PROGRESS',dueDate:'2026-10-23'}]};
assert.equal(skillsModule.suggestFor(mixed).deliverable.id,'open');assert.equal(skillsModule.suggestFor({...status,stages:[mixed.stages[0]]}),null);
let remote=status,release;const apiMocks={
 getAgentStatus:async()=>({data:remote}),getAgentOrigins:async()=>({data:{deliverableIds:[],requirementIds:[],taskIds:[]}}),getProposals:async()=>({data:[]})
};
const storeLoad=loader({'@/lib/api/agent':apiMocks,'@/lib/api/deliverable':{getDeliverables:async()=>({data:[]})},'@/lib/agent/run':{AgentRunError:run.AgentRunError,runAgent:async(_p,_s,_i,on)=>new Promise(resolve=>{release=()=>{on({event:'text',data:{text:'이전 계정 답'}});on({event:'done',data:{runId:'old',proposalIds:[]}});resolve();};})}});
const store=storeLoad('@/lib/store/agentStore').useAgentStore;
function renderComponent(module,props,state) {
  const load=loader({
    'react':{...React,useEffect:()=>{},useLayoutEffect:()=>{}},
    'next/navigation':{usePathname:()=>`/projects/${project}/board`,useRouter:()=>({push(){}})},
    'next/link':{__esModule:true,default:({children,...p})=>React.createElement('a',p,children)},
    '@/lib/store/agentStore':{useAgentStore:selector=>selector(state)},
  });return renderToStaticMarkup(React.createElement(load(module).default,props));
}
async function main(){
  await store.getState().loadStatus(project,true);assert.equal(store.getState().status[project].available,true);
  const before=store.getState();
  let html=renderComponent('@/components/agent/AgentDock',{}, {...before,open:true,status:{},statusErrors:{[project]:'연결 확인 실패'}});
  assert.ok(html.includes('지금은 AI 실행을 사용할 수 없습니다'));assert.ok(!html.includes('id="agent-question"'));
  html=renderComponent('@/components/agent/AgentDock',{}, {...before,open:true});assert.ok(html.includes('id="agent-question"'));assert.ok(html.includes('지금 상태 살펴보기'));
  // K-30 0.13 9장: 보내는 기록 안내(회의록·경보·참여 수준·입력 글)와 가명 처리·그 한계(#273 병합 뒤)
  assert.ok(html.includes('data-testid="agent-data-notice"')&&html.includes('회의록 앞부분')&&html.includes('참여 수준')&&html.includes('입력한 질문과 과제 안내문'));assert.ok(html.includes('가명으로 바꿔 보내고')&&html.includes('이메일·전화번호는 가려서')&&html.includes('한 글자 이름'));
  const p={id:'proposal',kind:'TASKS',status:'PENDING',title:'조사 업무',rationale:'필수 요구사항 연결',edited:false,requestedBy:{userId:task,name:'메시'},createdAt:'2026-10-13T00:00:00Z',decision:null,results:null,content:{deliverableId:task,tasks:[{title:'출처 조사',completionCriteria:'출처 3개',dueDate:null,requirementId:null}]}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:p,status,defaultOpen:true,onNavigate:()=>{}},before);
  assert.ok(!html.includes('채택 — 업무'));assert.ok(!html.includes('고치기'));assert.ok(html.includes('조사 업무'));
  const plan={...p,kind:'DELIVERABLE_PLAN',content:{deliverable:{title:'중간 발표',dueDate:null,description:null,submissionMethod:null},requirements:[],tasks:[]}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:plan,status:{...status,canDecide:true},defaultOpen:true,onNavigate:()=>{}},before);
  assert.ok(html.includes('기한을 채워야 채택할 수 있습니다'));assert.ok(/<button[^>]*disabled=""[^>]*>채택/.test(html));assert.ok(html.includes('고치기'));
  // K-59 문서 카드: 초안은 서버 missingCount·[작성 필요] 표시·목록 문단, 목차는 다루지 않은 필수 요구사항
  const draft={...p,kind:'DOCUMENT_DRAFT',content:{deliverableId:task,outlineProposalId:'outline',title:'보고서',missingCount:2,sections:[{title:'결과',body:['수치는 [작성 필요: 결과 수치]이다.','','- 항목 하나','- 항목 둘'].join(String.fromCharCode(10)),sources:{taskIds:[],meetingIds:[],requirementIds:[]}}]}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:draft,status:{...status,canDecide:true},defaultOpen:true,onNavigate:()=>{}},before);
  assert.ok(html.includes('작성 필요 2곳'));assert.ok(html.includes('data-testid="needs-mark"'));assert.ok(html.includes('<li>항목 하나</li>'));assert.ok(html.includes('채택 — .docx로 저장하고 검토 요청'));
  // 본문 규칙은 서버 DocxWriter.blocks와 같다: 빈 줄 없이 설명 아래 이어진 "- " 줄도 목록, 내용 없는 "- "는 버림, 줄을 넘는 [작성 필요]는 표시하지 않음(서버 MISSING도 세지 않음)
  const NL=String.fromCharCode(10);
  const {bodyBlocks}=loader({'@/lib/store/agentStore':{useAgentStore:()=>undefined}})('@/components/agent/DocumentProposal');
  assert.deepEqual(bodyBlocks(['설명 바로 아래','- 첫 항목','- 둘째 항목','- ','','다음 문단',' 이어지는 줄'].join(NL)),
    [{item:false,text:'설명 바로 아래'},{item:true,text:'첫 항목'},{item:true,text:'둘째 항목'},{item:false,text:['다음 문단','이어지는 줄'].join(NL)}]);
  const mixed2={...draft,content:{...draft.content,sections:[{...draft.content.sections[0],body:['설명 바로 아래','- 첫 항목','- 둘째 항목','- ','[작성 필요: 줄을','넘김]'].join(NL)}]}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:mixed2,status:{...status,canDecide:true},defaultOpen:true,onNavigate:()=>{}},before);
  assert.equal((html.match(/<li>/g)||[]).length,2,'설명 아래 목록 2개, 내용 없는 "- "는 없음');assert.ok(html.includes('<p class="whitespace-pre-wrap">설명 바로 아래</p>'));
  assert.ok(!html.includes('data-testid="needs-mark"'),'줄을 넘는 [작성 필요]는 표시하지 않음');
  // 채택된 목차: 초안 쓰기를 쓸 수 없으면 안내 문장도 보이지 않음
  const accepted={...p,kind:'DOCUMENT_OUTLINE',status:'ACCEPTED',decision:{result:'ACCEPTED',decidedBy:{userId:task,name:'메시'},decidedAt:'2026-10-13T00:00:00Z'},results:{deliverableId:null,requirementIds:[],taskIds:[],fileId:null,reviewRoundId:null},content:{deliverableId:task,title:'보고서',sections:[{title:'배경',requirementIds:[],note:null}],uncoveredRequirementIds:[]}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:accepted,status,defaultOpen:true,onNavigate:()=>{}},before);
  assert.ok(!html.includes('이 목차로 장마다 초안을 씁니다'),'초안 쓰기가 허용되지 않으면 안내도 없음');
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:accepted,status:{...status,skills:[...status.skills,{skill:'DRAFT_DOCUMENT',label:'문서 초안 쓰기',allowed:true}]},defaultOpen:true,onNavigate:()=>{}},{...before,status:{[project]:{...status,skills:[...status.skills,{skill:'DRAFT_DOCUMENT',label:'문서 초안 쓰기',allowed:true}]}}});
  assert.ok(html.includes('이 목차로 장마다 초안을 씁니다')&&html.includes('문서 초안 쓰기'),'허용되면 안내와 버튼');
  const outline={...p,kind:'DOCUMENT_OUTLINE',content:{deliverableId:task,title:'보고서',sections:[{title:'배경',requirementIds:[],note:'메모'}],uncoveredRequirementIds:['req']}};
  html=renderComponent('@/components/agent/ProposalCard',{projectId:project,proposal:outline,status:{...status,canDecide:true},defaultOpen:true,onNavigate:()=>{}},before);
  assert.ok(html.includes('어느 장에도 걸리지 않은 필수 요구사항 1'));assert.ok(html.includes('채택 — 이 목차로 정하기'));assert.ok(!html.includes('삭제된 요구사항'),'요구사항 목록 전에는 삭제됐다고 보이지 않음');
  const pending=store.getState().run(project,'ASK',{question:'확인'},'확인');assert.equal(store.getState().runs[project][0].state,'running');
  storeLoad('@/lib/sessionCache').resetSessionCaches();release();await pending;
  assert.equal(store.getState().open,false);assert.deepEqual(store.getState().runs,{});assert.deepEqual(store.getState().status,{});
  console.log('AI UI 검증 통과: 한 글자씩 나뉜 SSE/CRLF, 내부 링크 경계, 미연결 안내, 활성 질문창, 관찰자 채택 차단, 문서 목차·초안 카드, 계정 전환 후 늦은 실행 응답 차단');
}
main().catch(e=>{console.error(e.stack);process.exitCode=1;});

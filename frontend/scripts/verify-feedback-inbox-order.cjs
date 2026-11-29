// useFeedbackInbox 응답 순서: 가장 최근 요청의 응답만 목록·오류·로딩에 넣는다(#232 B 리뷰)
// 실제 훅 소스를 변환해 가짜 훅·지연 응답으로 돌린다. 인자로 다른 파일을 주면 그 파일을 검사한다
const fs=require('fs'),ts=require('typescript'),assert=require('assert/strict'),React=require('react');
const file=process.argv[2]||'src/hooks/useFeedbackInbox.ts';
function harness(){
  let cursor=0,state=[],effects=[],cleanups=[];const pending=[];
  const api={get:(url)=>new Promise((resolve,reject)=>pending.push({url,resolve,reject}))};
  const hooks={...React,useState:v=>{const i=cursor++;if(!(i in state))state[i]=typeof v==='function'?v():v;return[state[i],n=>state[i]=typeof n==='function'?n(state[i]):n];},
    useRef:v=>{const i=cursor++;if(!(i in state))state[i]={current:v};return state[i];},
    // React처럼 의존값이 같으면 같은 함수를 돌려준다(아니면 그릴 때마다 effect가 다시 돈다)
    useCallback:(f,deps)=>{const i=cursor++;const s=state[i];if(s&&s.deps.length===deps.length&&s.deps.every((d,k)=>d===deps[k]))return s.f;state[i]={f,deps};return f;},useEffect:(f,deps)=>effects.push({f,deps})};
  const m={exports:{}};
  const code=ts.transpileModule(fs.readFileSync(file,'utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2019}}).outputText;
  new Function('require','module','exports',code)(n=>({react:hooks,'@/lib/api':{__esModule:true,default:api},'@/lib/apiError':{apiError:()=> '불러오지 못함'}}[n]??require(n)),m,m.exports);
  let last,prevDeps;
  // 그리기 + 의존값이 바뀌면 이전 정리 뒤 effect 실행(React와 같은 순서)
  const render=(projectId)=>{cursor=0;effects=[];last=m.exports.useFeedbackInbox(projectId);
    const e=effects[0];if(!prevDeps||e.deps.some((d,i)=>d!==prevDeps[i])){cleanups.forEach(c=>c());cleanups=[];const c=e.f();if(typeof c==='function')cleanups.push(c);prevDeps=e.deps;cursor=0;effects=[];last=m.exports.useFeedbackInbox(projectId);}
    return last;};
  const flush=()=>new Promise(setImmediate);
  return{render,pending,flush,unmount:()=>{cleanups.forEach(c=>c());cleanups=[];}};
}
global.window={setInterval:()=>0,clearInterval:()=>{},addEventListener:()=>{},removeEventListener:()=>{}};
global.document={hidden:false};
const inbox=tag=>({received:[{kind:'OPINION',status:'OPEN',messageId:tag,taskId:tag}],sent:[],revisions:[]});
(async()=>{
  // 1. A 요청 대기 중 B로 전환 → B 성공 → 늦은 A 성공: B 목록 유지
  {const h=harness();h.render('A');h.render('B');
   const [a,b]=h.pending;assert.match(a.url,/\/A\//);assert.match(b.url,/\/B\//);
   b.resolve({data:inbox('b')});await h.flush();assert.equal(h.render('B').data.received[0].messageId,'b');
   a.resolve({data:inbox('a')});await h.flush();const r=h.render('B');
   assert.ok(r.data,'늦은 A 성공 뒤에도 B 목록이 남아야 함');assert.equal(r.data.received[0].messageId,'b');assert.equal(r.loading,false);}
  // 2. 같은 상황에서 늦은 A 실패: B 오류 없음, 목록 유지
  {const h=harness();h.render('A');h.render('B');const [a,b]=h.pending;
   b.resolve({data:inbox('b')});await h.flush();a.reject(new Error('x'));await h.flush();const r=h.render('B');
   assert.equal(r.error,'','늦은 A 실패가 B 오류로 보이면 안 됨');assert.equal(r.data.received[0].messageId,'b');assert.equal(r.loading,false);}
  // 3. 같은 프로젝트에서 새로고침 두 번, 두 번째가 먼저 오고 첫 번째(옛 값)가 늦게 옴: 새 값 유지
  {const h=harness();const first=h.render('A');h.pending[0].resolve({data:inbox('v0')});await h.flush();
   void first.refresh();void h.render('A').refresh();const [, older,newer]=h.pending;
   newer.resolve({data:inbox('new')});await h.flush();assert.equal(h.render('A').loading,false);
   older.resolve({data:inbox('old')});await h.flush();const r=h.render('A');
   assert.equal(r.data.received[0].messageId,'new','순서가 뒤바뀐 옛 응답이 새 목록을 덮으면 안 됨');assert.equal(r.loading,false);}
  // 4. 화면이 사라진 뒤 온 응답은 넣지 않음
  {const h=harness();h.render('A');h.unmount();h.pending[0].resolve({data:inbox('late')});await h.flush();
   const r=h.render('A');assert.notEqual(r.data?.received[0].messageId,'late','사라진 화면의 응답이 다시 그린 화면에 들어가면 안 됨');}
  // 5. 프로젝트를 옮긴 첫 그림에서 앞 프로젝트 목록·오류를 쓰지 않음
  {const h=harness();h.render('A');h.pending[0].reject(new Error('x'));await h.flush();assert.equal(h.render('A').error,'불러오지 못함');
   const r=h.render('B');assert.equal(r.data,null);assert.equal(r.error,'','A 오류가 B 첫 그림에 보이면 안 됨');}
  console.log('피드백함 응답 순서 검사 통과: A→B 뒤 늦은 A 성공·실패, 같은 프로젝트 순서 역전, 사라진 화면, 옮긴 첫 그림');
})().catch(e=>{const at=(e.stack||'').split(/\r?\n/).find(l=>l.includes('verify-feedback'))||'';console.error(e.message,at.trim());process.exit(1);});

const fs=require('fs'),ts=require('typescript'),assert=require('assert/strict');
// K-42 4.1: 프로필 메일 범위와 마감 안내 동의 입력. 서버 없이 lib/api/email.ts만 읽는다
const calls=[];
const api={__esModule:true,default:{put:(url,body)=>{calls.push([url,body]);return Promise.resolve({data:null});},get:()=>{},post:()=>{}}};
const m={exports:{}};
const code=ts.transpileModule(fs.readFileSync('src/lib/api/email.ts','utf8'),{compilerOptions:{module:ts.ModuleKind.CommonJS,target:ts.ScriptTarget.ES2017,esModuleInterop:true}}).outputText;
new Function('require','module','exports',code)(n=>{if(n==='@/lib/api')return api;throw Error('unexpected '+n);},m,m.exports);
const {emailScope,putEmailSettings,TASK_REMINDER_ERROR_CODES}=m.exports;
const BASE='업무 결과 확인·최종 제출물 검토 요청을',ALL='업무 결과 확인·최종 제출물 검토 요청·담당 업무 마감 안내를';

// 옛 서버(칸 없음)·기능 꺼짐: 기존 두 종류, 동의 요청 없음
for(const s of [{enabled:false},{enabled:true},{enabled:true,taskRemindersEnabled:false,taskReminderConsentRequired:true}])
  assert.deepEqual(emailScope(s),{scope:BASE,acceptOnEnable:false,askConsent:false},JSON.stringify(s));
// 기능 켜짐·메일 꺼짐: 세 종류를 보여 주고 켤 때 함께 동의
assert.deepEqual(emailScope({enabled:false,taskRemindersEnabled:true,taskReminderConsentRequired:false}),{scope:ALL,acceptOnEnable:true,askConsent:false});
// 기능 켜짐·메일 켬·아직 동의 안 함: 지금 받는 두 종류 + 추가 동의 버튼
assert.deepEqual(emailScope({enabled:true,taskRemindersEnabled:true,taskReminderConsentRequired:true}),{scope:BASE,acceptOnEnable:false,askConsent:true});
// 동의 끝남(또는 consentRequired 칸 없음): 세 종류, 버튼 없음
assert.deepEqual(emailScope({enabled:true,taskRemindersEnabled:true,taskReminderConsentRequired:false}),{scope:ALL,acceptOnEnable:false,askConsent:false});
assert.deepEqual(emailScope({enabled:true,taskRemindersEnabled:true}),{scope:ALL,acceptOnEnable:false,askConsent:false});

// 동의 칸은 true일 때만 보낸다(생략은 추가 동의 없음, false를 보내지 않음)
(async()=>{
  await putEmailSettings(true);await putEmailSettings(false);await putEmailSettings(true,true);await putEmailSettings(false,false);
  assert.deepEqual(calls.map(c=>c[1]),[{enabled:true},{enabled:false},{enabled:true,acceptTaskReminders:true},{enabled:false}]);
  assert.ok(calls.every(c=>c[0]==='/notifications/email-settings'));
  assert.deepEqual(TASK_REMINDER_ERROR_CODES,['TASK_REMINDERS_UNAVAILABLE','TASK_REMINDERS_CONSENT_REQUIRES_ENABLED']);
  console.log('이메일 마감 안내 범위 검증 통과: 칸 없음·꺼짐은 기존 문구, 켜짐은 범위 추가·켤 때 동의, 기존 수신자는 버튼으로만 동의, 동의 칸은 true일 때만');
})().catch(e=>{console.error(e.stack);process.exitCode=1;});

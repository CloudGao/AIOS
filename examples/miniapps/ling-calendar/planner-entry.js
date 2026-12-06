(() => {
  'use strict';
  const messages = {
    en: {title:'Today and projects', body:'Manage new plans with tasks and the system calendar. Existing entries below remain a separate local archive; they have not been imported or synced.', open:'Open calendar and tasks', failed:'Could not open planning. Check the mini app permission and try again.'},
    'zh-Hans': {title:'今天与项目', body:'新的安排请使用任务与系统日历。下方原有日程保留为独立本地记录，尚未导入或同步。', open:'打开日历与任务', failed:'暂时无法打开，请检查小程序授权后重试。'},
    'zh-Hant': {title:'今天與專案', body:'新的安排請使用任務與系統日曆。下方原有行程保留為獨立本機記錄，尚未匯入或同步。', open:'開啟日曆與任務', failed:'暫時無法開啟，請檢查小程式授權後重試。'}
  };
  const language=(navigator.languages?.[0]||navigator.language||'en').toLowerCase();
  const t=messages[language.startsWith('zh')?(/hant|tw|hk|mo/.test(language)?'zh-Hant':'zh-Hans'):'en'];
  const section=document.createElement('section'), heading=document.createElement('h2'), body=document.createElement('p'), button=document.createElement('button'), state=document.createElement('p');
  heading.textContent=t.title;body.textContent=t.body;button.textContent=t.open;button.type='button';button.className='primary';state.setAttribute('role','status');
  button.onclick=async()=>{button.disabled=true;try{const result=await ling.call('planner.open',{view:'calendar'});if(!['succeeded','handed_to_system'].includes(result.state))state.textContent=t.failed;}catch(_){state.textContent=t.failed;}finally{button.disabled=false;}};
  section.append(heading,body,button,state);document.querySelector('main').prepend(section);
})();

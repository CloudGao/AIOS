'use strict';
// App-owned data contract. All writes and deduplication receipts commit together.
window.registerDataAccess = (database, refreshView) => {
  if (!window.ling?.data) return;
  const metadata = row => ({id:row.id,date:row.date,title:row.title,updatedAt:row.updatedAt,body_chars:row.body.length});
  const read = id => new Promise((resolve,reject) => {
    const tx=database.transaction('reports','readonly'),request=tx.objectStore('reports').get(id);let row;
    request.onsuccess=()=>{row=request.result;};tx.oncomplete=()=>row?resolve(row):reject(new Error('report_not_found'));
    tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error);
  });
  const canonical=value=>value&&typeof value==='object'?JSON.stringify(Object.fromEntries(Object.keys(value).sort().map(key=>[key,value[key]]))):JSON.stringify(value);
  const mutate=(operation,args,requestId)=>new Promise((resolve,reject)=>{
    if(!/^[A-Za-z0-9_-]{1,100}$/.test(args.id)||!Number.isSafeInteger(args.expected_updated_at)||args.expected_updated_at<0)throw new Error('invalid_report_request');
    const tx=database.transaction(['reports','data_requests'],'readwrite'),reports=tx.objectStore('reports'),receipts=tx.objectStore('data_requests');
    const fingerprint=operation+':'+canonical(args);let result,error;
    const fail=code=>{error=new Error(code);tx.abort();};
    const previous=receipts.get(requestId);
    previous.onsuccess=()=>{
      if(previous.result){if(previous.result.fingerprint!==fingerprint){fail('request_conflict');return;}result=previous.result.result;return;}
      const get=reports.get(args.id);get.onsuccess=()=>{
        const old=get.result;
        if((old?.updatedAt||0)!==args.expected_updated_at){fail('revision_conflict');return;}
        if(operation==='append'&&!old){fail('report_not_found');return;}
        const row=operation==='append'?{...old,body:old.body+args.body}:{id:args.id,date:args.date,title:args.title.trim(),body:args.body};
        const date=new Date(row.date+'T12:00:00');
        if(!row.title||!/^\d{4}-\d{2}-\d{2}$/.test(row.date)||Number.isNaN(date.getTime())||date.getFullYear()!==Number(row.date.slice(0,4))||date.getMonth()+1!==Number(row.date.slice(5,7))||date.getDate()!==Number(row.date.slice(8,10))||row.body.length>64000){fail('invalid_report');return;}
        row.updatedAt=Math.max(Date.now(),(old?.updatedAt||0)+1);reports.put(row);result=metadata(row);receipts.add({id:requestId,fingerprint,result});
      };
    };
    tx.oncomplete=()=>resolve(result);tx.onerror=()=>reject(error||tx.error);tx.onabort=()=>reject(error||tx.error);
  });
  if (ling.data.background) ling.data.register({
    'reports.list':async args=>{
      const offset=args.offset??0;if(!Number.isSafeInteger(offset)||offset<0)throw new Error('invalid_offset');
      const rows=await new Promise((resolve,reject)=>{const tx=database.transaction('reports','readonly'),q=tx.objectStore('reports').getAll();let result=[];q.onsuccess=()=>{result=q.result;};tx.oncomplete=()=>resolve(result);tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error);});
      const filtered=rows.filter(row=>!args.date||row.date===args.date).sort((a,b)=>b.date.localeCompare(a.date)||a.id.localeCompare(b.id));
      return {reports:filtered.slice(offset,offset+20).map(metadata),next_offset:offset+20<filtered.length?offset+20:-1};
    },
    'reports.read':async args=>{
      const offset=args.offset??0;if(!Number.isSafeInteger(offset)||offset<0)throw new Error('invalid_offset');
      const row=await read(args.id),end=Math.min(offset+2000,row.body.length);
      return {...metadata(row),body:row.body.slice(offset,end),next_offset:end<row.body.length?end:-1};
    },
    'reports.save':async(args,{requestId})=>{const result=await mutate('save',args,requestId);await refreshView();return result;},
    'reports.append':async(args,{requestId})=>{const result=await mutate('append',args,requestId);await refreshView();return result;}
  });
  const language=navigator.languages?.[0]||navigator.language||'en';
  const strings={
    en:'The assistant can read and write reports through declared interfaces. The page can remain closed during data operations. Scheduled tasks must explicitly use these interfaces.',
    'zh-CN':'助手可通过声明的接口读写日报。无需打开页面；定时写入需在任务中明确配置。',
    'zh-TW':'小助手可透過宣告的介面讀寫日報。無需開啟頁面；定時寫入需在任務中明確設定。'
  };
  const locale=/^zh/i.test(language)?(/Hant|TW|HK|MO/i.test(language)?'zh-TW':'zh-CN'):'en';
  if (!ling.data.background) document.querySelector('.notice p').textContent=strings[locale];
};

// The same isolated profile/origin is used by the headless data executor and UI.
if (window.ling?.data?.background) {
  const request=indexedDB.open('aios-daily-news-digest',2);
  request.onupgradeneeded=()=>{const database=request.result;
    if(!database.objectStoreNames.contains('reports')){const store=database.createObjectStore('reports',{keyPath:'id'});store.createIndex('date','date',{unique:false});store.createIndex('updatedAt','updatedAt',{unique:false});}
    if(!database.objectStoreNames.contains('data_requests'))database.createObjectStore('data_requests',{keyPath:'id'});
  };
  request.onsuccess=()=>{const database=request.result;database.onversionchange=()=>database.close();registerDataAccess(database,async()=>{});};
}

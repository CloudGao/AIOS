window.registerCalendarData=function(db,refresh){
  if(!window.ling?.data)return;
  const pad=n=>String(n).padStart(2,'0'),key=d=>`${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())}`;
  const parse=s=>{const [y,m,d]=s.split('-').map(Number);return new Date(y,m-1,d,12);};
  const readEvents=()=>new Promise((resolve,reject)=>{const tx=db.transaction('events','readonly'),q=tx.objectStore('events').getAll();let rows=[];q.onsuccess=()=>{rows=q.result;};tx.oncomplete=()=>resolve(rows);tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error);});
  const validDate=value=>/^\d{4}-\d{2}-\d{2}$/.test(value)&&key(parse(value))===value;
  if (ling.data.background) ling.data.register({
   'events.list':async args=>{
    if(!validDate(args.date)||!Number.isSafeInteger(args.offset??0)||(args.offset??0)<0)throw new Error('invalid_query');
    const all=(await readEvents()).filter(e=>e.date===args.date).sort((a,b)=>a.id.localeCompare(b.id));
    // One worst-case UTF-8 note still fits the module's bounded receipt.
    const offset=args.offset??0;return {events:all.slice(offset,offset+1),next_offset:offset+1<all.length?offset+1:-1};
   },
   'events.create':async(args,{requestId})=>{
    const title=args.title.trim(),time=args.time||'',note=args.note||'';
    if(!title||!validDate(args.date)||(time&&!/^([01]\d|2[0-3]):[0-5]\d$/.test(time)))throw new Error('invalid_event');
    // Same request and business record share one primary key and one atomic transaction.
    const id=requestId;let saved;
    await new Promise((resolve,reject)=>{
     const tx=db.transaction('events','readwrite'),store=tx.objectStore('events'),get=store.get(id);
     get.onsuccess=()=>{const old=get.result;
      if(old){if(old.title!==title||old.date!==args.date||old.time!==time||old.note!==note){tx.abort();return;}saved=old;}
      else {const now=Date.now();saved={id,title,date:args.date,time,note,createdAt:now,updatedAt:now};store.add(saved);}
     };
     tx.oncomplete=resolve;tx.onerror=()=>reject(tx.error);tx.onabort=()=>reject(tx.error||new Error('request_conflict'));
    });
    await refresh();return saved;
   }
  });
 }

if(window.ling?.data?.background){
 const q=indexedDB.open('ling-calendar',1);
 q.onupgradeneeded=()=>q.result.createObjectStore('events',{keyPath:'id'}).createIndex('date','date');
 q.onsuccess=()=>{q.result.onversionchange=()=>q.result.close();registerCalendarData(q.result,async()=>{});};
}

const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const source=fs.readFileSync(process.argv[2],'utf8');
const flush=async()=>{for(let i=0;i<20;i++)await Promise.resolve();};
function setup(respond){
 const timers=new Map(),events={},calls=[];let serial=0;
 const ctx={console,crypto:{randomUUID:()=>String(++serial)},document:{hidden:false,addEventListener:(k,fn)=>events[k]=fn},setTimeout:(fn,ms)=>{const id=++serial;timers.set(id,{fn,ms});return id;},clearTimeout:id=>timers.delete(id)};
 ctx.window=ctx;ctx.addEventListener=(k,fn)=>events[k]=fn;
 ctx.LingBridge={postMessage:raw=>{const q=JSON.parse(raw);calls.push(q);const result=respond(q);if(result!==undefined)queueMicrotask(()=>ctx.LingBridge.onmessage({data:JSON.stringify({id:q.id,result})}));}};
 vm.runInNewContext(source,ctx);
 return {ctx,calls,events,tick:async(ms)=>{const entry=[...timers].find(([,v])=>v.ms===ms);assert.ok(entry,'timer '+ms);timers.delete(entry[0]);entry[1].fn();await flush();}};
}
(async()=>{
 let handled=0,resolve,claims=0;
 const s=setup(q=>q.capability==='data.claim'?{state:'succeeded',data:++claims===1?{operation:'notes.create',request_id:'r1',claim_token:'token',mode:'write',arguments:{text:'hello'}}:null}:{state:'succeeded'});
 s.ctx.ling.data.register({'notes.create':async(args,meta)=>{handled++;assert.equal(args.text,'hello');assert.equal(meta.requestId,'r1');await new Promise(r=>resolve=r);return {id:'saved'};}});
 await flush();assert.equal(handled,1);assert.equal(s.calls.filter(q=>q.capability==='data.complete').length,0);
 resolve();await flush();assert.equal(s.calls[1].arguments.result.state,'succeeded');assert.equal(s.calls[1].arguments.result.data.id,'saved');
 await s.tick(2000);assert.equal(handled,1);assert.throws(()=>s.ctx.ling.data.register({}));
 s.ctx.document.hidden=true;s.events.visibilitychange();const before=s.calls.length;await flush();assert.equal(s.calls.length,before);
 let completed=0,writeCount=0;
 const lost=setup(q=>q.capability==='data.claim'?{state:'succeeded',data:{operation:'save',request_id:'r2',claim_token:'t',mode:'write',arguments:{}}}:++completed===1?undefined:{state:'succeeded'});
 lost.ctx.ling.data.register({save:async()=>{writeCount++;return {id:'one'};}});await flush();await lost.tick(8000);await lost.tick(2000);
 assert.equal(writeCount,1);assert.equal(completed,2);assert.deepEqual(lost.calls[1].arguments,lost.calls[2].arguments);
 const failure=setup(q=>q.capability==='data.claim'?{state:'succeeded',data:{operation:'save',request_id:'r3',claim_token:'t',mode:'write',arguments:{}}}:{state:'succeeded'});
 failure.ctx.ling.data.register({save:async()=>{throw new Error('after commit');}});await flush();assert.equal(failure.calls[1].arguments.result.state,'outcome_unknown');
 const unknown=setup(()=>undefined);unknown.ctx.ling.data.register({save:async()=>({})});await unknown.tick(8000);unknown.events.visibilitychange();await flush();assert.equal(unknown.calls.length,1);
 console.log('SDK: commit wait, exactly one handler, hidden pause, receipt retry, error unknown, lost claim stop passed');
})().catch(e=>{console.error(e);process.exitCode=1;});

const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const java=fs.readFileSync(process.argv[2],'utf8'),source=java.split('static final String WORKER_JS="""')[1].split('""";')[0];
const flush=async()=>{for(let i=0;i<20;i++)await Promise.resolve();};
function setup(){const calls=[],ctx={document:{hidden:true},DataBridge:{postMessage:raw=>calls.push(JSON.parse(raw))}};ctx.window=ctx;vm.runInNewContext(source,ctx);return {ctx,calls};}
(async()=>{
 const {ctx,calls}=setup();let finish,count=0;
 assert.equal(ctx.ling.data.background,true);assert.equal(ctx.ling.call,undefined);
 ctx.ling.data.register({save:async(args,meta)=>{count++;assert.equal(meta.requestId,'r1');await new Promise(r=>finish=r);return {body:args.body};}});
 assert.deepEqual(calls[0],{action:'register',operations:['save']});assert.throws(()=>ctx.ling.data.register({}));
 const request=JSON.stringify({request_id:'r1',claim_token:'token',operation:'save',mode:'write',arguments:{body:'中文 😀'}});
 ctx.DataBridge.onmessage({data:request});ctx.DataBridge.onmessage({data:request});await flush();assert.equal(count,1);assert.equal(calls.length,2);assert.equal(calls[1].action,'started');
 // Deliver the next native message inside completion delivery, before it returns.
 // Leaving busy=true until after delivery silently drops that next request.
 const send=ctx.DataBridge.postMessage;let followup=false;
 ctx.DataBridge.postMessage=raw=>{send(raw);if(JSON.parse(raw).action==='complete'&&!followup){followup=true;ctx.DataBridge.onmessage({data:request});}};
 finish();await flush();assert.equal(calls[2].receipt.result.data.body,'中文 😀');assert.equal(calls[2].receipt.claim_token,'token');
 assert.equal(count,2);finish();await flush();assert.equal(calls[4].action,'complete');
 const broken=setup();broken.ctx.ling.data.register({save:async()=>{throw new Error('after commit');}});await broken.ctx.DataBridge.onmessage({data:request});assert.equal(broken.calls[2].receipt.result.state,'outcome_unknown');
 const cycle=setup();cycle.ctx.ling.data.register({save:async()=>{const v={};v.self=v;return v;}});await cycle.ctx.DataBridge.onmessage({data:request});assert.equal(cycle.calls[2].receipt.result.state,'outcome_unknown');
 console.log('Worker: hidden execution, no UI capability, registration, promise commit wait, one in-flight handler, Unicode, exception and serialization uncertainty passed');
})().catch(e=>{console.error(e);process.exitCode=1;});

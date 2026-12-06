(() => {
  'use strict';
  const pending = new Map();
  LingBridge.onmessage = event => {
    const reply = JSON.parse(event.data);
    const item = pending.get(reply.id);
    if (!item) return;
    pending.delete(reply.id); clearTimeout(item.timer); item.resolve(reply.result);
  };
  const call = (capability, args = {}, options = {}) => {
    const id = options.requestId || crypto.randomUUID();
    if (pending.has(id)) return Promise.reject(new Error('Request already pending'));
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => { pending.delete(id); resolve({state:'outcome_unknown',request_id:id,error:'No reply. Query result before retrying a write.'}); }, options.timeoutMs || 120000);
      pending.set(id, {resolve, timer});
      try { LingBridge.postMessage(JSON.stringify({id, capability, arguments:args})); }
      catch (error) {clearTimeout(timer);pending.delete(id);reject(error);}
    });
  };
  let handlers = null, timer = null, pumping = false, completion = null, stopped = false;
  const schedule = () => {clearTimeout(timer);if(handlers && !stopped && !document.hidden)timer=setTimeout(pump,2000);};
  async function pump() {
    if(pumping || stopped || !handlers || document.hidden)return;
    pumping=true;
    try {
      if(!completion) {
        const reply=await call('data.claim',{operations:Object.keys(handlers)},{timeoutMs:8000});
        // A lost claim may already have been delivered: never claim again in this page.
        if(reply.state==='outcome_unknown'){stopped=true;return;}
        if(reply.error_code==='background_only'){stopped=true;return;}
        if(reply.state!=='succeeded')return;
        const request=reply.data;if(!request)return;
        let result;
        try {
          const value=await handlers[request.operation](request.arguments,Object.freeze({requestId:request.request_id,mode:request.mode}));
          // JSON round trip rejects cycles/BigInt and prevents later mutation of the receipt.
          const data=JSON.parse(JSON.stringify(value));result={state:'succeeded',data};
        } catch(error) {
          // A thrown error may occur AFTER a transaction commits. Do not label it safe to retry.
          result={state:'outcome_unknown',error_code:'handler_error'};
        }
        completion={request_id:request.request_id,claim_token:request.claim_token,result};
      }
      if(!document.hidden){
        const reply=await call('data.complete',completion,{timeoutMs:8000});
        if(reply.state==='succeeded')completion=null;
        else if(reply.state==='failed' && reply.error_code!=='storage_unavailable'){
          // Invalid successful output is uncertain for writes; submit a bounded unknown receipt.
          if(completion.result.state==='succeeded')completion.result={state:'outcome_unknown',error_code:'invalid_handler_result'};
          else stopped=true;
        }
      }
    } finally {pumping=false;schedule();}
  }
  const data=Object.freeze({register(operations){
    if(handlers)throw new Error('data_handlers_already_registered');
    if(!operations || Object.keys(operations).length>16 || Object.values(operations).some(fn=>typeof fn!=='function'))throw new Error('invalid_data_handlers');
    handlers=Object.freeze({...operations});pump();
  }});
  document.addEventListener('visibilitychange',()=>{if(document.hidden)clearTimeout(timer);else pump();});
  window.addEventListener('pagehide',()=>clearTimeout(timer));
  Object.defineProperty(window, 'ling', {value:Object.freeze({apiVersion:1,call,data,capabilities:()=>call('capabilities'),result:requestId=>call('requests.get',{request_id:requestId})}),writable:false});
})();

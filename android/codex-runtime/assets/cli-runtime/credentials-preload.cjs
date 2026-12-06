'use strict';
// Native keytar has no Android backend. Resolve the API without touching installed npm packages.
const Module=require('node:module'),path=require('node:path'),fs=require('node:fs');
const keytar=require('./keytar.cjs'),original=Module._load;
const resolve=Module._resolveFilename,adapter=require.resolve('./keytar.cjs');
// resolve-then-require callers must reach the same Android backend as require('keytar').
Module._resolveFilename=function(request,parent,isMain,options){
  if(request==='keytar')return adapter;
  return resolve.apply(this,arguments);
};
Module._load=function(request,parent,isMain){
  if(request==='keytar')return keytar;
  const result=original.apply(this,arguments);
  let resolved;try{resolved=Module._resolveFilename(request,parent)}catch{return result}
  if(typeof resolved!=='string')return result;
  if(resolved.endsWith('/@larksuiteoapi/lark-mcp/dist/auth/utils/storage-manager.js')&&result.StorageManager&&!result.StorageManager.prototype.aiosSecure){
    const proto=result.StorageManager.prototype;proto.aiosSecure=true;
    // Upstream 0.5.x catches initialization/decryption errors and silently uses memory. Fail closed.
    proto.loadStorageData=async function(){await this.initialize();if(!this.isInitializedStorageSuccess)throw keytar.failure();
      if(!fs.existsSync(this.storageFile))return {tokens:{},clients:{}};
      try{return JSON.parse(this.decrypt(fs.readFileSync(this.storageFile,'utf8')))}catch{throw keytar.failure()}};
    proto.saveStorageData=async function(data){await this.initialize();if(!this.isInitializedStorageSuccess)throw keytar.failure();
      keytar.atomicWrite(this.storageFile,this.encrypt(JSON.stringify(data)))};
  }
  if(resolved.endsWith('/@larksuiteoapi/lark-mcp/dist/auth/store.js')&&result.AuthStore&&!result.AuthStore.prototype.aiosSecure){
    const proto=result.AuthStore.prototype;proto.aiosSecure=true;
    // An old access-token timestamp does not prove its refresh token is unusable.
    // Keep phone-owned sessions until explicit logout or a definitive authorization response.
    proto.clearExpiredTokens=async function(){};
    const storage=original.call(this,path.join(path.dirname(resolved),'utils/storage-manager.js'),parent,false).storageManager;
    // clearExpiredTokens also saves during initialization; waiting on AuthStore here deadlocks.
    proto.saveToStorage=async function(){await storage.saveStorageData(this.storageDataCache)};
    // Check the already-started initialization before CLI reports a successful login or starts MCP.
    result.authStore.initialize().then(()=>{if(!result.authStore.isInitializedStorageSuccess)throw keytar.failure()}).catch(()=>{console.error(keytar.failure().message);process.exitCode=1;process.exit(1)});
  }
  return result;
};

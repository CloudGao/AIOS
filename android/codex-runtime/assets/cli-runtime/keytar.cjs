'use strict';
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto');
const root=__dirname,home=()=>fs.realpathSync(process.env.HOME);
function failure(){try{return new Error(JSON.parse(fs.readFileSync(path.join(root,'credential-errors.json'),'utf8')).unavailable)}catch{return new Error('AIOS_CREDENTIAL_STORE_UNAVAILABLE')}}
function rpc(op,service,account,password){return new Promise((resolve,reject)=>{
  const endpoint=process.env.AIOS_CREDENTIAL_SOCKET,token=process.env.AIOS_CREDENTIAL_TOKEN;
  if(!endpoint||!/^aios_cli_credentials_[0-9]+_[a-f0-9-]+$/.test(endpoint)||!token)return reject(failure());
  const challenge=crypto.randomBytes(32).toString('hex');
  const socket=net.createConnection('\0'+endpoint);let bytes=Buffer.alloc(0),settled=false,authenticated=false;
  const finish=(err,value)=>{if(settled)return;settled=true;socket.destroy();err?reject(err):resolve(value)};
  socket.setTimeout(10000,()=>finish(failure()));socket.on('error',()=>finish(failure()));socket.on('end',()=>{if(!settled)finish(failure())});
  socket.on('connect',()=>socket.write(JSON.stringify({challenge})+'\n'));
  socket.on('data',chunk=>{bytes=Buffer.concat([bytes,chunk]);if(bytes.length>2*1024*1024)return finish(failure());const end=bytes.indexOf(10);if(end<0)return;
    try{const r=JSON.parse(bytes.subarray(0,end));bytes=bytes.subarray(end+1);
      if(!authenticated){const expected=crypto.createHmac('sha256',token).update(challenge).digest(),proof=Buffer.from(r.proof||'','base64');
        if(proof.length!==expected.length||!crypto.timingSafeEqual(proof,expected))return finish(failure());authenticated=true;
        socket.write(JSON.stringify({op,home:home(),service,account,password})+'\n');
      }else finish(r.ok?null:failure(),r.result);
    }catch{finish(failure())}});
})}
// One-time compatibility with the previously installed phone wrapper. Never generate a replacement
// key for existing ciphertext. The legacy entry is removed only after secure readback and decryption.
async function migrate(service,account,value){
  if(service!=='lark-mcp'||account!=='encryption-key')return value;
  const legacy=path.join(home(),'.local/share/aios-feishu-keytar.json'),dataFile=path.join(home(),'.local/share/lark-mcp-nodejs/storage.json');
  let old;try{old=JSON.parse(fs.readFileSync(legacy,'utf8'))}catch(e){if(e.code!=='ENOENT')throw failure()}
  const id=service+'\0'+account,key=old?.[id];
  if(key!==undefined){
    if(typeof key!=='string'||!/^[a-f0-9]{64}$/i.test(key)||(value!==null&&value!==key))throw failure();
    if(fs.existsSync(dataFile)){
      try{const [iv,encrypted]=fs.readFileSync(dataFile,'utf8').split(':');const d=crypto.createDecipheriv('aes-256-cbc',Buffer.from(key,'hex'),Buffer.from(iv,'hex'));
        const parsed=JSON.parse(d.update(encrypted,'hex','utf8')+d.final('utf8'));if(!parsed.tokens||!parsed.clients)throw failure();
        const backup=dataFile+'.pre-keystore';if(!fs.existsSync(backup))atomicWrite(backup,fs.readFileSync(dataFile,'utf8'));
      }catch{throw failure()}
    }
    if(value===null)await rpc('setPasswordIfAbsent',service,account,key);
    if(await rpc('getPassword',service,account)!==key)throw failure();
    delete old[id];if(Object.keys(old).length){atomicWrite(legacy,JSON.stringify(old))}else try{fs.unlinkSync(legacy)}catch(e){if(e.code!=='ENOENT')throw e}
    value=key;
  }
  if(value===null&&fs.existsSync(dataFile))throw failure();
  return value;
}
function atomicWrite(file,text){
  fs.mkdirSync(path.dirname(file),{recursive:true,mode:0o700});const tmp=file+'.'+crypto.randomBytes(8).toString('hex')+'.tmp';let fd;
  try{fd=fs.openSync(tmp,'wx',0o600);fs.writeFileSync(fd,text);fs.fsyncSync(fd);fs.closeSync(fd);fd=undefined;fs.renameSync(tmp,file)}
  finally{if(fd!==undefined)fs.closeSync(fd);try{fs.unlinkSync(tmp)}catch(e){if(e.code!=='ENOENT')throw e}}
}
module.exports={
  getPassword:async(s,a)=>migrate(s,a,await rpc('getPassword',s,a)),
  setPassword:async(s,a,p)=>{await rpc(s==='lark-mcp'&&a==='encryption-key'?'setPasswordIfAbsent':'setPassword',s,a,p)},
  deletePassword:(s,a)=>rpc('deletePassword',s,a),
  findCredentials:s=>rpc('findCredentials',s),findPassword:s=>rpc('findPassword',s),
  failure,atomicWrite
};

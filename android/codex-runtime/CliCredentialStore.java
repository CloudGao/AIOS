package os.aios.codex;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

/** Keytar values are wrapped by an Android-owned, non-exportable key. Same UID is the trust boundary. */
final class CliCredentialStore {
    final Context context;
    final AtomicFile file;
    final String alias;
    CliCredentialStore(Context c){this(c,"cli-credentials");}
    CliCredentialStore(Context c,String name){
        if(!name.matches("cli-credentials(?:-test)?"))throw new IllegalArgumentException();
        context=c;alias="aios-"+name;file=new AtomicFile(new File(c.getNoBackupFilesDir(),name+".json"));
    }
    SecretKey key(boolean create)throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(!ks.containsAlias(alias)){
            if(!create)throw new GeneralSecurityException();
            KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());g.generateKey();
        }
        return (SecretKey)ks.getKey(alias,null);
    }
    private JSONObject read()throws Exception{
        if(!file.getBaseFile().exists())return new JSONObject();
        try(InputStream in=file.openRead()){
            byte[] data=in.readNBytes(2*1024*1024+1);if(data.length>2*1024*1024)throw new IOException();
            return new JSONObject(new String(data,StandardCharsets.UTF_8));
        }
    }
    private void write(JSONObject data)throws Exception{
        byte[] bytes=data.toString().getBytes(StandardCharsets.UTF_8);if(bytes.length>2*1024*1024)throw new IOException();
        FileOutputStream out=null;try{out=file.startWrite();out.write(bytes);file.finishWrite(out);}catch(Exception e){if(out!=null)file.failWrite(out);throw e;}
    }
    private static String field(JSONObject q,String name)throws Exception{
        String v=q.getString(name);if(v.isEmpty()||v.length()>512||v.indexOf('\0')>=0)throw new IllegalArgumentException();return v;
    }
    private byte[] aad(String home,String service,String account){return (home+"\0"+service+"\0"+account).getBytes(StandardCharsets.UTF_8);}
    private String id(byte[] aad)throws Exception{return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(aad),Base64.NO_WRAP);}
    private String decrypt(JSONObject row,byte[] aad)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Base64.decode(row.getString("iv"),Base64.NO_WRAP)));
        c.updateAAD(aad);return new String(c.doFinal(Base64.decode(row.getString("data"),Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }
    synchronized Object call(JSONObject q)throws Exception{
        File home=new File(field(q,"home")).getCanonicalFile(),root=context.getFilesDir().getCanonicalFile();
        boolean allowed=home.getParentFile().equals(root)&&(home.getName().equals("codex")||home.getName().matches("provider-[a-z_]+")||home.getName().equals("cli-credentials-test"));
        allowed|=home.equals(new File(root,"cli/home"));
        if(!allowed||!home.isDirectory())throw new SecurityException();
        String namespace=home.getPath(),service=field(q,"service"),op=q.getString("op");
        JSONObject data=read();
        if(op.equals("findCredentials")||op.equals("findPassword")){
            JSONArray result=new JSONArray();for(java.util.Iterator<String> it=data.keys();it.hasNext();){JSONObject row=data.getJSONObject(it.next());
                if(namespace.equals(row.getString("home"))&&service.equals(row.getString("service"))){String account=row.getString("account"),password=decrypt(row,aad(namespace,service,account));
                    if(op.equals("findPassword"))return password;result.put(new JSONObject().put("account",account).put("password",password));}}
            return op.equals("findPassword")?JSONObject.NULL:result;
        }
        String account=field(q,"account");byte[] aad=aad(namespace,service,account);String id=id(aad);
        if(op.equals("getPassword"))return data.has(id)?decrypt(data.getJSONObject(id),aad):JSONObject.NULL;
        if(op.equals("deletePassword")){boolean had=data.has(id);if(had){data.remove(id);write(data);}return had;}
        if(!op.equals("setPassword")&&!op.equals("setPasswordIfAbsent"))throw new IllegalArgumentException();
        String password=q.getString("password");if(password.length()>65536)throw new IllegalArgumentException();
        if(op.equals("setPasswordIfAbsent")&&data.has(id)){
            if(!password.equals(decrypt(data.getJSONObject(id),aad)))throw new GeneralSecurityException();
            return JSONObject.NULL;
        }
        // Never replace a lost Keystore key while ciphertext still exists.
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key(data.length()==0));c.updateAAD(aad);
        JSONObject row=new JSONObject().put("home",namespace).put("service",service).put("account",account)
            .put("iv",Base64.encodeToString(c.getIV(),Base64.NO_WRAP))
            .put("data",Base64.encodeToString(c.doFinal(password.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP));
        data.put(id,row);write(data);return JSONObject.NULL;
    }
}

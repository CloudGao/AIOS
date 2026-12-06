package os.aios.miniapp;

import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Deliberately small, closed JSON-schema dialect. Unknown keywords never silently pass. */
final class DataContract {
 static final int LIMIT=16384;
 static void require(boolean value,String code){if(!value)throw new IllegalArgumentException(code);}
 static void bounded(Object value)throws Exception {require(canonical(value).getBytes(StandardCharsets.UTF_8).length<=LIMIT,"payload_limit");}
 static String canonical(Object v)throws Exception {return canonical(v,0);}
 static String canonical(Object v,int depth)throws Exception {
  require(depth<=20,"payload_depth");
  if(v instanceof JSONObject){JSONObject o=(JSONObject)v;TreeSet<String> keys=new TreeSet<>();o.keys().forEachRemaining(keys::add);StringJoiner out=new StringJoiner(",","{","}");for(String key:keys)out.add(JSONObject.quote(key)+":"+canonical(o.get(key),depth+1));return out.toString();}
  if(v instanceof JSONArray){JSONArray a=(JSONArray)v;StringJoiner out=new StringJoiner(",","[","]");for(int i=0;i<a.length();i++)out.add(canonical(a.get(i),depth+1));return out.toString();}
  if(v==null||v==JSONObject.NULL)return "null";
  if(v instanceof String)return JSONObject.quote((String)v);
  if(v instanceof Number)return JSONObject.numberToString((Number)v);
  if(v instanceof Boolean)return v.toString();
  throw new IllegalArgumentException("invalid_json_value");
 }
 static JSONArray declarations(JSONObject manifest)throws Exception {
  if(!manifest.has("data_access"))return new JSONArray();
  JSONArray operations=manifest.getJSONArray("data_access");require(operations.length()<=16,"declaration_limit");bounded(operations);
  Set<String> names=new HashSet<>();
  for(int i=0;i<operations.length();i++){
   JSONObject op=operations.getJSONObject(i);keys(op,Set.of("name","mode","input_schema","output_schema"));
   String name=op.getString("name");require(name.matches("[a-z][a-z0-9_.]{0,63}")&&names.add(name),"invalid_operation");
   require(Set.of("read","write").contains(op.getString("mode")),"invalid_mode");
   schema(op.getJSONObject("input_schema"),0);schema(op.getJSONObject("output_schema"),0);
   require(op.getJSONObject("input_schema").getString("type").equals("object"),"object_input_required");
  }
  return new JSONArray(operations.toString());
 }
 static void keys(JSONObject o,Set<String> allowed){for(Iterator<String> it=o.keys();it.hasNext();)require(allowed.contains(it.next()),"unsupported_schema_keyword");}
 static void schema(JSONObject s,int depth)throws Exception {
  require(depth<=6,"schema_depth");String type=s.getString("type");
  switch(type){
   case "object":{
    keys(s,Set.of("type","properties","required","additionalProperties"));
    require(s.has("additionalProperties")&&Boolean.FALSE.equals(s.get("additionalProperties")),"closed_object_required");
    JSONObject properties=s.getJSONObject("properties");require(properties.length()<=32,"schema_fields");
    for(Iterator<String> it=properties.keys();it.hasNext();){String k=it.next();require(k.matches("[A-Za-z][A-Za-z0-9_]{0,63}"),"invalid_field");schema(properties.getJSONObject(k),depth+1);}
    JSONArray required=s.optJSONArray("required");if(s.has("required"))require(required!=null,"invalid_required");
    Set<String> seen=new HashSet<>();if(required!=null)for(int i=0;i<required.length();i++)require(properties.has(required.getString(i))&&seen.add(required.getString(i)),"invalid_required");break;
   }
   case "array":keys(s,Set.of("type","items","maxItems"));limit(s,"maxItems",200);schema(s.getJSONObject("items"),depth+1);break;
   case "string":keys(s,Set.of("type","maxLength"));limit(s,"maxLength",8192);break;
   case "integer":case "number":case "boolean":case "null":keys(s,Set.of("type"));break;
   default:throw new IllegalArgumentException("unsupported_schema_type");
  }
 }
 static void limit(JSONObject s,String key,int max)throws Exception {Object n=s.get(key);require(n instanceof Number&&((Number)n).doubleValue()==s.getInt(key)&&s.getInt(key)>=0&&s.getInt(key)<=max,"invalid_schema_limit");}
 static void validate(JSONObject s,Object v)throws Exception {
  String type=s.getString("type");
  switch(type){
   case "object":{
    require(v instanceof JSONObject,"schema_type");JSONObject o=(JSONObject)v,properties=s.getJSONObject("properties");
    JSONArray required=s.optJSONArray("required");if(required!=null)for(int i=0;i<required.length();i++)require(o.has(required.getString(i)),"required_field");
    for(Iterator<String> it=o.keys();it.hasNext();){String k=it.next();require(properties.has(k),"unknown_field");validate(properties.getJSONObject(k),o.get(k));}break;
   }
   case "array":require(v instanceof JSONArray,"schema_type");JSONArray a=(JSONArray)v;require(a.length()<=s.getInt("maxItems"),"schema_limit");for(int i=0;i<a.length();i++)validate(s.getJSONObject("items"),a.get(i));break;
   case "string":require(v instanceof String,"schema_type");require(((String)v).codePointCount(0,((String)v).length())<=s.getInt("maxLength"),"schema_limit");break;
   case "number":case "integer":require(v instanceof Number&&Double.isFinite(((Number)v).doubleValue()),"schema_type");if(type.equals("integer"))require(((Number)v).doubleValue()==Math.rint(((Number)v).doubleValue())&&Math.abs(((Number)v).doubleValue())<=9007199254740991d,"schema_integer");break;
   case "boolean":require(v instanceof Boolean,"schema_type");break;
   case "null":require(v==JSONObject.NULL,"schema_type");break;
   default:throw new IllegalArgumentException("unsupported_schema_type");
  }
 }
 static JSONObject operation(JSONObject app,String name,String mode)throws Exception {
  require("installed".equals(app.getString("state")),"app_unavailable");
  JSONArray ops=declarations(app.getJSONObject("manifest"));for(int i=0;i<ops.length();i++){JSONObject op=ops.getJSONObject(i);if(name.equals(op.getString("name"))){require(mode.equals(op.getString("mode")),"mode_mismatch");return op;}}
  throw new IllegalArgumentException("operation_not_declared");
 }
}

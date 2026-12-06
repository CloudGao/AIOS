package os.aios.agent;

import org.json.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Snapshot-local semantic index. Never holds Android nodes or performs input. */
final class UiSemanticTree {
    static final int DEFAULT_LIMIT=80, MAX_LIMIT=200, MAX_CHARS=24000;
    static final class Invalid extends IllegalArgumentException {
        final String code;
        Invalid(String code){super(code);this.code=code;}
    }
    static final class Entry {
        final String ref,parent,window;
        final JSONObject node;
        final int start;
        int end;
        Entry(String ref,String parent,String window,JSONObject node,int start){
            this.ref=ref;this.parent=parent;this.window=window;this.node=node;this.start=start;
        }
    }
    final JSONArray windows;
    final ArrayList<Entry> entries=new ArrayList<>();
    final Map<String,Entry> byRef=new LinkedHashMap<>();
    final Set<String> issued=new HashSet<>();
    final boolean sourceTruncated;
    final String digest;
    UiSemanticTree(JSONArray source,boolean truncated)throws Exception {
        windows=new JSONArray(source.toString());sourceTruncated=truncated||cut(windows);
        for(int i=0;i<windows.length();i++){
            JSONObject window=windows.getJSONObject(i),root=window.optJSONObject("root");
            index(root==null?window:root,"",window.optString("window_id",Integer.toString(i)));
        }
        byte[] hash=MessageDigest.getInstance("SHA-256").digest(windows.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hex=new StringBuilder();for(byte b:hash)hex.append(String.format(Locale.ROOT,"%02x",b&255));digest=hex.toString();
    }
    static boolean cut(Object value)throws Exception {
        if(value instanceof JSONArray){JSONArray a=(JSONArray)value;for(int i=0;i<a.length();i++)if(cut(a.get(i)))return true;}
        if(value instanceof JSONObject){JSONObject n=(JSONObject)value;if(n.optBoolean("children_truncated"))return true;return cut(n.opt("children"))||cut(n.opt("root"));}
        return false;
    }
    void index(JSONObject n,String parent,String window)throws Exception {
        if(n.optBoolean("password")){n.put("text","[redacted]");for(String key:new String[]{"description","hint","state_description"})n.remove(key);}
        String ref="e"+(entries.size()+1);Entry e=new Entry(ref,parent,window,n,entries.size());
        entries.add(e);byRef.put(ref,e);
        String next=meaningful(n)?ref:parent;
        JSONArray children=n.optJSONArray("children");
        if(children!=null)for(int i=0;i<children.length();i++)index(children.getJSONObject(i),next,window);
        e.end=entries.size();
    }
    static String value(JSONObject n,String key){
        if(n.optBoolean("password")&&Set.of("text","description","hint","state_description").contains(key))return "";
        return n.isNull(key)?"":n.optString(key,"");
    }
    static boolean visible(JSONObject n){return n.optBoolean("visible_to_user",true)&&n.optBoolean("bounds_valid",true);}
    static boolean control(JSONObject n){return n.optBoolean("clickable")||n.optBoolean("long_clickable")||n.optBoolean("editable")||n.optBoolean("scrollable")||n.optBoolean("checkable");}
    static boolean meaningful(JSONObject n){
        return visible(n)&&(control(n)||n.optBoolean("heading")||!value(n,"text").isEmpty()||!value(n,"description").isEmpty()||!value(n,"hint").isEmpty()||!value(n,"state_description").isEmpty());
    }
    static String role(JSONObject n){
        String c=value(n,"class").toLowerCase(Locale.ROOT);
        if(n.optBoolean("editable"))return "textbox";
        if(c.contains("switch"))return "switch";
        if(c.contains("radiobutton"))return "radio";
        if(n.optBoolean("checkable"))return "checkbox";
        if(n.optBoolean("heading"))return "heading";
        if(n.optBoolean("scrollable"))return "scroll";
        if(c.contains("button"))return "button";
        if(n.optBoolean("clickable")||n.optBoolean("long_clickable"))return "item";
        return "text";
    }
    static int integer(JSONObject q,String key,int def,int min,int max){
        if(!q.has(key))return def;Object o=q.opt(key);
        if(!(o instanceof Number))throw new Invalid("invalid_tree_options");
        double d=((Number)o).doubleValue();if(!Double.isFinite(d)||d!=Math.rint(d)||d<min||d>max)throw new Invalid("invalid_tree_options");return (int)d;
    }
    static String string(JSONObject q,String key,String def){
        if(!q.has(key))return def;if(!(q.opt(key) instanceof String))throw new Invalid("invalid_tree_options");return q.optString(key);
    }
    static void validate(JSONObject q){
        String op=q.optString("op");
        if(op.equals("tree")){
            if(!Set.of("compact","raw").contains(string(q,"format","compact")))throw new Invalid("invalid_tree_options");
            integer(q,"offset",0,0,100000);integer(q,"limit",DEFAULT_LIMIT,1,MAX_LIMIT);integer(q,"text_limit",240,32,8000);
            if(string(q,"query","").length()>256)throw new Invalid("invalid_tree_options");
            string(q,"scope_ref","");
            if((q.has("scope_ref")||q.optInt("offset")>0)&&!hasObservation(q))throw new Invalid("snapshot_required");
            if(q.optString("format").equals("raw")&&(q.has("scope_ref")||q.has("query")||q.has("offset")||q.has("limit")||q.has("text_limit")))throw new Invalid("invalid_tree_options");
        }
        if(q.has("ref")&&(!Set.of("tap","double_tap","long_press").contains(op)||!(q.opt("ref") instanceof String)||q.has("x")||q.has("y")))throw new Invalid("invalid_ref");
    }
    static boolean hasObservation(JSONObject q){return q.has("observation_id")||q.has("observation_token")||q.has("observation");}
    boolean include(Entry e){
        if(!meaningful(e.node))return false;
        // Suppress a duplicated leaf label only when its semantic parent already says exactly it.
        if(!control(e.node)&&!e.node.optBoolean("heading")&&!e.parent.isEmpty()){
            Entry parent=byRef.get(e.parent);String text=value(e.node,"text"),description=value(e.node,"description");
            if(!text.isEmpty()&&description.isEmpty()&&value(e.node,"state_description").isEmpty()&&value(e.node,"hint").isEmpty()
                &&(text.equals(value(parent.node,"text"))||text.equals(value(parent.node,"description"))))return false;
        }
        return true;
    }
    JSONObject row(Entry e,int textLimit)throws Exception {
        JSONObject n=e.node,r=new JSONObject().put("ref",e.ref).put("role",role(n)).put("window",e.window);
        if(!e.parent.isEmpty())r.put("parent",e.parent);
        JSONArray shortened=new JSONArray();int remaining=8000;
        for(String key:new String[]{"text","description","hint","state_description"}){
            String s=value(n,key);if(s.isEmpty()||(key.equals("description")&&s.equals(value(n,"text"))))continue;
            int points=s.codePointCount(0,s.length());
            int end=s.offsetByCodePoints(0,Math.min(points,textLimit));end=Math.min(end,remaining);
            if(end>0&&end<s.length()&&Character.isHighSurrogate(s.charAt(end-1)))end--;
            if(end<s.length()){s=s.substring(0,end);shortened.put(key);}
            remaining-=s.length();
            r.put(key,s);
        }
        if(shortened.length()>0)r.put("text_truncated",shortened);
        if(n.optBoolean("password"))r.put("password",true);
        JSONArray actions=new JSONArray();
        if(n.optBoolean("enabled",true)){
            if(n.optBoolean("clickable"))actions.put("tap");
            if(n.optBoolean("long_clickable"))actions.put("long_press");
            if(n.optBoolean("editable"))actions.put("text_after_focus");
            if(n.optBoolean("scrollable"))actions.put("swipe");
        }
        if(actions.length()>0)r.put("actions",actions);
        if(!n.optBoolean("enabled",true))r.put("enabled",false);
        if(n.optBoolean("checkable"))r.put("checked",n.optBoolean("checked"));
        if(n.optBoolean("selected"))r.put("selected",true);
        if(n.optBoolean("focused"))r.put("focused",true);
        // Scroll gestures still require bounds; taps use refs, keeping ordinary rows small.
        if(n.optBoolean("scrollable")&&n.has("bounds"))r.put("bounds",n.getJSONArray("bounds"));
        return r;
    }
    JSONObject publish(JSONObject result,JSONObject q)throws Exception {
        validate(q);JSONObject out=new JSONObject(result.toString());out.remove("windows");
        out.put("tree_format",q.optString("format","compact")).put("source_truncated",sourceTruncated).put("structure_digest",digest);
        if(q.optString("format").equals("raw"))return out.put("windows",new JSONArray(windows.toString())).put("truncated",sourceTruncated);
        Entry scope=null;
        if(q.has("scope_ref")){scope=byRef.get(q.optString("scope_ref"));if(scope==null||!issued.contains(scope.ref))throw new Invalid("invalid_ref");}
        String query=q.optString("query","").toLowerCase(Locale.ROOT);ArrayList<Entry> matches=new ArrayList<>();
        for(Entry e:entries){
            if(scope!=null&&(e.start<scope.start||e.start>=scope.end)||!include(e))continue;
            boolean match=query.isEmpty();
            for(String key:new String[]{"text","description","hint","state_description","id"})if(value(e.node,key).toLowerCase(Locale.ROOT).contains(query))match=true;
            if(match)matches.add(e);
        }
        int offset=integer(q,"offset",0,0,100000),limit=integer(q,"limit",DEFAULT_LIMIT,1,MAX_LIMIT),textLimit=integer(q,"text_limit",240,32,8000);
        if(offset>matches.size())throw new Invalid("invalid_tree_options");
        JSONArray rows=new JSONArray(),context=new JSONArray();Set<String> added=new HashSet<>();int used=0,next=offset;
        for(;next<matches.size()&&rows.length()<limit;next++){
            Entry e=matches.get(next);JSONObject item=row(e,textLimit);ArrayList<Entry> ancestors=new ArrayList<>();
            String parent=e.parent;while(!parent.isEmpty()){Entry a=byRef.get(parent);if(!added.contains(parent))ancestors.add(a);parent=a.parent;}
            int cost=item.toString().length();for(Entry a:ancestors)cost+=row(a,Math.min(textLimit,80)).toString().length();
            if(used+cost>MAX_CHARS)break;
            used+=cost;for(int j=ancestors.size()-1;j>=0;j--){Entry a=ancestors.get(j);context.put(row(a,Math.min(textLimit,80)));added.add(a.ref);issued.add(a.ref);}
            rows.put(item);added.add(e.ref);issued.add(e.ref);
        }
        out.put("elements",rows);if(context.length()>0)out.put("context",context);
        out.put("matched_elements",matches.size()).put("offset",offset).put("returned_elements",rows.length());
        boolean more=next<matches.size();out.put("truncated",sourceTruncated||more);
        if(more)out.put("next_offset",next);
        out.put("query",q.optString("query","")).put("scope_ref",q.optString("scope_ref",""));
        return out;
    }
    Entry target(JSONObject q){
        String ref=q.optString("ref");Entry e=byRef.get(ref);
        if(e==null||!issued.contains(ref)||!visible(e.node)||!e.node.optBoolean("enabled",true))throw new Invalid("invalid_ref");
        String op=q.optString("op");if(op.equals("long_press")?!e.node.optBoolean("long_clickable"):!e.node.optBoolean("clickable"))throw new Invalid("invalid_ref");
        JSONArray b=e.node.optJSONArray("bounds");if(b==null||b.length()!=4||b.optInt(0)>=b.optInt(2)||b.optInt(1)>=b.optInt(3))throw new Invalid("invalid_ref");return e;
    }
    JSONObject input(JSONObject q)throws Exception {
        if(!q.has("ref"))return q;validate(q);Entry e=target(q);JSONArray b=e.node.getJSONArray("bounds");
        JSONObject out=new JSONObject(q.toString());out.remove("ref");return out.put("x",b.getInt(0)+(b.getInt(2)-b.getInt(0))/2).put("y",b.getInt(1)+(b.getInt(3)-b.getInt(1))/2);
    }
    boolean sameTarget(JSONObject request,JSONArray current)throws Exception {
        Entry before=target(request);
        if(windows.length()!=current.length())return false;
        for(int i=0;i<windows.length();i++){
            JSONObject oldWindow=windows.getJSONObject(i),newWindow=current.getJSONObject(i);
            if(!oldWindow.optString("window_id").equals(newWindow.optString("window_id")))return false;
        }
        UiSemanticTree fresh=new UiSemanticTree(current,false);Entry after=fresh.byRef.get(before.ref);
        if(after==null||!before.window.equals(after.window)||!visible(after.node))return false;
        // Compare target subtree too: list-row labels may live in non-clickable children.
        return before.node.toString().equals(after.node.toString());
    }
}

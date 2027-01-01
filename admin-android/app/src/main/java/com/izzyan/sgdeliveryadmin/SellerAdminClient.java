package com.izzyan.sgdeliveryadmin;

import android.content.Context;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.security.SecureRandom;
import java.util.Locale;
import android.os.SystemClock;

/** Firebase client access only. Firewall/Rules, not this client, grant the administrator role. */
final class SellerAdminClient {
    static final boolean TESTING=false;
    static final String PROJECT="sg-delivery-live-sync-testing";
    static final String REGISTRY="sellerRegistry";
    private static final String ADMIN_EMAIL_SHA256="2c9dafe4dd5a1212b97ebd9a8e98733db0817d089051d2d20419743260d7df73";
    static final String API_KEY="AIzaSyDytplf_h5cKLB1ElwKi4jwWRHHkvMeLa4";
    private static final String AUTH="https://identitytoolkit.googleapis.com/v1/accounts:";
    private static final String FIRE="https://firestore.googleapis.com/v1/projects/"+PROJECT+"/databases/(default)/documents";
    private final SellerAdminVault vault;
    private JSONObject state;
    private String token="";
    private long validUntil;
    SellerAdminClient(Context ctx) throws Exception {vault=new SellerAdminVault(ctx);state=vault.load();}
    boolean connected(){return !state.optString("refresh").isEmpty();}
    boolean pending(){return state.optJSONObject("pending")!=null;}
    String adminEmail(){return state.optString("email");}
    static String normalizeEmail(String e){return e.trim().toLowerCase(Locale.ROOT);}
    static boolean isDedicatedAdmin(String email){
        try {
            java.security.MessageDigest md=java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash=md.digest(normalizeEmail(email).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex=new StringBuilder();
            for(byte b:hash)hex.append(String.format(Locale.ROOT,"%02x", b&255));
            return ADMIN_EMAIL_SHA256.equals(hex.toString());
        }catch(Exception e){return false;}
    }
    static boolean validEmail(String e){
        if(e==null)return false;
        e=normalizeEmail(e);
        if(e.length()>180||isDedicatedAdmin(e)||e.equals("admin-testing@sgdelivery.example")||
            !e.matches("[a-z0-9._%+-]+@[a-z0-9.-]+[.][a-z]{2,}"))return false;
        String domain=e.substring(e.lastIndexOf('@')+1);
        return !domain.endsWith(".example")&&!domain.endsWith(".invalid")&&!domain.endsWith(".test")&&!domain.endsWith(".localhost")&&
            !domain.equals("example.com")&&!domain.equals("example.org")&&!domain.equals("example.net");
    }
    static String generatePassword(){
        String alphabet="ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        SecureRandom random=new SecureRandom();StringBuilder p=new StringBuilder("Sg!7");
        for(int i=0;i<24;i++)p.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return p.toString();
    }
    private static String enc(String s) throws Exception{return URLEncoder.encode(s,"UTF-8");}
    static final class ApiError extends Exception {
        final int status;final String code;
        ApiError(int s,String c){super("Request not confirmed");status=s;code=c;}
    }
    private JSONObject request(String method,String dest,String bearer,String body,String type) throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL(dest).openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(20000);c.setReadTimeout(30000);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept","application/json");
            if(!bearer.isEmpty())c.setRequestProperty("Authorization","Bearer "+bearer);
            if(body!=null){
                byte[] raw=body.getBytes(StandardCharsets.UTF_8);c.setDoOutput(true);
                c.setRequestProperty("Content-Type",type);c.setFixedLengthStreamingMode(raw.length);
                try(OutputStream out=c.getOutputStream()){out.write(raw);}
            }
            int status=c.getResponseCode();InputStream in=status>=200&&status<300?c.getInputStream():c.getErrorStream();
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            if(in!=null)try(InputStream s=in){byte[] b=new byte[4096];int n;while((n=s.read(b))!=-1){if(buffer.size()+n>1024*1024)throw new IOException("Response too large");buffer.write(b,0,n);}}
            JSONObject r=buffer.size()==0?new JSONObject():new JSONObject(new String(buffer.toByteArray(),StandardCharsets.UTF_8));
            if(status<200||status>=300){
                JSONObject error=r.optJSONObject("error");String code=error==null?"":error.optString("message","");
                // Do not surface response bodies that could include request data.
                throw new ApiError(status,code.matches("[A-Z0-9_]{1,80}")?code:"");
            }
            return r;
        }finally{c.disconnect();}
    }
    private JSONObject auth(String action,JSONObject payload) throws Exception{
        return request("POST",AUTH+action+"?key="+API_KEY,"",payload.toString(),"application/json");
    }
    private String token() throws Exception{
        if(!connected())throw new ApiError(401,"NOT_CONNECTED");
        if(!token.isEmpty()&&SystemClock.elapsedRealtime()<validUntil)return token;
        JSONObject r=request("POST","https://securetoken.googleapis.com/v1/token?key="+API_KEY,"",
            "grant_type=refresh_token&refresh_token="+enc(state.getString("refresh")),"application/x-www-form-urlencoded");
        if(!state.getString("uid").equals(r.getString("user_id")))throw new ApiError(403,"WRONG_ADMIN");
        String refreshed=r.getString("refresh_token");
        JSONObject next=new JSONObject(state.toString()).put("refresh",refreshed);
        vault.save(next);state=next;
        token=r.getString("id_token");validUntil=SystemClock.elapsedRealtime()+3000000;
        return token;
    }
    void connect(String email,String password) throws Exception{
        if(connected())throw new ApiError(409,"ALREADY_CONNECTED");
        email=normalizeEmail(email);
        if(!isDedicatedAdmin(email))throw new ApiError(403,"ADMIN_ACCOUNT_ONLY");
        JSONObject r=auth("signInWithPassword",new JSONObject().put("email",email).put("password",password).put("returnSecureToken",true));
        // A normal seller account must never be saved as an admin session.
        String id=r.getString("idToken");
        request("GET",FIRE+"/"+REGISTRY+"?pageSize=1",id,null,"application/json");
        JSONObject next=new JSONObject(state.toString()).put("uid",r.getString("localId"))
            .put("refresh",r.getString("refreshToken")).put("email",email);
        vault.save(next);state=next;token=id;validUntil=SystemClock.elapsedRealtime()+3000000;
    }
    private JSONObject fs(String method,String path,JSONObject body) throws Exception{
        return request(method,FIRE+"/"+path,token(),body==null?null:body.toString(),"application/json");
    }
    private static JSONObject str(String v) throws Exception{return new JSONObject().put("stringValue",v);}
    private static JSONObject bool(boolean v) throws Exception{return new JSONObject().put("booleanValue",v);}
    private static String field(JSONObject f,String k){JSONObject m=f.optJSONObject(k);return m==null?"":m.optString("stringValue");}
    private static boolean active(JSONObject f){JSONObject m=f.optJSONObject("active");return m!=null&&m.optBoolean("booleanValue");}
    JSONArray sellers() throws Exception{
        JSONArray out=new JSONArray();String page="";
        do{
            JSONObject r=fs("GET",REGISTRY+"?pageSize=100"+(page.isEmpty()?"":"&pageToken="+enc(page)),null);
            JSONArray rows=r.optJSONArray("documents");
            if(rows!=null)for(int i=0;i<rows.length();i++){
                JSONObject d=rows.getJSONObject(i),f=d.getJSONObject("fields");String name=d.getString("name");
                String uid=name.substring(name.lastIndexOf('/')+1);
                if(uid.matches("[A-Za-z0-9_-]{1,128}"))out.put(new JSONObject().put("uid",uid).put("name",field(f,"name")).put("email",field(f,"email")).put("active",active(f)).put("revision",d.getString("updateTime")));
            }
            page=r.optString("nextPageToken");if(out.length()>500)throw new ApiError(429,"TOO_MANY_SELLERS");
        }while(!page.isEmpty());
        return out;
    }
    JSONObject create(String name,String email) throws Exception{
        email=normalizeEmail(email);name=name.trim();
        if(name.isEmpty()||name.length()>80||!validEmail(email)||email.equals(adminEmail()))throw new ApiError(400,"INVALID_SELLER");
        if(pending())throw new ApiError(409,"PENDING_SETUP");
        // Check existing registry first. New Auth account is not granted until registry creation.
        JSONArray rows=sellers();for(int i=0;i<rows.length();i++)if(email.equals(rows.getJSONObject(i).getString("email")))throw new ApiError(409,"SELLER_EXISTS");
        JSONObject p=new JSONObject().put("email",email).put("name",name).put("password",generatePassword());
        JSONObject next=new JSONObject(state.toString()).put("pending",p);vault.save(next);state=next;
        return finishPending();
    }
    JSONObject finishPending() throws Exception{
        JSONObject p=state.optJSONObject("pending");if(p==null)throw new ApiError(404,"NO_PENDING");
        String email=p.getString("email"),password=p.getString("password"),name=p.getString("name");
        JSONObject a;String uid=p.optString("uid");
        if(uid.isEmpty()){
            JSONObject credentials=new JSONObject().put("email",email).put("password",password).put("returnSecureToken",true);
            try{a=auth("signUp",credentials);}catch(ApiError e){
                if(!"EMAIL_EXISTS".equals(e.code))throw e;
                // Only recover an interrupted signup if the original random password proves ownership.
                try{a=auth("signInWithPassword",credentials);}catch(ApiError wrong){
                    if(wrong.code.equals("INVALID_LOGIN_CREDENTIALS")||wrong.code.equals("INVALID_PASSWORD")||wrong.code.equals("EMAIL_NOT_FOUND")){
                        clearPending();throw new ApiError(409,"EMAIL_ALREADY_REGISTERED");
                    }
                    throw wrong;
                }
            }
            uid=a.getString("localId");if(!uid.matches("[A-Za-z0-9_-]{1,128}"))throw new ApiError(502,"INVALID_UID");
            JSONObject next=new JSONObject(state.toString());
            next.getJSONObject("pending").put("uid",uid);vault.save(next);state=next;
        }
        try{
            JSONObject f=new JSONObject().put("name",str(name)).put("email",str(email)).put("active",bool(true));
            // The create-only document prevents a retry reactivating a revoked seller.
            String doc="projects/"+PROJECT+"/databases/(default)/documents/"+REGISTRY+"/"+uid;
            JSONObject write=new JSONObject().put("update",new JSONObject().put("name",doc).put("fields",f)).put("currentDocument",new JSONObject().put("exists",false));
            request("POST",FIRE+":commit",token(),new JSONObject().put("writes",new JSONArray().put(write)).toString(),"application/json");
        }catch(ApiError e){
            if(e.status!=409&&e.status!=412&&e.status!=400&&e.status!=403)throw e;
            JSONObject row=fs("GET",REGISTRY+"/"+uid,null).getJSONObject("fields");
            if(!field(row,"email").equals(email)||!field(row,"name").equals(name)||!active(row))throw new ApiError(409,"SELLER_CONFLICT");
        }
        return new JSONObject().put("name",name).put("email",email).put("password",password);
    }
    void clearPending() throws Exception{
        JSONObject next=new JSONObject(state.toString());next.remove("pending");vault.save(next);state=next;
    }
    void setActive(String uid,String revision,boolean allowed) throws Exception{
        if(!uid.matches("[A-Za-z0-9_-]{1,128}")||revision.isEmpty())throw new ApiError(400,"INVALID_SELLER");
        String doc="projects/"+PROJECT+"/databases/(default)/documents/"+REGISTRY+"/"+uid;
        JSONObject write=new JSONObject().put("update",new JSONObject().put("name",doc).put("fields",new JSONObject().put("active",bool(allowed))))
            .put("updateMask",new JSONObject().put("fieldPaths",new JSONArray().put("active"))).put("currentDocument",new JSONObject().put("updateTime",revision));
        request("POST",FIRE+":commit",token(),new JSONObject().put("writes",new JSONArray().put(write)).toString(),"application/json");
    }
    void resetPassword(String email) throws Exception{
        // Verify admin permission again and select an existing registry entry, never send at startup.
        JSONArray rows=sellers();boolean found=false;
        for(int i=0;i<rows.length();i++)if(email.equals(rows.getJSONObject(i).getString("email")))found=true;
        if(!found)throw new ApiError(404,"SELLER_NOT_FOUND");
        if(!validEmail(email))throw new ApiError(400,"INVALID_SELLER"); // Never send reset mail to reserved or admin addresses.
        auth("sendOobCode",new JSONObject().put("requestType","PASSWORD_RESET").put("email",email));
    }
}

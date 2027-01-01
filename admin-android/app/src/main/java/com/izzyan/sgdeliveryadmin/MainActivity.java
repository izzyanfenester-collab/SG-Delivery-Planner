package com.izzyan.sgdeliveryadmin;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.security.keystore.UserNotAuthenticatedException;
import android.view.*;
import android.widget.*;
import android.text.InputType;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final int navy=Color.rgb(10,23,41), panel=Color.rgb(19,39,63), gold=Color.rgb(226,190,114), muted=Color.rgb(162,181,203), white=Color.rgb(240,245,249);
    private LinearLayout root,body;
    private TextView status;
    private AdminClient client;
    private SellerAdminClient sellerClient;
    private String fingerprint="";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private boolean checking, unlocked, busy, destroyed;
    private long authUntil,session;
    private AlertDialog activeDialog;
    private static final int UNLOCK=100;
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        showLocked();
    }
    private TextView text(String value,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);t.setLineSpacing(dp(3),1.0f);return t;
    }
    private GradientDrawable bg(int color,int radius){GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(dp(radius));return b;}
    private void add(LinearLayout container,View view,int top){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);container.addView(view,p);
    }
    private Button button(LinearLayout at,String title,boolean primary,Runnable action){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(15);b.setTextColor(primary?navy:gold);
        b.setBackground(bg(primary?gold:Color.rgb(29,49,72),12));b.setMinHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));
        b.setOnClickListener(v->{if(!busy)action.run();});add(at,b,10);return b;
    }
    private LinearLayout card(){
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(16),dp(16),dp(16),dp(16));l.setBackground(bg(panel,16));return l;
    }
    private void frame(String subtitle){
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(navy);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets x=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(dp(20)+x.left,dp(14)+x.top,dp(20)+x.right,dp(12)+x.bottom);}
            else v.setPadding(dp(20),dp(14),dp(20),dp(12));
            return insets;
        });
        root.setPadding(dp(20),dp(14),dp(20),dp(12));
        add(root,text("SG DELIVERY",14,gold,true),0);
        add(root,text("Private Admin",28,white,true),4);
        add(root,text(subtitle,14,muted,false),5);
        status=text("",14,gold,false);add(root,status,12);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);root.requestApplyInsets();
    }
    private void showLocked(){
        unlocked=false;session++;authUntil=0;busy=false;sellerClient=null;
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        frame("V1.2 TESTING • Administrator only");
        LinearLayout c=card();add(c,text("Device security",20,white,true),0);
        add(c,text("Unlock using your Android screen lock. Your admin key never leaves this phone.",15,muted,false),8);
        KeyguardManager kg=getSystemService(KeyguardManager.class);
        if(!kg.isDeviceSecure()){status.setText("Set a secure PIN, pattern or password in Android Settings first.");}
        else {
            try{
                if(client==null)client=new AdminClient();
                fingerprint=client.fingerprint();
                add(c,text("Admin device fingerprint",13,muted,true),14);
                TextView id=text(fingerprint,13,white,false);id.setTypeface(Typeface.MONOSPACE);add(c,id,5);
                button(c,"Copy admin fingerprint",false,()->copy("Admin device fingerprint",fingerprint,false));
                button(c,"Unlock admin panel",true,this::unlock);
                status.setText("First use: approve this fingerprint in Render.");
            }catch(Exception e){status.setText("Secure key unavailable. Check the phone's screen lock. No key was shared.");}
        }
        add(body,c,16);
        add(body,text("This app is separate from the runner application. No runner data is stored on this phone.",13,muted,false),18);
    }
    private void unlock(){
        KeyguardManager km=getSystemService(KeyguardManager.class);
        Intent i=km.createConfirmDeviceCredentialIntent("SG Delivery Private Admin","Confirm your identity to manage runner access");
        if(i==null){status.setText("Set a secure screen lock first.");return;}
        checking=true;startActivityForResult(i,UNLOCK);
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==UNLOCK){checking=false;if(result==RESULT_OK){unlocked=true;authUntil=SystemClock.elapsedRealtime()+240000;showHome();timer.postDelayed(()->{if(unlocked&&!validSession())showLocked();},240000);}else showLocked();}
    }
    private boolean validSession(){return unlocked&&SystemClock.elapsedRealtime()<authUntil;}
    @Override protected void onStop(){super.onStop();if(!checking&&unlocked)showLocked();}
    @Override protected void onDestroy(){destroyed=true;timer.removeCallbacksAndMessages(null);worker.shutdownNow();super.onDestroy();}
    private interface Result {void show(JSONObject data) throws Exception;}
    private void request(String operation,JSONObject data,Result result){
        if(!validSession()){showLocked();return;}
        if(busy)return;busy=true;long id=session;status.setText("Connecting securely…");
        worker.execute(()->{
            try{JSONObject r=client.request(operation,data);runOnUiThread(()->{
                if(destroyed||id!=session)return;
                busy=false;if(!validSession()){showLocked();return;}
                status.setText("Secure connection • "+format(Long.toString(System.currentTimeMillis())));
                try{result.show(r);}catch(Exception ex){status.setText("Unexpected response. Refresh and retry.");}
            });}catch(Exception e){runOnUiThread(()->{
                if(destroyed||id!=session)return;busy=false;
                if(e instanceof UserNotAuthenticatedException){showLocked();return;}
                if(e instanceof AdminClient.HttpError){int s=((AdminClient.HttpError)e).status;
                    if(s==409)status.setText("This device may have changed. Refresh the list before trying again.");
                    else if(s==422)status.setText("Original registration unavailable. Access remains blocked. Check with the owner.");
                    else if(s==404 && isChange(operation))status.setText("Registration not found. Refresh the device list.");
                    else if(s==403||s==404)status.setText("Admin not authorised, or service unavailable. Verify your fingerprint with the owner.");
                    else if(s==429)status.setText("Too many requests. Wait a minute.");
                    else if(s==401)status.setText("Authentication rejected. Enable automatic date and time, then unlock again.");
                    else status.setText("Request not confirmed (HTTP "+s+"). Refresh before retrying.");
                }else status.setText("Connection not confirmed. Check internet and retry; do not assume an action failed.");
            });}
        });
    }
    private void showHome(){
        if(!validSession()){showLocked();return;}
        frame("V1.2 TESTING • Administrator only");
        status.setText("Phone unlocked • 4-minute session");
        LinearLayout c=card();add(c,text("Runner activation",20,white,true),0);
        add(c,text("Create a single-use code valid for 15 minutes.",14,muted,false),6);
        button(c,"Generate activation code",true,this::issueDialog);add(body,c,14);
        LinearLayout d=card();add(d,text("Registered devices",20,white,true),0);
        add(d,text("Review activity, restore access or remove a runner device.",14,muted,false),6);
        button(d,"Manage devices",false,this::list);add(body,d,12);
        LinearLayout sc=card();add(sc,text("Seller accounts",20,white,true),0);add(sc,text("Create separate seller logins. Seller data and runner assignments stay private.",14,muted,false),6);button(sc,"Manage Sellers",true,this::manageSellers);add(body,sc,12);
        LinearLayout h=card();add(h,text("Service status",20,white,true),0);TextView details=text("Not checked yet",15,muted,false);add(h,details,7);
        button(h,"Check live backend",false,()->request("status",new JSONObject(),r->{
            JSONObject stats=r.optJSONObject("traffic");details.setText("API: "+r.optString("api")+"\nRegistry: "+r.optString("registry")+"\nTraffic refreshes since restart: "+(stats==null?"Unknown":stats.optLong("completed",0))+"\nRefresh failures since restart: "+(stats==null?"Unknown":stats.optLong("failures",0)));
        }));add(body,h,12);
        button(body,"Lock admin panel",false,this::showLocked);
    }
    private interface SellerAction {JSONObject execute(SellerAdminClient c)throws Exception;}
    private void sellerRequest(SellerAction action,Result result){
        if(!validSession()){showLocked();return;}
        if(busy)return;
        busy=true;long id=session;status.setText("Connecting to private seller registry…");
        SellerAdminClient existing=sellerClient;
        worker.execute(()->{
            try{
                SellerAdminClient c=existing==null?new SellerAdminClient(this):existing;
                JSONObject data=action.execute(c);
                runOnUiThread(()->{
                    if(destroyed||id!=session)return;
                    busy=false;if(!validSession()){showLocked();return;}
                    sellerClient=c;status.setText("Firebase Spark • RM0");
                    try{result.show(data);}catch(Exception e){status.setText("Unexpected response. Reopen Manage Sellers.");}
                });
            }catch(Exception e){runOnUiThread(()->{
                if(destroyed||id!=session)return;busy=false;
                if(e instanceof UserNotAuthenticatedException){showLocked();return;}
                if(e instanceof SellerAdminClient.ApiError){
                    SellerAdminClient.ApiError a=(SellerAdminClient.ApiError)e;
                    if("SELLER_EXISTS".equals(a.code)||"EMAIL_ALREADY_REGISTERED".equals(a.code))status.setText("That email already exists. No seller access was changed.");
                    else if("TEST_EMAIL_DISABLED".equals(a.code))status.setText("TESTING uses reserved demo email addresses. No reset email sent.");
                    else if("PENDING_SETUP".equals(a.code))status.setText("Resume the unfinished seller setup first.");
                    else if(a.status==403||a.status==401)status.setText("Admin authorization was rejected. Check the dedicated admin login.");
                    else if(a.status==429)status.setText("Free service quota reached. Retry later.");
                    else status.setText("Request not confirmed. Reopen Manage Sellers to review or resume setup.");
                }else status.setText("Connection not confirmed. Reopen Manage Sellers to review or resume setup.");
            });}
        });
    }
    private void manageSellers(){
        sellerRequest(c->new JSONObject().put("connected",c.connected()).put("pending",c.pending())
            .put("rows",c.connected()?c.sellers():new JSONArray()),r->{
            if(r.getBoolean("connected"))showSellers(r.getJSONArray("rows"),r.getBoolean("pending"));
            else showSellerAdminConnect();
        });
    }
    private EditText field(String hint,boolean password){
        EditText e=new EditText(this);e.setHint(hint);e.setTextColor(white);e.setHintTextColor(muted);
        e.setSingleLine(true);e.setInputType(InputType.TYPE_CLASS_TEXT|(password?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
        e.setPadding(dp(12),dp(8),dp(12),dp(8));e.setBackground(bg(Color.rgb(29,49,72),10));return e;
    }
    private void showSellerAdminConnect(){
        frame("Manage Sellers • TESTING");
        status.setText("Dedicated admin login • Spark RM0");
        LinearLayout c=card();add(c,text("Connect seller administration",20,white,true),0);
        add(c,text("Sign in once after unlocking the phone. Your runner activation credentials are unchanged. Only the authorized seller administrator can access this list.",14,muted,false),8);
        EditText email=field("Admin email",false);email.setText("admin-testing@sgdelivery.example");email.setEnabled(false);
        add(c,email,12);EditText password=field("Admin password",true);add(c,password,8);
        button(c,"Connect",true,()->{
            String p=password.getText().toString(),mail=email.getText().toString();if(p.isEmpty()){password.setError("Enter admin password");return;}
            password.setText("");
            sellerRequest(client->{client.connect(mail,p);return new JSONObject().put("rows",client.sellers()).put("pending",client.pending());},
                r->showSellers(r.getJSONArray("rows"),r.getBoolean("pending")));
        });
        add(body,c,14);button(body,"Back to dashboard",false,this::showHome);
    }
    private void showSellers(JSONArray rows,boolean pending)throws Exception{
        frame("Manage Sellers • TESTING");status.setText(rows.length()+" seller account(s) • Spark RM0");
        add(body,text("DEMO ONLY: use @sgdelivery.example addresses. Do not import real customer orders in this version.",14,gold,true),8);
        if(pending){button(body,"Resume unfinished seller setup",true,this::resumeSeller);}
        else button(body,"Add Seller · Generate Password",true,this::addSellerDialog);
        button(body,"Refresh sellers",false,this::manageSellers);
        for(int i=0;i<rows.length();i++){
            JSONObject v=rows.getJSONObject(i);String uid=v.getString("uid"),mail=v.getString("email"),name=v.getString("name"),rev=v.getString("revision");
            boolean active=v.getBoolean("active");LinearLayout c=card();
            add(c,text(name,19,white,true),0);add(c,text(mail,14,muted,false),5);
            add(c,text(active?"● ACTIVE":"● REVOKED",14,active?Color.rgb(83,226,139):Color.rgb(255,120,120),true),8);
            button(c,active?"Revoke seller access":"Restore seller access",false,()->confirmSellerAccess(uid,rev,name,!active));
            button(c,"Reset password",false,()->confirmSellerReset(mail,name));add(body,c,12);
        }
        if(rows.length()==0)add(body,text("No sellers yet. Create an independent demo account to get started.",15,muted,false),14);
        button(body,"Back to dashboard",false,this::showHome);
    }
    private void addSellerDialog(){
        LinearLayout c=card();EditText name=field("Seller / company name",false);name.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        add(c,name,0);EditText email=field("seller1@sgdelivery.example",false);add(c,email,8);
        add(c,text("A strong password will be generated. The account will have its own private seller workspace.",14,muted,false),8);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Add seller account").setView(c).setNegativeButton("Cancel",null).setPositiveButton("Generate Password",null).create();
        activeDialog=d;d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            String label=name.getText().toString().trim(),mail=SellerAdminClient.normalizeEmail(email.getText().toString());
            if(label.isEmpty()||label.length()>80){name.setError("Enter seller name");return;}
            if(!SellerAdminClient.validEmail(mail)){email.setError("Use a valid demo email ending @sgdelivery.example");return;}
            d.dismiss();sellerRequest(client->client.create(label,mail),this::showSellerCredential);
        }));d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void resumeSeller(){sellerRequest(SellerAdminClient::finishPending,this::showSellerCredential);}
    private void showSellerCredential(JSONObject v)throws Exception{
        frame("Seller account created");status.setText("Private workspace ready");
        LinearLayout c=card();add(c,text(v.getString("name"),21,white,true),0);
        String email=v.getString("email"),pass=v.getString("password");
        add(c,text("Email",13,muted,true),10);add(c,text(email,16,white,false),3);
        add(c,text("Initial password",13,muted,true),10);TextView p=text(pass,18,gold,true);p.setTypeface(Typeface.MONOSPACE);add(c,p,3);
        add(c,text("Share privately only with the intended seller. This password is not stored in the cloud registry. Save it now before pressing Done.",14,muted,false),10);
        button(c,"Copy login details",true,()->copy("Private seller login","Email: "+email+"\nPassword: "+pass,true));
        button(c,"Done – I saved it",false,()->sellerRequest(client->{client.clearPending();return new JSONObject().put("rows",client.sellers());},r->showSellers(r.getJSONArray("rows"),false)));
        add(body,c,14);
    }
    private void confirmSellerAccess(String uid,String rev,String name,boolean enable){
        AlertDialog d=new AlertDialog.Builder(this).setTitle(enable?"Restore seller access?":"Revoke seller access?")
            .setMessage(enable?"Restore "+name+"'s cloud access. Existing data is retained.":"Stop "+name+"'s cloud access and their runners' automatic sync. Local orders, proofs, and history are not deleted.")
            .setNegativeButton("Cancel",null).setPositiveButton(enable?"Restore":"Revoke",(x,y)->sellerRequest(client->{client.setActive(uid,rev,enable);return new JSONObject().put("rows",client.sellers()).put("pending",client.pending());},r->showSellers(r.getJSONArray("rows"),r.getBoolean("pending")))).create();
        activeDialog=d;d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void confirmSellerReset(String mail,String name){
        if(SellerAdminClient.TESTING){
            new AlertDialog.Builder(this).setTitle("Reset password • TESTING").setMessage("In OFFICIAL, a password-reset link is sent to the seller's own verified email on confirmation. No email is sent to this demo address. It does not change their stored orders.")
                .setPositiveButton("OK",null).show();return;
        }
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Send password reset?")
            .setMessage("Send a password reset link to "+mail+" for "+name+"?")
            .setNegativeButton("Cancel",null).setPositiveButton("Send reset email",(x,y)->sellerRequest(client->{client.resetPassword(mail);return new JSONObject();},r->status.setText("Password reset email requested."))).create();
        activeDialog=d;d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void issueDialog(){
        EditText name=new EditText(this);name.setHint("Runner name");name.setSingleLine();name.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(60)});
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Create activation code").setMessage("Enter a runner name. The code can be used once and expires after 15 minutes.")
            .setView(name).setNegativeButton("Cancel",null).setPositiveButton("Generate",null).create();
        activeDialog=d;d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b->{
            String label=name.getText().toString().trim();if(label.isEmpty()){name.setError("Enter a runner name");return;}
            d.dismiss();try{request("issue",new JSONObject().put("name",label),r->showCode(r.getString("code"),label));}catch(JSONException ignored){}
        }));d.show();
    }
    private void showCode(String code,String name){
        if(!code.matches("[a-f0-9]{32}"))return;
        LinearLayout content=card();add(content,text(name,16,white,true),0);
        TextView value=text(code,20,gold,true);value.setTypeface(Typeface.MONOSPACE);add(content,value,10);
        add(content,text("One use • expires in 15 minutes\nShare privately with the intended runner only.",14,muted,false),10);
        button(content,"Copy activation code",true,()->copy("SG Delivery activation code",code,true));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Activation code created").setView(content).setPositiveButton("Done",null).create();
        activeDialog=dialog;dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.show();
    }
    private static boolean isChange(String op){
        return "revoke".equals(op)||"unrevoke".equals(op)||"delete".equals(op);
    }
    private void list(){loadDevices(null);}
    private void loadDevices(String notice){
        request("devices",new JSONObject(),r->{
            JSONArray rows=r.getJSONArray("devices");
            frame("Registered runner devices");
            status.setText((notice==null?"":notice+" • ")+rows.length()+(rows.length()==1?" device":" devices"));
            button(body,"Refresh devices",true,this::list);
            if(rows.length()==0)add(body,text("No registered devices.",16,muted,false),16);
            else add(body,text("Press and hold a runner card to delete its registration.",14,muted,false),14);
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                String id=row.getString("id");
                if(!id.matches("[a-f0-9]{64}"))continue;
                String name=row.isNull("name")?"Unnamed runner":row.optString("name");
                String state=row.optString("status"),revision=row.optString("revision","");
                RunnerCard card=new RunnerCard(this,name,id,state,format(row.optString("date")),
                    format(row.optString("last")),!revision.isEmpty(),new RunnerCard.Actions(){
                        public boolean canAct(){return validSession()&&!busy&&!destroyed;}
                        public void copyId(){copy("Runner device ID",id,true);}
                        public void dialogOpened(AlertDialog dialog){activeDialog=dialog;}
                        public void confirm(String operation){change(operation,id,revision);}
                    });
                add(body,card,12);
            }
            button(body,"Back to dashboard",false,this::showHome);
        });
    }
    private void change(String op,String id,String revision){
        if(!isChange(op)||revision.isEmpty())return;
        try{
            JSONObject input=new JSONObject().put("id",id).put("revision",revision);
            request(op,input,r->{
                String outcome=r.getString("status");
                String message;
                if("unrevoke".equals(op)&&("Active".equals(outcome)||"Legacy".equals(outcome)))message="Access restored";
                else if("delete".equals(op)&&"Deleted".equals(outcome))message="Runner deleted";
                else if("revoke".equals(op)&&"Revoked".equals(outcome))message="Access revoked";
                else throw new JSONException("Unexpected result");
                // Never leave an old delete or restore action usable if the follow-up refresh fails.
                body.removeAllViews();
                button(body,"Refresh devices",true,this::list);
                button(body,"Back to dashboard",false,this::showHome);
                Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
                loadDevices(message);
            });
        }catch(JSONException ignored){status.setText("Unable to prepare this request. Refresh and try again.");}
    }
    private String format(String value){
        try{SimpleDateFormat f=new SimpleDateFormat("dd MMM yyyy, HH:mm:ss 'SGT'",Locale.ENGLISH);f.setTimeZone(TimeZone.getTimeZone("Asia/Singapore"));return f.format(new Date(Long.parseLong(value)));}
        catch(Exception ignored){return "Not recorded";}
    }
    private void copy(String label,String value,boolean sensitive){
        ClipboardManager clipboard=getSystemService(ClipboardManager.class);
        ClipData clip=ClipData.newPlainText(label,value);
        if(sensitive){PersistableBundle extra=new PersistableBundle();extra.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extra);}
        clipboard.setPrimaryClip(clip);Toast.makeText(this,"Copied",Toast.LENGTH_SHORT).show();
    }
}

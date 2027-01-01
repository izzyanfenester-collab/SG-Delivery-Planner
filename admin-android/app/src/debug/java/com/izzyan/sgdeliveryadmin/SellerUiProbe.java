package com.izzyan.sgdeliveryadmin;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import org.json.JSONArray;
import org.json.JSONObject;

/** Debug-only UI fixture. Invokes the real production seller management view with
 * synthetic records. No sign-in, no network, no recipient contact. */
public final class SellerUiProbe extends Activity {
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks(){
            public void onActivityCreated(Activity a, Bundle state){}
            public void onActivityStarted(Activity a){}
            public void onActivityResumed(Activity a){
                if(!a.getClass().equals(MainActivity.class))return;
                getApplication().unregisterActivityLifecycleCallbacks(this);
                try {
                    java.lang.reflect.Method m=MainActivity.class.getDeclaredMethod("showSellers",JSONArray.class,boolean.class);
                    m.setAccessible(true);
                    JSONArray rows=new JSONArray().put(new JSONObject().put("uid","syntheticActive")
                        .put("name","CI Active Seller").put("email","ci-active-seller@gmail.com")
                        .put("active",true).put("revision","2027-01-01T00:00:00Z"))
                        .put(new JSONObject().put("uid","syntheticRevoked").put("name","CI Revoked Seller")
                        .put("email","ci-revoked-seller@gmail.com").put("active",false).put("revision","2027-01-01T00:00:00Z"));
                    m.invoke(a,rows,false);
                } catch(Exception e){throw new AssertionError("Seller UI fixture failed",e);}
            }
            public void onActivityPaused(Activity a){}
            public void onActivityStopped(Activity a){}
            public void onActivitySaveInstanceState(Activity a,Bundle state){}
            public void onActivityDestroyed(Activity a){}
        });
        startActivity(new Intent(this,MainActivity.class));
        finish();
    }
}

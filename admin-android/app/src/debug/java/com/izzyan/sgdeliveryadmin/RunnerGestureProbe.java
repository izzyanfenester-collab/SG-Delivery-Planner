package com.izzyan.sgdeliveryadmin;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Local UI fixture in a separate debug package. Never contacts a server or uses a real key. */
public final class RunnerGestureProbe extends Activity implements RunnerCard.Actions {
    private LinearLayout page;
    private String state="Revoked";
    private int actions;
    private TextView result;
    @Override protected void onCreate(Bundle data){
        super.onCreate(data);
        page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);page.setPadding(40,80,40,80);
        setContentView(page);render();
    }
    private void render(){
        page.removeAllViews();
        result=new TextView(this);result.setText("Actions "+actions);
        page.addView(result);
        if(!"Deleted".equals(state)){
            RunnerCard card=new RunnerCard(this,"CI Runner","0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                state,"20 Dec 2026, 11:00:00 SGT","21 Dec 2026, 11:00:00 SGT",true,this);
            page.addView(card,new LinearLayout.LayoutParams(-1,-2));
        }else{
            TextView t=new TextView(this);t.setText("No registered devices.");page.addView(t);
        }
    }
    @Override public boolean canAct(){return true;}
    @Override public void copyId(){result.setText("ID copied");}
    @Override public void dialogOpened(AlertDialog d){}
    @Override public void confirm(String op){
        if("unrevoke".equals(op)&&"Revoked".equals(state))state="Active";
        else if("revoke".equals(op)&&"Active".equals(state))state="Revoked";
        else if("delete".equals(op))state="Deleted";
        else throw new AssertionError("Unknown transition");
        actions++;render();
    }
}

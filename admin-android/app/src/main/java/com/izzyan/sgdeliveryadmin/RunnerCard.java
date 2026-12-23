package com.izzyan.sgdeliveryadmin;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One card always represents one registration, even if names are duplicated. */
final class RunnerCard extends LinearLayout {
    interface Actions {
        boolean canAct();
        void copyId();
        void dialogOpened(AlertDialog dialog);
        void confirm(String operation);
    }

    private static final int GOLD=0xffe2be72, INK=0xff0a1729, WHITE=0xfff0f5f9,
        LIGHT=0xffafc3da, PANEL=0xff13273f, RED=0xffffa29f, GREEN=0xff88e9bd;
    private final Activity host;
    private final Actions actions;
    private final String name,shortId;
    private final boolean revoked;
    private AlertDialog current;

    RunnerCard(Activity activity,String name,String id,String state,String date,String last,
               boolean hasRevision,Actions actions){
        super(activity);
        this.host=activity;
        this.actions=actions;
        this.name=name;
        this.shortId=id.substring(0,8)+"…"+id.substring(56);
        this.revoked="Revoked".equals(state);
        boolean active="Active".equals(state)||"Legacy".equals(state);
        boolean editable=hasRevision&&(active||revoked);

        setOrientation(VERTICAL);
        setPadding(dp(16),dp(16),dp(16),dp(15));
        setBackground(shape(PANEL,16));
        setFilterTouchesWhenObscured(true);
        LinearLayout row=new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=label(name,18,WHITE,true);
        row.addView(title,new LayoutParams(0,-2,1f));
        TextView badge=label(state,12,revoked?RED:active?GREEN:LIGHT,true);
        badge.setPadding(dp(10),dp(5),dp(10),dp(5));
        badge.setBackground(shape(revoked?0xff502b39:active?0xff153f3e:0xff243d56,18));
        LayoutParams badgeParams=new LayoutParams(-2,-2);
        badgeParams.setMarginStart(dp(8));row.addView(badge,badgeParams);
        add(row,0);

        LinearLayout ids=new LinearLayout(host);
        ids.setGravity(Gravity.CENTER_VERTICAL);
        TextView masked=label(shortId,13,LIGHT,false);
        masked.setTypeface(Typeface.MONOSPACE);
        ids.addView(masked,new LayoutParams(0,-2,1f));
        Button copy=control("Copy ID",GOLD,0xff1d3550);
        copy.setContentDescription("Copy full device ID for "+name);
        copy.setOnClickListener(v->{if(actions.canAct())actions.copyId();});
        ids.addView(copy,new LayoutParams(-2,-2));
        add(ids,4);
        add(label("Registered: "+date,13,LIGHT,false),8);
        add(label("Last authentication: "+last,13,LIGHT,false),4);
        if(!editable){
            add(label("Access changes unavailable. Refresh to check again.",14,GOLD,false),12);
            return;
        }
        Button change=control(revoked?"Unrevoke access":"Revoke access",
            revoked?INK:RED,revoked?GREEN:0xff3e2737);
        change.setOnClickListener(v->confirm(revoked?"unrevoke":"revoke"));
        add(change,14);
        View.OnLongClickListener hold=v->{confirm("delete");return true;};
        setOnLongClickListener(hold);
        // Consume long presses even on embedded buttons so release cannot run a second action.
        copy.setOnLongClickListener(hold);
        change.setOnLongClickListener(hold);
    }

    private void confirm(String operation){
        if(!actions.canAct()||host.isFinishing()||host.isDestroyed()||(current!=null&&current.isShowing()))return;
        boolean delete="delete".equals(operation),restore="unrevoke".equals(operation);
        String title=delete?"Delete runner?":restore?"Restore Live Traffic?":"Revoke Live Traffic?";
        String message=delete?
            "This removes only this device from the runner list and stops its Live Traffic access. A new activation code is required to return. Delivery and payment records stay on the phone.":
            restore?"Allow this device to use Live Traffic again with its original registration. No new code is needed.":
            "Disable Live Traffic for this device. You can restore access later with Unrevoke.";
        String positive=delete?"Delete runner":restore?"Unrevoke":"Revoke";
        AlertDialog d=new AlertDialog.Builder(host).setTitle(title)
            .setMessage(name+"\n"+shortId+"\n\n"+message)
            .setNegativeButton("Cancel",null)
            .setPositiveButton(positive,(dialog,which)->{if(actions.canAct())actions.confirm(operation);})
            .create();
        current=d;
        d.setOnDismissListener(v->{if(current==d)current=null;});
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getWindow().setBackgroundDrawable(shape(PANEL,18));
        actions.dialogOpened(d);
        d.show();
        Button ok=d.getButton(AlertDialog.BUTTON_POSITIVE);
        ok.setTextColor(restore?GREEN:RED);
        ok.setFilterTouchesWhenObscured(true);
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(GOLD);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int radius){
        GradientDrawable g=new GradientDrawable();
        g.setCornerRadius(dp(radius));g.setColor(color);
        return g;
    }
    private void add(View child,int margin){
        LayoutParams params=new LayoutParams(-1,-2);params.topMargin=dp(margin);addView(child,params);
    }
    private TextView label(String value,int size,int color,boolean bold){
        TextView t=new TextView(host);
        t.setText(value);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return t;
    }
    private Button control(String title,int color,int background){
        Button button=new Button(host);
        button.setText(title);button.setAllCaps(false);button.setTextColor(color);button.setTextSize(14);
        button.setMinHeight(dp(48));button.setMinWidth(dp(64));button.setPadding(dp(12),dp(6),dp(12),dp(6));
        button.setBackground(shape(background,12));
        button.setFilterTouchesWhenObscured(true);
        return button;
    }
}

package com.izzyan.sgdeliveryadmin;
import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import java.util.HashSet;
public final class SellerPolicyProbe extends Activity {
 @Override protected void onCreate(Bundle b){
  super.onCreate(b);
  if(!SellerAdminClient.TESTING||!SellerAdminClient.validEmail("seller-one@sgdelivery.example")||
    SellerAdminClient.validEmail("seller@gmail.com")||SellerAdminClient.validEmail("bad email@sgdelivery.example"))throw new AssertionError("test email scope");
  HashSet<String> unique=new HashSet<>();
  for(int i=0;i<1000;i++){String p=SellerAdminClient.generatePassword();if(p.length()!=28||!p.startsWith("Sg!7")||!unique.add(p))throw new AssertionError("password generation");}
  TextView v=new TextView(this);v.setText("PASS 1000 unique secure seller passwords · TESTING scope");setContentView(v);
 }
}

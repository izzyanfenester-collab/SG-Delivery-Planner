package com.izzyan.sgdeliveryadmin;
import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import java.util.HashSet;
public final class SellerPolicyProbe extends Activity {
 @Override protected void onCreate(Bundle b){
  super.onCreate(b);
  if(SellerAdminClient.TESTING||!SellerAdminClient.REGISTRY.equals("sellerRegistry")||
    !SellerAdminClient.validEmail("seller@gmail.com")||
    !SellerAdminClient.validEmail(" Seller+Shop@gmail.com ")||
    SellerAdminClient.isDedicatedAdmin("seller@gmail.com")||
    SellerAdminClient.validEmail("seller-one@sgdelivery.example")||
    SellerAdminClient.validEmail("seller@example.com")||
    SellerAdminClient.validEmail("seller@alpha.invalid")||
    SellerAdminClient.validEmail("seller@alpha.test")||
    SellerAdminClient.validEmail("bad email@gmail.com"))throw new AssertionError("production email scope");
  HashSet<String> unique=new HashSet<>();
  for(int i=0;i<1000;i++){String p=SellerAdminClient.generatePassword();if(p.length()!=28||!p.startsWith("Sg!7")||!unique.add(p))throw new AssertionError("password generation");}
  TextView v=new TextView(this);v.setText("PASS 1000 unique secure seller passwords · OFFICIAL scope");setContentView(v);
 }
}
